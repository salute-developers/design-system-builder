"""Inputs of the fast seed checks, independent of Gradle selection."""
COMPONENTS = 'backend-kt/ds-service/feature-components/src/main/resources/'
FIXTURES = 'backend-kt/ds-service/runtime/src/test/resources/'
COMMON = (
    '.github/workflows/validate-compose-seed.yml', 'tools/verification/seed_paths.py',
    'tools/verification/seed_status.py', 'local-dev/seed_checks.py',
    'backend-kt/ds-service/feature-tokens/src/main/resources/token-',
    'backend-kt/ds-service/feature-themes/src/main/resources/token-initial-values.json',
    'js/apps/client/tests/seed/', 'js/apps/client/scripts/check-compose-seed.mjs',
    'js/apps/client/scripts/seed-browser-diagnostics', 'local-dev/check_compose_seed.py', 'local-dev/compose_seed.py', 'local-dev/validate_compose_seed.py',
)
INPUTS = {
    'compose': (
        COMPONENTS + 'compose-component-seeds.json', FIXTURES + 'compose-seed/',
        'local-dev/compose-preview/', 'local-dev/design-system/components/',
        'local-dev/design-system/theme', 'local-dev/design-system/upstream/',
        'local-dev/design-system/compose-seed-manifest.json', 'local-dev/design-system/legacy-core-overrides.json',
        'local-dev/test_compose_seed.py',
        'local-dev/refresh_compose_seed.py', 'local-dev/update_backend_compose_seed.py',
        'local-dev/seed_generation.py', 'local-dev/seed_http.py', 'local-dev/seed_readback.py',
        'local-dev/seed_negative_checks.py', 'check-compose-seed.sh', 'refresh-local-dev-assets.sh',
    ),
    'web': (
        COMPONENTS + 'component-seeds.json', COMPONENTS + 'web-seed-requirements.json',
        FIXTURES + 'web-seed/', 'local-dev/web-preview/', 'local-dev/check_web_seed.py',
        'local-dev/validate_web_seed.py', 'local-dev/test_web_seed.py', 'check-web-seed.sh',
    ),
}


def seed_platforms(paths, *, diff_unavailable, reasons):
    if diff_unavailable:
        reasons.append('full selection: both fast seed checks')
        return set(INPUTS)
    selected = set()
    for path in paths:
        for platform, prefixes in INPUTS.items():
            if path.startswith(COMMON + prefixes):
                selected.add(platform)
                reasons.append(f'{path}: fast {platform} seed')
    return selected
