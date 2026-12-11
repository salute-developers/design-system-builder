import { createHash } from 'node:crypto';
import { mkdir, writeFile } from 'node:fs/promises';
import { join, posix } from 'node:path';

const extensions = new Map([
    ['image/png', 'png'],
    ['image/jpeg', 'jpg'],
    ['image/webp', 'webp'],
    ['image/gif', 'gif'],
    ['image/svg+xml', 'svg'],
    ['image/avif', 'avif'],
]);

/** Docusaurus can inline small images as data URLs. Bundle readers use local asset paths. */
export class EmbeddedImages {
    private readonly content = new Map<string, Buffer>();

    destination(url: URL, pageDirectory: string): string {
        const [header, data] = url.pathname.split(/,(.*)/s);
        const [mime, ...parameters] = header.toLowerCase().split(';');
        const extension = extensions.get(mime);
        if (!extension || data === undefined) {
            throw new Error(`Expected an embedded documentation image, found ${header.slice(0, 80)}`);
        }
        const bytes = parameters.includes('base64')
            ? Buffer.from(decodeURIComponent(data), 'base64')
            : Buffer.from(decodeURIComponent(data));
        const hash = createHash('sha256').update(bytes).digest('hex');
        const file = `assets/embedded/${hash}.${extension}`;
        this.content.set(file, bytes);
        return posix.relative(pageDirectory, file) + url.hash;
    }

    async write(output: string): Promise<void> {
        if (this.content.size === 0) {
            return;
        }
        await mkdir(join(output, 'assets/embedded'), { recursive: true });
        for (const [file, bytes] of this.content) {
            await writeFile(join(output, file), bytes);
        }
    }
}
