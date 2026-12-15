import { readFile } from 'node:fs/promises';
import { z } from 'zod';

export interface DocsNode {
    title: string;
    path?: string | null;
    items?: DocsNode[] | null;
    subjects?: string[] | null;
    merge?: string | null;
    hidden?: boolean | null;
}

const nonempty = z.string().regex(/\S/);
const node: z.ZodType<DocsNode> = z.lazy(() =>
    z.object({
        title: nonempty,
        path: z
            .string()
            .regex(/\.mdx?$/i)
            .nullish(),
        items: z.array(node).nullish(),
        subjects: z.array(z.string()).nullish(),
        merge: z
            .string()
            .regex(/^(append|prepend|replace)$/i)
            .nullish(),
        hidden: z.boolean().nullish(),
    }),
);

export const structure = z.object({ schemaVersion: z.literal('1.0'), navigation: z.array(node) });
export type DocsStructure = z.infer<typeof structure>;

export const pageMetadata = z.object({
    title: nonempty,
    canonical: z
        .httpUrl()
        .transform((href) => new URL(href))
        .optional(),
});

export const sandbox = z.object({
    files: z.object({
        'src/App.js': z.object({
            content: z.string(),
            isBinary: z.literal(false).optional(),
        }),
    }),
});

export const library = z.object({ name: nonempty, version: nonempty });
export const mcpManifest = z.object({ version: nonempty, paths: z.object({ components: nonempty.optional() }) });
export const componentIndex = z.array(z.object({ href: nonempty }));
const prop = z.object({
    name: nonempty,
    type: z.string(),
    required: z.boolean(),
    default: z.string(),
    description: z.string(),
});
export type ComponentProp = z.infer<typeof prop>;
export const passport = z.object({
    name: nonempty,
    category: nonempty,
    api: z.object({ props: z.array(prop) }),
});

export async function readJson<T>(file: string, schema: z.ZodType<T>): Promise<T> {
    try {
        const text = await readFile(file, 'utf8');
        return schema.parse(JSON.parse(text.replace(/^\uFEFF/, '')));
    } catch (error) {
        throw new Error(`Invalid documentation input ${file}: ${(error as Error).message}`, { cause: error });
    }
}
