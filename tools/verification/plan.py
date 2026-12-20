#!/usr/bin/env python3
"""Conservative verification selection shared by local FAST and GitHub Actions."""
import argparse
import json
import subprocess
from pathlib import Path
from seed_paths import seed_platforms
from graph import ROOT, SNAPSHOT, inputs

CONTOURS = ('backend-kt', 'frontend-kt')
JS = ('js/apps/client', 'js/cli', 'js/apps/figma-plugin')
# CI keeps release executables and Native test binaries; manual debug builds remain available.
CLI_DEBUG_EXECUTABLE_TASKS = frozenset(':cli:linkDebugExecutable' + platform
                                       for platform in ('MacosArm64', 'MacosX64', 'MingwX64'))


def git(*args):
    return subprocess.check_output(['git', '-C', str(ROOT), *args])


def changed_paths(base, head='HEAD', local=False):
    if not base or set(base) == {'0'}:
        raise ValueError('Missing base commit')
    start = git('merge-base', base, head).decode().strip() if local else base
    # --no-renames exposes both sides as D/A, including paths of deleted modules.
    paths = git('diff', '--name-only', '--no-renames', '-z', start, head).decode().split('\0')
    if local:
        paths += git('diff', '--name-only', '--no-renames', '-z', head).decode().split('\0')
        paths += git('ls-files', '--others', '--exclude-standard', '-z').decode().split('\0')
    return sorted(set(p for p in paths if p))


def close_consumers(selected, nodes):
    result = set(selected)
    while True:
        expanded = result | {key for key, n in nodes.items() if result.intersection(n['dependencies'])}
        if expanded == result:
            return result
        result = expanded


def task_path(node, task):
    prefix = ''
    if node['build'].startswith('backend-kt/'):
        prefix = ':' + node['build'].split('/')[1]
    project = node['path'].rstrip(':')
    return prefix + project + ':' + task


def tasks_for(selected, nodes, mode):
    tasks = set()
    for key in selected:
        n = nodes[key]
        # Root base-plugin build tasks do not build children. Only select actual module tasks.
        names = n['tasks']
        wanted = {'detekt', 'spotlessCheck'} | set(n['unit_tasks'])
        if n['build'] == 'backend-kt':
            wanted.add('testLocalInfrastructure')
        if mode == 'ci' and n['build'] == 'frontend-kt':
            tasks.update(set(n['ci_tasks']) - CLI_DEBUG_EXECUTABLE_TASKS)
            wanted |= {'buildPlugin', 'npmPackCliNodeSmoke'}
        elif mode == 'ci':
            wanted |= {'build', 'buildPlugin', 'releaseToolsTest', 'npmPackCliNodeSmoke',
                       'linkReleaseExecutableMingwX64'}
        if mode == 'compile':
            wanted = {'compileKotlinJvm', 'compileJava'}
            if 'jvmTest' not in names:
                wanted.add('compileKotlin')
        tasks.update(task_path(n, t) for t in wanted.intersection(names))
    return sorted(tasks)


def frontend_shard(task):
    if task == ':verifyFull':
        return 'fallback'
    if task.startswith(':plugins:android-studio:'):
        return 'ide'
    name = task.rsplit(':', 1)[-1].lower()
    for platform, shard in [('macosarm64', 'native-macos-arm64'), ('macosx64', 'native-macos-x64'),
                            ('mingwx64', 'native-mingw-x64')]:
        if platform in name:
            return shard
    if 'metadata' in name:
        return 'metadata'
    if name.startswith('js') or 'kotlinjs' in name or 'npm' in name:
        return 'js'
    return 'jvm'


NATIVE_SHARDS = {'native-macos-arm64', 'native-macos-x64', 'native-mingw-x64'}


def documentation_only(path):
    # Markdown in source/resource trees is an application or test input, even
    # when it is named README.md. Classify deleted inputs by path, not existence.
    payload = {'src', 'resources', 'assets', 'public', 'fixtures', 'templates'}
    return (path != 'frontend-kt/cli/USAGE.md' and path.endswith('.md') and not payload.intersection(Path(path).parts)
            and not path.endswith('AGENTS.md') and not path.startswith(('.agents/', '.claude/')))


def native_shards_for(paths, full, unverified, reasons):
    if full or 'frontend-kt' in unverified or any('unknown input' in reason for reason in reasons):
        return set(NATIVE_SHARDS)
    selected = set()
    for path in paths:
        if path.startswith('openspec/') or documentation_only(path) or path == 'frontend-kt/cli/USAGE.md':
            continue
        if path.startswith(('tools/verification/', '.verification/', '.github/')):
            return set(NATIVE_SHARDS)
        if not path.startswith('frontend-kt/'):
            continue
        if path.startswith('frontend-kt/build-system/') or path.endswith(('.gradle.kts', '.gradle', 'gradle.properties', 'libs.versions.toml')):
            return set(NATIVE_SHARDS)
        # Unknown source sets, settings, conventions, distribution and build inputs
        # expand rather than silently omitting a platform-specific contract.
        parts = path.split('/')
        if 'src' not in parts:
            return set(NATIVE_SHARDS)
        source_set = parts[parts.index('src') + 1] if parts.index('src') + 1 < len(parts) else ''
        if source_set in {'commonMain', 'commonTest', 'jvmMain', 'jvmTest', 'jsMain', 'jsTest', 'main', 'test'}:
            continue
        mapping = {'native': NATIVE_SHARDS,
                   'apple': {'native-macos-arm64', 'native-macos-x64'},
                   'macos': {'native-macos-arm64', 'native-macos-x64'},
                   'macosArm64': {'native-macos-arm64'}, 'macosX64': {'native-macos-x64'},
                   'mingwX64': {'native-mingw-x64'}}
        platform = source_set.removesuffix('Main').removesuffix('Test')
        if platform not in mapping:
            return set(NATIVE_SHARDS)
        selected.update(mapping[platform])
    return selected


def select(paths, snapshot, root=ROOT, full=False, validate=True):
    if snapshot.get('version') != 3:
        raise ValueError('Refresh the Gradle graph to capture frontend lifecycle tasks')
    nodes = snapshot['nodes']
    selected, packages, reasons = set(), set(), []
    broad = set(CONTOURS) if full else set()
    unverified = set()
    if full:
        packages.update(JS)
    jobs = {k: full for k in ('contract', 'delivery', 'process', 'openspec')}
    languages = set(('javascript-typescript', 'python', 'actions')) if full else set()
    if validate:
        for c in CONTOURS:
            if inputs(root, c) != snapshot['inputs'].get(c):
                broad.add(c)
                unverified.add(c)
                reasons.append(f'{c}: Gradle model inputs changed; full contour')
    for path in paths:
        if path.endswith('.py'):
            languages.add('python')
        if path.endswith(('.js', '.jsx', '.ts', '.tsx', '.mjs', '.cjs')):
            languages.add('javascript-typescript')
        if path.startswith('openspec/'):
            jobs['openspec'] = True
            continue
        if documentation_only(path):
            continue
        if path == 'docker-compose.prod.yml':
            selected.update(('backend-kt/app', 'backend-kt/ds-service/runtime', 'backend-kt/identity-gateway/runtime'))
            reasons.append(f'{path}: production backend and identity deployment')
            continue
        if path.startswith(('tools/verification/', '.verification/module-graph', '.github/workflows/verification-')):
            broad.update(CONTOURS); packages.update(JS)
            jobs = dict.fromkeys(jobs, True)
            languages.update(('javascript-typescript', 'python', 'actions'))
            reasons.append(f'{path}: verification infrastructure')
            continue
        if path.startswith('e2e/') or path == 'tools/e2e':
            broad.add('backend-kt')
            continue
        if path.startswith(('tools/', '.agents/', '.claude/', '.verification/', 'AGENTS.md')):
            jobs['process'] = True
            if path.startswith(('tools/strictacode', '.verification/strictacode', '.verification/config')):
                broad.update(CONTOURS); packages.update(JS)
            continue
        if path.startswith('.github/'):
            # Workflow changes must exercise the changed routing, never skip on their own path filters.
            if 'codeql' in path.lower():
                broad.update(CONTOURS); packages.update(JS)
                languages.update(('javascript-typescript', 'python', 'actions'))
            elif 'backend' in path:
                broad.add('backend-kt')
            elif 'frontend' in path or 'cli-release' in path:
                broad.add('frontend-kt'); jobs['delivery'] = True
            elif 'ide-plugin' in path:
                selected.add('frontend-kt/plugins/android-studio')
            elif 'validate-js' in path:
                packages.update(JS)
            elif 'compose-seed' not in path:
                broad.update(CONTOURS); packages.update(JS)
            languages.add('actions')
            continue
        if path.startswith('backend-kt/preview/contract/'):
            jobs['contract'] = True
            broad.add('backend-kt'); packages.add('js/apps/client')
        if path == 'frontend-kt/plugins/android-studio/src/test/resources/preview/assembler-golden.json':
            packages.add('js/apps/client')
        # nativeGradientNormalization.test.ts reads the shared vectors of NativeGradientNormalizerTest.
        if path == 'frontend-kt/feature-theme/src/jvmTest/resources/native-gradient-normalization-vectors.json':
            packages.add('js/apps/client')
        # OAuthConfigurationTest reads these files outside its Gradle module.
        if path.startswith(('backend-kt/identity-gateway/keycloak/',
                            'backend-kt/identity-gateway/gateway/')) or path == 'backend-kt/docker-compose.local.yml':
            selected.add('frontend-kt/feature-auth')
        # generateMcpWidget embeds this client asset in JVM/Node/Native distributions.
        if path == 'js/apps/client/src/features/aiChat/card.html':
            selected.add('frontend-kt/mcp-server-core')
        # VariationCoreRulesTest consumes the generator's shared rule fixture.
        if path.startswith('js/cli/src/web-mapping/__fixtures__/'):
            selected.add('backend-kt/ds-service/feature-components')
        if path.startswith('backend-kt/docker/minio/') or path.startswith('frontend-kt/cli/distribution/'):
            jobs['delivery'] = True
        if path.startswith(('local-dev/', 'check-compose-seed', 'check-web-seed', 'refresh-local-dev-assets',
                            'backend-kt/ds-service/feature-components/src/main/resources/compose-component-seeds.json',
                            'backend-kt/ds-service/runtime/src/test/resources/compose-seed/core-import.json')):
            selected.add('frontend-kt/feature-components')
            broad.add('backend-kt'); packages.add('js/apps/client')
            continue
        owner = next((p for p in sorted(nodes, key=len, reverse=True)
                      if path == p or path.startswith(p + '/')), None)
        if owner and path.startswith(CONTOURS):
            c = path.split('/')[0]
            # Deleted module or shared build root: widening also covers old consumers absent from HEAD.
            if (owner == c or not nodes[owner]['tasks'] or owner == nodes[owner]['build'] and not any(
                    t in nodes[owner]['tasks'] for t in ('test', 'jvmTest'))
                    or '/build-system/' in path or '/gradle/' in path
                    or path.endswith(('.gradle.kts', 'gradle.properties'))):
                broad.add(c)
            else:
                selected.add(owner)
            reasons.append(f'{path}: {owner}')
            continue
        package = next((p for p in JS if path.startswith(p + '/')), None)
        if package:
            packages.add(package); languages.add('javascript-typescript')
            continue
        if path.startswith('js/'):
            packages.update(JS); languages.add('javascript-typescript')
            continue
        if path.endswith('.py'):
            languages.add('python')
        if path.endswith(('.js', '.jsx', '.ts', '.tsx', '.mjs', '.cjs')):
            languages.add('javascript-typescript')
        # Unknown executable paths expand rather than silently yielding an empty plan.
        broad.update(CONTOURS); packages.update(JS)
        reasons.append(f'{path}: unknown input; full selection')
    for c in broad:
        selected.update(p for p in nodes if p == c or p.startswith(c + '/'))
    selected = close_consumers(selected, nodes)
    if 'frontend-kt/plugins/figma-core' in selected:
        packages.add('js/apps/figma-plugin')
    if 'frontend-kt/cli' in selected:
        jobs['delivery'] = True
    contours = sorted({p.split('/')[0] for p in selected})
    if packages:
        contours.append('js')
    platforms = seed_platforms(paths, diff_unavailable=full, reasons=reasons)
    jobs.update(seed_compose='compose' in platforms, seed_web='web' in platforms)
    jobs['javascript'] = bool(packages)
    jobs.update(backend='backend-kt' in contours, frontend='frontend-kt' in contours,
                ide='frontend-kt/plugins/android-studio' in selected,
                client='js/apps/client' in packages, cli='js/cli' in packages,
                figma='js/apps/figma-plugin' in packages)
    jobs['backend_runtime'] = ('backend-kt/ds-service/runtime' in selected and
                               'integrationTest' in nodes['backend-kt/ds-service/runtime']['tasks'])
    tasks = {c: {m: tasks_for({p for p in selected if p.startswith(c + '/') or p == c}, nodes, m)
                 for m in ('fast', 'ci', 'compile')} for c in CONTOURS}
    for c in CONTOURS:
        if jobs['backend' if c == 'backend-kt' else 'frontend']:
            for mode in ('fast', 'ci'):
                tasks[c][mode] = sorted(set(tasks[c][mode] + [':architecture-tests:test']))
    for c in unverified:
        tasks[c]['fast'] = [':verifyFast']
        tasks[c]['ci'] = [':verifyFull']
    frontend_shards = {}
    for task in tasks['frontend-kt']['ci']:
        shard = frontend_shard(task)
        frontend_shards.setdefault(shard, []).append(task)
    native = native_shards_for(paths, full, unverified, reasons)
    deferred = {name: values for name, values in frontend_shards.items()
                if (name in NATIVE_SHARDS and name not in native) or (name == 'metadata' and not native)}
    frontend_shards = {name: values for name, values in frontend_shards.items() if name not in deferred}
    tasks['frontend-kt']['ci'] = sorted(t for values in frontend_shards.values() for t in values)
    return {'version': 1, 'frontend_shards': frontend_shards, 'deferred_frontend_shards': deferred, 'paths': paths, 'selected': sorted(selected), 'packages': sorted(packages),
            'contours': contours, 'jobs': jobs, 'tasks': tasks, 'languages': sorted(languages),
            'unverified': sorted(unverified), 'reasons': reasons, 'codeql': {c: tasks_for({p for p in nodes if p.startswith(c + '/') and p != 'frontend-kt/plugins/android-studio'}, nodes, 'compile') for c in CONTOURS}}


def workflow_selection(plan):
    # Keep outputs/VERIFICATION_NEEDS bounded independently of changed file count.
    # Execution tasks, paths and diagnostics travel only in the plan artifact.
    return {'jobs': plan['jobs'], 'languages': plan['languages']}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base')
    parser.add_argument('--head', default='HEAD')
    parser.add_argument('--local', action='store_true')
    parser.add_argument('--all', action='store_true')
    parser.add_argument('--paths', type=Path)
    parser.add_argument('--output', type=Path)
    parser.add_argument('--github-output', type=Path)
    args = parser.parse_args()
    snapshot = json.loads(SNAPSHOT.read_text())
    fallback = args.all
    try:
        paths = args.paths.read_text().splitlines() if args.paths else changed_paths(args.base, args.head, args.local)
    except (ValueError, subprocess.CalledProcessError) as error:
        print(f'Cannot determine diff ({error}); selecting all checks', file=__import__('sys').stderr)
        paths, fallback = [], True
    plan = select(paths, snapshot, full=fallback)
    encoded = json.dumps(plan, separators=(',', ':'))
    if args.output:
        args.output.write_text(encoded + '\n')
    if args.github_output:
        with args.github_output.open('a') as f:
            f.write('selection=' + json.dumps(workflow_selection(plan), separators=(',', ':')) + '\n')
            f.write('frontend_matrix=' + json.dumps(sorted(plan['frontend_shards'])) + '\n')
            for name, enabled in plan['jobs'].items():
                f.write(f'{name}={str(enabled).lower()}\n')
    print(json.dumps(workflow_selection(plan)) if args.github_output else encoded)


if __name__ == '__main__':
    main()
