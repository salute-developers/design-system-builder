import { constants } from 'node:fs';
import { copyFile, mkdir, readdir, readFile, writeFile } from 'node:fs/promises';
import { dirname, join, posix, relative, sep } from 'node:path';
import { componentKebab } from '../component-package.ts';
import { pageMetadata, type DocsNode, type DocsStructure } from './schema.ts';
import { readReactDoc } from './render.ts';
import { EmbeddedImages } from './assets.ts';
import { bundlePath } from './path.ts';
import { readReactProps } from './props.ts';

interface Page {
    file: string;
    route: string;
    path: string;
    title: string;
    canonical?: URL;
}

// Route /foo can be written by Docusaurus as foo.html or foo/index.html.
function routeOf(path: string): string {
    return path
        .replace(/\/+$/, '')
        .replace(/(?:^|\/)index\.html$/, '')
        .replace(/\.html$/, '');
}

async function buildFiles(root: string): Promise<Set<string>> {
    const entries = await readdir(root, { recursive: true, withFileTypes: true });
    const files = entries
        .filter((entry) => entry.isFile())
        .map((entry) => relative(root, join(entry.parentPath, entry.name)).split(sep).join('/'));
    return new Set(files.filter((file) => !/(?:^|\/)\.|[\\\p{Cc}]/u.test(file)));
}

function siteBase(pages: Page[]): URL | undefined {
    const page = pages.find((page) => page.canonical);
    if (!page?.canonical) {
        return undefined;
    }
    const pathname = routeOf(page.canonical.pathname) + '/';
    const suffix = bundlePath(page.route) + '/';
    if (!pathname.endsWith(suffix)) {
        throw new Error(`Canonical URL does not match the documentation route: ${page.file}`);
    }
    return new URL(pathname.slice(0, -suffix.length).replace(/\/$/, '') + '/', page.canonical.origin);
}

function localPath(pathname: string): string {
    return pathname
        .split('/')
        .map((segment) => {
            const decoded = decodeURIComponent(segment);
            if (['.', '..'].includes(decoded) || /[\\/\p{Cc}]/u.test(decoded)) {
                throw new Error('Invalid encoded path in documentation URL');
            }
            return decoded;
        })
        .join('/');
}

interface SiteLinks {
    publicBase?: URL;
    files: Set<string>;
    assets: Set<string>;
    embedded: EmbeddedImages;
    findPage: (route: string) => Page | undefined;
}

function indexLinks(pages: Page[], files: Set<string>): SiteLinks {
    const routes = new Map<string, Page>();
    const lowerRoutes = new Map<string, Page | undefined>();
    for (const page of pages) {
        if (routes.has(page.route)) {
            throw new Error(`Duplicate React documentation route: ${page.route}`);
        }
        routes.set(page.route, page);
        // Plasma links to /textfield/ when the deployed route is /TextField/.
        // Correct casing only for an unambiguous target.
        const lower = page.route.toLowerCase();
        lowerRoutes.set(lower, lowerRoutes.has(lower) ? undefined : page);
    }
    return {
        publicBase: siteBase(pages),
        findPage: (route) => routes.get(route) ?? lowerRoutes.get(route.toLowerCase()),
        files,
        assets: new Set(),
        embedded: new EmbeddedImages(),
    };
}

const localBase = new URL('https://react-docs.invalid/');

function markdownDestination(site: SiteLinks, page: Page, destination: string, kind: 'image' | 'link'): string {
    if (/^(?:$|[#?])/.test(destination)) {
        return destination;
    }
    const base = site.publicBase ?? localBase;
    const fallbackRoute = bundlePath(page.file).replace(/(^|\/)index\.html$/, '$1');
    const url = new URL(destination, page.canonical ?? new URL(fallbackRoute, base));
    const contentDir = posix.dirname('content/core/' + page.path);
    if (url.protocol === 'data:') {
        return site.embedded.destination(url, contentDir);
    }
    if (!['http:', 'https:', 'mailto:'].includes(url.protocol)) {
        throw new Error(`Unsupported documentation URL scheme in ${page.file}: ${url.protocol}`);
    }
    if (url.origin !== base.origin) {
        // Protocol-relative URLs also need a scheme outside the deployed website.
        return destination.startsWith('//') ? url.href : destination;
    }
    if (!url.pathname.startsWith(base.pathname) && url.pathname + '/' !== base.pathname) {
        return url.href;
    }
    const file = localPath(url.pathname.slice(base.pathname.length));
    const route = routeOf(file);
    const linked = kind === 'link' && (site.findPage(route) ?? site.findPage(route.replace(/\.md$/, '')));
    const suffix = url.search + url.hash;
    if (linked) {
        return posix.relative(contentDir, 'content/core/' + linked.path) + suffix;
    }
    if (site.files.has(file) && !file.endsWith('.html')) {
        site.assets.add(file);
        return posix.relative(contentDir, 'assets/core/' + bundlePath(file)) + suffix;
    }
    // Non-document HTML (for example the interactive search page) stays on the published site.
    const htmlRoutes = [file, route + '.html', posix.join(route, 'index.html')];
    if (site.publicBase && kind === 'link' && htmlRoutes.some((f) => site.files.has(f))) {
        return url.href;
    }
    throw new Error(`Missing local ${kind} in ${page.file}: ${destination}`);
}

function navigation(pages: Page[]): DocsStructure {
    const navigation: DocsNode[] = [];
    const groups = new Map<string, DocsNode[]>();
    for (const page of pages) {
        const segments = page.route.split('/');
        let parent = navigation;
        let key = '';
        for (const segment of segments.slice(0, -1)) {
            key = posix.join(key, segment);
            let children = groups.get(key);
            if (!children) {
                children = [];
                parent.push({ title: segment, items: children });
                groups.set(key, children);
            }
            parent = children;
        }
        const node: DocsNode = { title: page.title, path: page.path };
        const component = segments.at(-1)!;
        if (/^(?:components|beta|ai)\/(?:[\w-]+\/)*[\w-]+$/.test(page.route)) {
            const name = /^[A-Za-z][A-Za-z0-9]*$/.test(page.title) ? page.title : component;
            node.subjects = ['components.' + componentKebab(name)];
        }
        parent.push(node);
    }
    return { schemaVersion: '1.0', navigation };
}

async function readPages(build: string, files: Set<string>): Promise<Page[]> {
    const pages: Page[] = [];
    // The introduction precedes the sections in both supported Docusaurus layouts.
    const filesByRoute = [...files]
        .filter((file) => file.endsWith('.html'))
        .sort((left, right) => routeOf(left).localeCompare(routeOf(right), 'en'));
    for (const file of filesByRoute) {
        const doc = readReactDoc(await readFile(join(build, file), 'utf8'));
        if (!doc) {
            continue;
        }
        const metadata = pageMetadata.parse(doc);
        const route = routeOf(file);
        const page = {
            file,
            route,
            path: bundlePath(route || 'index') + '.md',
            title: metadata.title,
            canonical: metadata.canonical,
        };
        pages.push(page);
    }
    if (!pages.length) {
        throw new Error(`No rendered Docusaurus documentation pages in ${build}`);
    }

    return pages;
}

export async function writeReactSite(
    site: string,
    build: string,
    output: string,
    version: string,
): Promise<DocsStructure> {
    const files = await buildFiles(build);
    const pages = await readPages(build, files);
    const links = indexLinks(pages, files);
    const props = await readReactProps(site, version);
    for (const page of pages) {
        // Keep only one parsed HTML tree in memory while rendering a large deployment.
        const doc = readReactDoc(await readFile(join(build, page.file), 'utf8'));
        if (!doc) {
            throw new Error(`Documentation changed during generation: ${page.file}`);
        }
        const markdown = doc.markdown((url, kind) => markdownDestination(links, page, url, kind));
        const file = join(output, 'content/core', page.path);
        await mkdir(dirname(file), { recursive: true });
        await writeFile(file, markdown + props(page.title, page.path), { flag: 'wx' });
    }
    for (const asset of links.assets) {
        const file = join(output, 'assets/core', bundlePath(asset));
        await mkdir(dirname(file), { recursive: true });
        await copyFile(join(build, asset), file, constants.COPYFILE_EXCL);
    }
    await links.embedded.write(output);
    return navigation(pages);
}
