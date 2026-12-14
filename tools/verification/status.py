#!/usr/bin/env python3
"""Fail closed when a selected job is skipped, cancelled or fails."""
import argparse
import json
import os


def validate(needs, jobs, expectations):
    errors = []
    if needs.get('plan', {}).get('result') != 'success':
        errors.append('plan did not succeed')
    for name, flag in expectations.items():
        result = needs.get(name, {}).get('result', 'missing')
        selected = jobs.get(flag, False)
        if result != 'success' and (selected or result != 'skipped'):
            errors.append(f'{name}: selected={selected}, result={result}')
    return errors


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('expectations', nargs='+', help='job=plan-flag')
    args = parser.parse_args()
    needs = json.loads(os.environ['VERIFICATION_NEEDS'])
    plan = json.loads(os.environ.get('VERIFICATION_SELECTION') or '{}')
    errors = validate(needs, dict(plan.get('jobs', {}), languages=bool(plan.get('languages'))), dict(item.split('=') for item in args.expectations))
    if errors:
        raise SystemExit('\n'.join(errors))
    print('All selected checks succeeded')
