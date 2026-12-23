"""Перезапускает попытку выпуска CLI, упавшую только из-за неполученного раннера.

`decide` читает ответ GitHub API со списком задач попытки (`{"jobs": [...]}`) и печатает
`rerun: <задачи>`, `skip: <причина>` или `none: <причина>`.
`watch` по этому правилу перезапускает упавшие задачи запуска и ждёт новую попытку.
"""

import argparse
import json
import subprocess
import sys
import time

RERUNS = 2
ATTEMPT_LIMIT = 6
POLL_SECONDS = 60


def never_got_runner(job):
    return job.get('conclusion') == 'cancelled' and not job.get('runner_name') and not job.get('steps')


def decide(jobs):
    failed = [job for job in jobs if job.get('conclusion') not in ('success', 'skipped')]
    if not failed:
        return 'none: no failed jobs'
    real = [job for job in failed if not never_got_runner(job)]
    if real:
        return 'skip: ' + ', '.join(f"{job.get('name')}={job.get('conclusion')}" for job in real)
    return 'rerun: ' + ', '.join(job.get('name', '') for job in failed)


def failed_attempt(run):
    return run.get('status') == 'completed' and run.get('conclusion') == 'failure'


def watch(api, run_id, sleep=time.sleep, log=print):
    """api(method, path) возвращает JSON ответа GitHub API для пути внутри repos/<repo>/actions."""
    run_path = f'runs/{run_id}'
    for _ in range(RERUNS):
        run = api('GET', run_path)
        attempt = run['run_attempt']
        if not failed_attempt(run):
            log(f"Attempt {attempt}: {run.get('status')}/{run.get('conclusion')}, nothing to rerun")
            return
        decision = decide(api('GET', f'{run_path}/attempts/{attempt}/jobs?per_page=100').get('jobs', []))
        log(f'Attempt {attempt}: {decision}')
        if not decision.startswith('rerun:'):
            return
        if attempt >= ATTEMPT_LIMIT:
            log('Attempt limit reached, rerun manually: gh run rerun --failed')
            return
        current = api('GET', run_path)
        if current['run_attempt'] != attempt or not failed_attempt(current):
            log(f"Run changed to attempt {current['run_attempt']} before rerun, leaving it to its initiator")
            return
        api('POST', f'{run_path}/rerun-failed-jobs')
        expected = attempt + 1
        log(f'Started attempt {expected}, waiting for it to finish')
        while True:
            sleep(POLL_SECONDS)
            current = api('GET', run_path)
            if current['run_attempt'] > expected:
                log(f"Attempt {current['run_attempt']} was started by someone else, leaving it to its initiator")
                return
            if current['run_attempt'] == expected and current.get('status') == 'completed':
                break
    log('Two automatic reruns used, rerun manually if needed: gh run rerun --failed')


def gh_api(repo):
    def call(method, path):
        result = subprocess.run(['gh', 'api', '-X', method, f'repos/{repo}/actions/{path}'],
                                capture_output=True, text=True, check=True)
        return json.loads(result.stdout) if result.stdout.strip() else {}
    return call


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    decide_command = commands.add_parser('decide')
    decide_command.add_argument('jobs', nargs='?', type=argparse.FileType('r'), default=sys.stdin)
    watch_command = commands.add_parser('watch')
    watch_command.add_argument('--repo', required=True)
    watch_command.add_argument('--run-id', required=True, type=int)
    args = parser.parse_args()
    if args.command == 'decide':
        print(decide(json.load(args.jobs).get('jobs', [])))
    else:
        watch(gh_api(args.repo), args.run_id, log=lambda message: print(message, flush=True))


if __name__ == '__main__':
    main()
