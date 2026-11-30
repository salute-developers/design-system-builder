import { lstatSync } from 'node:fs';
import { mkdir, mkdtemp, realpath, rename, rm, writeFile } from 'node:fs/promises';
import { basename, dirname, join, resolve, sep } from 'node:path';
import { parseArgs } from 'node:util';

import { isEntrypoint } from '../entrypoint.ts';
import { copyReactDocsUserLayer } from './layer.ts';
import { writeReactSite } from './site.ts';

import { library, readJson } from './schema.ts';

function contains(directory: string, path: string): boolean {
    return path === directory || path.startsWith(directory + sep);
}

function directoryExists(path: string): boolean {
    const entry = lstatSync(path, { throwIfNoEntry: false });
    if (entry && !entry.isDirectory()) {
        throw new Error(`Expected a directory, found a file or symlink: ${path}`);
    }
    return Boolean(entry);
}

function defaultSite(workspace: string): string {
    const parent = dirname(workspace);
    if (basename(parent) !== 'design-systems') {
        throw new Error('Specify --site or DSBUILDER_REACT_DOCS_SITE for a workspace outside plasma/design-systems');
    }
    return join(dirname(parent), 'website', basename(workspace) + '-docs');
}

function defaultPackage(site: string): string {
    const parent = dirname(site);
    if (basename(parent) !== 'website' || !basename(site).endsWith('-docs')) {
        throw new Error('Specify --package-json or DSBUILDER_REACT_DOCS_PACKAGE for a standalone documentation site');
    }
    return join(dirname(parent), 'packages', basename(site).slice(0, -'-docs'.length), 'package.json');
}

async function writeJson(path: string, data: unknown): Promise<void> {
    await mkdir(dirname(path), { recursive: true });
    await writeFile(path, JSON.stringify(data, null, 2) + '\n');
}

/** Produce the two input layers consumed by the shared Kotlin docs merger and archive writer. */
export async function main(args: string[] = process.argv.slice(2)): Promise<void> {
    const { values } = parseArgs({
        args,
        options: {
            sdds: { type: 'string', default: '.sdds' },
            site: { type: 'string' },
            'package-json': { type: 'string' },
            help: { type: 'boolean', short: 'h' },
        },
    });
    if (values.help) {
        console.log(`Generate a React documentation tree from a local Docusaurus build.

Usage: dsbuilder-web-generator docs --sdds <directory> [--site <directory>] [--package-json <file>]

The workspace is the parent of --sdds (default .sdds). Site and package paths resolve from it.
The site defaults to plasma/website/<vertical>-docs and must contain a built build/ directory.
The artifact name and version come from plasma/packages/<vertical>/package.json.
DSBUILDER_REACT_DOCS_SITE and DSBUILDER_REACT_DOCS_PACKAGE can supply these paths.
The result is written to <sdds>/temp/docs.`);
        return;
    }
    const input = resolve(values.sdds);
    const workspace = await realpath(dirname(input));
    const sdds = join(workspace, basename(input));
    const site = await realpath(
        resolve(workspace, values.site ?? process.env.DSBUILDER_REACT_DOCS_SITE ?? defaultSite(workspace)),
    );
    const packagePath = await realpath(
        resolve(workspace, values['package-json'] ?? process.env.DSBUILDER_REACT_DOCS_PACKAGE ?? defaultPackage(site)),
    );
    const build = join(site, 'build');
    if (!directoryExists(build)) {
        throw new Error(`Build the Docusaurus site first. Missing directory: ${build}`);
    }

    const temp = join(sdds, 'temp');
    const output = join(temp, 'docs');
    for (const directory of [sdds, temp, output]) {
        directoryExists(directory);
    }
    if (
        [site, packagePath].some((input) => contains(output, input)) ||
        [build, join(workspace, 'docs')].some((input) => contains(input, output))
    ) {
        throw new Error(`React documentation inputs overlap the output directory: ${output}`);
    }
    const { name, version } = await readJson(packagePath, library);
    const artifact = { id: name, version };
    await mkdir(temp, { recursive: true });
    const stage = await mkdtemp(join(temp, 'react-docs-'));
    const next = join(stage, 'docs');
    const previous = join(stage, 'previous');
    let backupPending = false;
    try {
        await mkdir(next);
        const core = await writeReactSite(site, build, next, artifact.version);
        await copyReactDocsUserLayer(workspace, next, core);
        await writeJson(join(next, 'structure-core.json'), core);
        await writeJson(join(next, 'meta/platform-context.json'), { platform: 'react', artifact });

        if (directoryExists(output)) {
            await rename(output, previous);
            backupPending = true;
        }
        try {
            await rename(next, output);
        } catch (error) {
            // Preserve the backup if an I/O error also prevents restoring it.
            if (backupPending) {
                await rename(previous, output);
            }
            backupPending = false;
            throw error;
        }
        backupPending = false;
    } finally {
        if (!backupPending) {
            await rm(stage, { recursive: true, force: true });
        }
    }
    console.log(`Generated React documentation in ${output}`);
}

if (isEntrypoint(import.meta.url)) {
    main().catch((error: unknown) => {
        console.error(error instanceof Error ? error.message : String(error));
        process.exitCode = 1;
    });
}
