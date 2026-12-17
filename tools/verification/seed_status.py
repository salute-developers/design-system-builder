"""Recompute the required seed jobs independently of the workflow conditions."""
import json
import os

from status import validate

NIGHTLY = '17 0 * * *'
WEEKLY = '17 6 * * 1'


def expected(event, schedule, platform, jobs):
    nightly = event == 'schedule' and schedule == NIGHTLY
    upstream = event == 'schedule' and schedule == WEEKLY
    manual = event == 'workflow_dispatch'
    if manual and platform not in ('both', 'web', 'compose'):
        raise ValueError('Unknown platform')
    if not (manual or nightly or upstream or event in ('pull_request', 'push')):
        raise ValueError('Unknown seed event')
    compose = nightly or manual and platform != 'web'
    web = nightly or manual and platform != 'compose'
    fast = event in ('pull_request', 'push')
    return {
        'files': compose or fast and jobs['seed_compose'],
        'web-files': web or fast and jobs['seed_web'],
        'strictacode': compose, 'javascript-metrics': compose, 'full': compose,
        'web-full': web, 'upstream': upstream,
    }


def errors(needs, flags):
    failures = validate(needs, flags, {name: name for name in flags})
    for name, selected in flags.items():
        if not selected and needs.get(name, {}).get('result') == 'success':
            failures.append(f'{name}: unexpected execution')
    return failures


if __name__ == '__main__':
    needs = json.loads(os.environ['VERIFICATION_NEEDS'])
    if needs.get('plan', {}).get('result') != 'success':
        raise SystemExit('plan did not succeed')
    try:
        jobs = json.loads(os.environ.get('VERIFICATION_SELECTION') or '{}')['jobs']
        if not isinstance(jobs, dict) or not all(isinstance(jobs.get(k), bool) for k in ('seed_compose', 'seed_web')):
            raise ValueError
    except (ValueError, KeyError, TypeError):
        raise SystemExit('Missing or invalid verification selection')
    required = expected(os.environ['EVENT_NAME'], os.environ['SCHEDULE'], os.environ['PLATFORM'], jobs)
    failures = errors(needs, required)
    if failures:
        raise SystemExit('\n'.join(failures))
