"""Read and validate the Gradle model snapshot without starting Gradle or an IDE."""
import hashlib
import json
import os
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SNAPSHOT = ROOT / '.verification/module-graph.json'
EXCLUDED = {'.git', '.gradle', '.kotlin', 'build', 'node_modules', '.worktrees', '.agent-workflow'}


def inputs(root, contour):
    result = {}
    for directory, directories, files in os.walk(root / contour):
        directories[:] = [name for name in directories if name not in EXCLUDED and name != '.intellijPlatform']
        for name in files:
            path = Path(directory) / name
            if path.name.endswith(('.gradle.kts', '.gradle')) or ('build-system' in path.parts and path.suffix == '.kt') or path.name in {
                'gradle.properties', 'libs.versions.toml', 'gradle-wrapper.properties',
                'gradle-wrapper.jar', 'gradle-daemon-jvm.properties', 'gradlew', 'gradlew.bat',
            }:
                result[path.relative_to(root).as_posix()] = hashlib.sha256(path.read_bytes()).hexdigest()
    return dict(sorted(result.items()))


def combine(directory, root=ROOT):
    builds = [json.loads(p.read_text()) for p in sorted(Path(directory).glob('*.json'))]
    nodes = {}
    coordinates = {}
    for build in builds:
        for p in build['projects']:
            if '/build-system' in p['directory']:
                continue
            node = dict(p, build=build['directory'], dependencies=[], unit_tasks=p.get('unit_tasks', []))
            nodes[p['directory']] = node
            coordinates.setdefault(p['coordinate'], []).append(p['directory'])
    for build in builds:
        for project in build['projects']:
            node = nodes.get(project['directory'])
            if node is None:
                continue
            for dep in project['dependencies']:
                if 'project' in dep:
                    candidates = [p['directory'] for p in build['projects'] if p['path'] == dep['project']]
                elif dep.get('module', '').startswith('com.dsbuilder.'):
                    candidates = coordinates.get(dep['module'], [])
                    if len(candidates) != 1:
                        raise ValueError(f'Unresolved local dependency: {project["directory"]}: {dep}')
                elif 'files' in dep:
                    candidates = []
                    for file in dep['files']:
                        owners = sorted((p for p in nodes if file == p or file.startswith(p + '/')), key=len, reverse=True)
                        if owners and owners[0] != project['directory']:
                            node['dependencies'].append(owners[0])
                    continue
                elif 'opaque' in dep:
                    raise ValueError(f'Unsupported dependency: {project["directory"]}: {dep}')
                else:
                    continue
                if len(candidates) != 1:
                    raise ValueError(f'Ambiguous project dependency: {dep}')
                node['dependencies'].extend(candidates)
            node['dependencies'] = sorted(set(node['dependencies']))
            node['tasks'] = sorted(t for t in node['tasks'] if t in {
                'test', 'jvmTest', 'integrationTest', 'jvmIntegrationTest', 'detekt', 'spotlessCheck',
                'build', 'allTests', 'compileKotlin', 'compileKotlinJvm', 'compileJava',
                'testLocalInfrastructure', 'buildPlugin', 'releaseToolsTest', 'npmPackCliNodeSmoke', 'linkReleaseExecutableMingwX64',
            })
    for contour in ('backend-kt', 'frontend-kt'):
        if contour not in {b['directory'] for b in builds}:
            raise ValueError(f'Missing configured build: {contour}')
    return {'version': 3, 'inputs': {c: inputs(root, c) for c in ('backend-kt', 'frontend-kt')},
            'nodes': dict(sorted(nodes.items()))}


if __name__ == '__main__':
    import argparse
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('export_directory')
    parser.add_argument('--output', type=Path, default=SNAPSHOT)
    args = parser.parse_args()
    args.output.write_text(json.dumps(combine(args.export_directory), indent=2) + '\n')
