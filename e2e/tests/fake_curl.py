#!/usr/bin/env python3
"""Модель HTTP-ответов для проверок помощников без сети и Docker."""
import json
import os
import pathlib
import sys
import urllib.parse

args = sys.argv[1:]
state_path = pathlib.Path(os.environ['FAKE_HTTP_STATE'])
state = json.loads(state_path.read_text()) if state_path.exists() else {'requests': []}
url = next(a for a in args if a.startswith('http://'))
expected_base = state.setdefault('base', urllib.parse.urlsplit(url).netloc) if os.environ.get('FAKE_ISOLATED_PORT') else 'isolated.test'
assert urllib.parse.urlsplit(url).netloc == expected_base, url
path = urllib.parse.urlsplit(url).path
method = args[args.index('-X') + 1] if '-X' in args else (
    args[args.index('--request') + 1] if '--request' in args else 'GET')
body = args[args.index('-d') + 1] if '-d' in args else ''
state['requests'].append({'path': path, 'method': method})
status = 200
response = {}
if path.endswith('/token'):
    if os.environ.get('FAKE_TOKEN_FAILURE'):
        state_path.write_text(json.dumps(state))
        sys.exit(22)
    state['tokens'] = state.get('tokens', 0) + 1
    response = {'access_token': 'token-' + str(state['tokens'])}
elif path.endswith('/clients'):
    client_id = urllib.parse.parse_qs(urllib.parse.urlsplit(url).query).get('clientId', [''])[0]
    if method == 'POST':
        assert 'client' not in state
        state['client'] = json.loads(body)
        state['creates'] = state.get('creates', 0) + 1
    elif client_id == 'realm-management':
        response = [{'id': 'management-id'}]
    else:
        response = [{'id': 'lookup-id'}] if 'client' in state else []
elif path.endswith('/clients/lookup-id') and method == 'PUT':
    state['client'] = json.loads(body)
    state['updates'] = state.get('updates', 0) + 1
elif path.endswith('/service-account-user'):
    response = {'id': 'service-account-id'}
elif path.endswith('/roles'):
    response = [{'id': str(i), 'name': name} for i, name in enumerate(
        ['query-users', 'view-users', 'view-clients', 'manage-users'])]
elif '/role-mappings/clients/' in path:
    state['roles'] = json.loads(body)
elif path.endswith('/import-api-meta'):
    payload = args[args.index('--data-binary') + 1]
    state['import'] = json.loads(pathlib.Path(payload[1:]).read_text())
elif path == '/protected':
    headers = [args[i + 1] for i, a in enumerate(args) if a in ['--header', '-H']]
    assert 'Authorization: Bearer token-' + str(state['tokens']) in headers
    state['protected_calls'] = state.get('protected_calls', 0) + 1
    status = int(os.environ.get('FAKE_API_STATUS', '200'))
elif path != '/health':
    raise AssertionError('Unexpected HTTP operation: ' + method + ' ' + path)
state_path.write_text(json.dumps(state))
encoded = json.dumps(response)
if '--output' in args:
    pathlib.Path(args[args.index('--output') + 1]).write_text(encoded)
    sys.stdout.write(str(status))
else:
    sys.stdout.write(encoded)
    if '-w' in args:
        sys.stderr.write(str(status))
