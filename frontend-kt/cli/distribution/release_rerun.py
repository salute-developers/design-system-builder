"""Решает, перезапускать ли попытку выпуска CLI, упавшую только из-за неполученного раннера.

Читает ответ GitHub API со списком задач попытки (`{"jobs": [...]}`) из stdin или файла
и печатает одну строку: `rerun: <задачи>`, `skip: <причина>` или `none: <причина>`.
"""

import argparse
import json
import sys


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


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('jobs', nargs='?', type=argparse.FileType('r'), default=sys.stdin)
    args = parser.parse_args()
    print(decide(json.load(args.jobs).get('jobs', [])))


if __name__ == '__main__':
    main()
