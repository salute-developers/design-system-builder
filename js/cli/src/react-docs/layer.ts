import { lstatSync } from 'node:fs';
import { copyFile, mkdir, readFile, realpath, stat, writeFile } from 'node:fs/promises';
import { join, posix, sep } from 'node:path';
import { parse, postprocess, preprocess } from 'micromark';
import { decodeString } from 'micromark-util-decode-string';

import { readJson, structure, type DocsNode, type DocsStructure } from './schema.ts';
import { EmbeddedImages } from './assets.ts';
import { bundlePath } from './path.ts';

const markdownPage = /\.mdx?$/i;

function validatePath(path: string) {
    if (
        path.split('/').some((part) => ['', '.', '..'].includes(part)) ||
        /[\\\p{Cc}]/u.test(path) ||
        /^[a-z]:/i.test(path)
    ) {
        throw new Error(`Unsafe documentation path: ${path}`);
    }
}

/** Index the original file paths and change the navigation paths to their archive spelling. */
function prepareUserPages(structure: DocsStructure) {
    const pages = new Map<string, 'published' | 'hidden' | 'hidden-group'>();
    function visit(nodes: DocsNode[], parentHidden: boolean) {
        const groups = new Set<string>();
        for (const node of nodes) {
            const hidden = parentHidden || node.hidden === true;
            if (node.path == null) {
                if (groups.has(node.title)) {
                    throw new Error(`Duplicate documentation group: ${node.title}`);
                }
                groups.add(node.title);
                visit(node.items ?? [], hidden);
            } else {
                if (node.items?.length) {
                    throw new Error(`Invalid documentation page: ${node.title} (${node.path})`);
                }
                validatePath(node.path);
                if (pages.has(node.path)) {
                    throw new Error(`Duplicate documentation page: ${node.path}`);
                }
                pages.set(node.path, parentHidden ? 'hidden-group' : node.hidden ? 'hidden' : 'published');
                node.path = bundlePath(node.path);
            }
        }
    }
    visit(structure.navigation, false);
    return pages;
}

function corePagesWithVisibility(nodes: DocsNode[], user: DocsNode[]) {
    const pages = new Map<string, boolean>();
    function visit(nodes: DocsNode[], user: DocsNode[], parentHidden: boolean) {
        const groups = new Map(user.filter((node) => node.path == null).map((node) => [node.title, node]));
        for (const node of nodes) {
            if (node.path != null) {
                pages.set(node.path, !parentHidden && !node.hidden);
            } else {
                const group = groups.get(node.title);
                visit(node.items ?? [], group?.items ?? [], parentHidden || (group?.hidden ?? node.hidden ?? false));
            }
        }
    }
    visit(nodes, user, false);
    return pages;
}

async function sourceFile(root: string, path: string) {
    const file = await realpath(join(root, path));
    if (!file.startsWith(root + sep) || !(await stat(file)).isFile()) {
        throw new Error(`Expected a file inside docs/: ${path}`);
    }
    return file;
}

function localLinkPath(urlPath: string, page: string) {
    const decoded = decodeURIComponent(urlPath.replace(/%(?![\da-f]{2})/gi, '%25'));
    if (/^(?:\/|[a-z]:)|\\/i.test(decoded)) {
        throw new Error(`Unsafe local link: ${urlPath}`);
    }
    const path = posix.join(posix.dirname(page), decoded);
    validatePath(path);
    return path;
}

/** Use a CommonMark angle destination when the package-relative URL contains spaces or parentheses. */
function formatDestination(path: string, suffix: string, angled: boolean) {
    const url = (path + suffix).replaceAll('&', '&amp;');
    if (!angled && !/[\s()<>]/.test(url)) {
        return url;
    }
    return '<' + url.replace(/[<>\\]/g, '\\$&') + '>';
}

async function copyPage(
    docs: string,
    output: string,
    page: string,
    publishedPages: Map<string, string>,
    copiedAssets: Set<string>,
    embedded: EmbeddedImages,
) {
    const source = await readFile(await sourceFile(docs, page), 'utf8');
    const pageInBundle = posix.join('content/user', bundlePath(page));
    const pageDir = posix.dirname(pageInBundle);
    const events = postprocess(
        parse()
            .document()
            .write(preprocess()(source, 'utf8', true)),
    );
    // micromark strips the BOM before measuring its token offsets.
    const bom = source.charCodeAt(0) === 0xfeff ? 1 : 0;
    let content = '';
    let cursor = 0;
    for (const [event, token] of events) {
        if (event !== 'enter' || !['resourceDestination', 'definitionDestination'].includes(token.type)) {
            continue;
        }
        const start = token.start.offset + bom;
        const end = token.end.offset + bom;
        const raw = source.slice(start, end);
        const angled = raw.startsWith('<');
        const url = decodeString(angled ? raw.slice(1, -1) : raw);
        if (url.startsWith('data:')) {
            content += source.slice(cursor, start) + embedded.destination(new URL(url), pageDir);
            cursor = end;
            continue;
        }
        if (url.startsWith('//')) {
            content += source.slice(cursor, start) + formatDestination('https:' + url, '', angled);
            cursor = end;
            continue;
        }
        if (/^(?:https?:|mailto:)/i.test(url)) {
            continue;
        }
        if (/^[a-z][a-z0-9+.-]*:/i.test(url)) {
            throw new Error(`Unsupported local URL in ${page}: ${url}`);
        }
        const urlPath = url.split(/[?#]/, 1)[0];
        if (!urlPath) {
            continue;
        }
        const path = localLinkPath(urlPath, page);
        const archivePath = bundlePath(path);
        let target = publishedPages.get(archivePath);
        if (!target) {
            if (markdownPage.test(path)) {
                throw new Error(`Markdown target is not a published page: ${path}`);
            }
            target = posix.join('assets/user', archivePath);
            if (!copiedAssets.has(path)) {
                const file = await sourceFile(docs, path);
                await mkdir(join(output, posix.dirname(target)), { recursive: true });
                await copyFile(file, join(output, target));
                copiedAssets.add(path);
            }
        }
        const relative = posix.relative(pageDir, target);
        if (posix.normalize(urlPath) === relative) {
            continue;
        }
        content += source.slice(cursor, start) + formatDestination(relative, url.slice(urlPath.length), angled);
        cursor = end;
    }
    await mkdir(join(output, pageDir), { recursive: true });
    await writeFile(join(output, pageInBundle), content + source.slice(cursor));
}

/** Stage the authored layer for the common CLI's path-based Core/user merge. */
export async function copyReactDocsUserLayer(workspaceDir: string, outputDir: string, coreStructure: DocsStructure) {
    const docs = join(await realpath(workspaceDir), 'docs');
    const userStructure = lstatSync(join(docs, 'structure.json'), { throwIfNoEntry: false })
        ? await readJson(await sourceFile(docs, 'structure.json'), structure)
        : { schemaVersion: coreStructure.schemaVersion, navigation: [] };
    const userPages = prepareUserPages(userStructure);
    const publishedPages = new Map<string, string>();
    const corePages = corePagesWithVisibility(coreStructure.navigation, userStructure.navigation);
    for (const [path, visible] of corePages) {
        if (visible) {
            publishedPages.set(path, posix.join('content/core', path));
        }
    }
    for (const [path, visibility] of userPages) {
        // A hidden group contributes no overrides to Core pages elsewhere in the tree.
        if (visibility === 'hidden-group') {
            continue;
        }
        const archivePath = bundlePath(path);
        if (visibility === 'published' && corePages.get(archivePath) !== false) {
            publishedPages.set(archivePath, posix.join('content/user', archivePath));
        } else {
            publishedPages.delete(archivePath);
        }
    }
    const copiedAssets = new Set<string>();
    const embedded = new EmbeddedImages();
    for (const [path, visibility] of userPages) {
        if (visibility !== 'published' || !publishedPages.has(bundlePath(path))) {
            continue;
        }
        try {
            await copyPage(docs, outputDir, path, publishedPages, copiedAssets, embedded);
        } catch (error) {
            throw new Error(`Cannot package docs/${path}: ${(error as Error).message}`, { cause: error });
        }
    }
    await embedded.write(outputDir);
    await writeFile(join(outputDir, 'structure-user.json'), JSON.stringify(userStructure, null, 2) + '\n');
}
