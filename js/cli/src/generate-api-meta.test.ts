import assert from 'node:assert/strict';
import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterEach, beforeEach, describe, it } from 'node:test';

import { buildApiMeta } from './generate-api-meta.ts';

let root: string;

beforeEach(async () => {
    root = await mkdtemp(join(tmpdir(), 'dsbuilder-api-meta-'));
    await writeFile(join(root, 'package.json'), JSON.stringify({ name: 'core', version: '1.0.0' }));
});

afterEach(() => rm(root, { recursive: true, force: true }));

/** Файл токенов `TextField.tokens.ts` со словарём CSS-переменных и словарём `runtimeProps`. */
const writeTokens = (tokens: string, runtimeProps?: string) =>
    writeFile(
        join(root, 'TextField.tokens.ts'),
        [
            `export const tokens = {\n${tokens}\n};`,
            ...(runtimeProps === undefined ? [] : [`export const runtimeProps = {\n${runtimeProps}\n};`]),
        ].join('\n\n'),
    );

const heightToken = `    /** @styleType dimension @styleProp height */\n    textFieldHeight: '--plasma-text-field-height',`;

const build = () => buildApiMeta({ source: root }, root);

describe('generate-api-meta', () => {
    it('рантайм-проп из runtimeProps: тип enum, список и значение по умолчанию', async () => {
        await writeTokens(
            heightToken,
            `    /** @styleType enum @styleValues none outer inner @styleDefault outer */\n    labelPlacement: 'labelPlacement',`,
        );
        const { metadata } = await build();

        assert.deepEqual(metadata, [
            {
                componentName: 'TextField',
                params: [
                    { paramName: 'labelPlacement', type: 'enum', id: 'labelPlacement', values: ['none', 'outer', 'inner'], default: 'outer' },
                    { paramName: 'textFieldHeight', type: 'dimension', id: 'height' },
                ],
            },
        ]);
    });

    it('объявления .d.ts: runtimeProps как тип литерала', async () => {
        await writeFile(
            join(root, 'TextField.tokens.d.ts'),
            `export declare const tokens: {\n${heightToken.replace(`: '--plasma-text-field-height',`, ': string;')}\n};\n` +
                `export declare const runtimeProps: {\n    /** @styleType enum @styleValues none outer @styleDefault none */\n    labelPlacement: string;\n};\n`,
        );
        const { metadata } = await build();

        assert.deepEqual(metadata[0].params[0], {
            paramName: 'labelPlacement',
            type: 'enum',
            id: 'labelPlacement',
            values: ['none', 'outer'],
            default: 'none',
        });
    });

    it('без runtimeProps мета прежняя', async () => {
        await writeTokens(heightToken);
        const { metadata } = await build();

        assert.deepEqual(metadata, [
            { componentName: 'TextField', params: [{ paramName: 'textFieldHeight', type: 'dimension', id: 'height' }] },
        ]);
    });

    for (const [title, annotation, message] of [
        ['нет @styleValues', '@styleType enum @styleDefault outer', /TextField runtimeProps\.labelPlacement: @styleValues/],
        ['пустой @styleValues', '@styleType enum @styleValues @styleDefault outer', /TextField runtimeProps\.labelPlacement: @styleValues/],
        ['@styleDefault вне списка', '@styleType enum @styleValues none outer @styleDefault inner', /TextField runtimeProps\.labelPlacement: @styleDefault "inner"/],
        ['нет @styleDefault', '@styleType enum @styleValues none outer', /TextField runtimeProps\.labelPlacement: @styleDefault is required/],
        ['тип не enum', '@styleType value @styleValues none @styleDefault none', /TextField runtimeProps\.labelPlacement: expected @styleType enum/],
    ] as const) {
        it(`ошибка рантайм-пропа: ${title}`, async () => {
            await writeTokens(heightToken, `    /** ${annotation} */\n    labelPlacement: 'labelPlacement',`);
            await assert.rejects(build(), message);
        });
    }

    it('ошибка: @styleProp ключа runtimeProps отличается от ключа', async () => {
        await writeTokens(
            heightToken,
            `    /** @styleType enum @styleProp placement @styleValues none outer @styleDefault outer */\n    labelPlacement: 'labelPlacement',`,
        );
        await assert.rejects(build(), /TextField runtimeProps\.labelPlacement: @styleProp "placement" must equal the key/);
    });

    it('@styleProp ключа runtimeProps, равный ключу, допустим', async () => {
        await writeTokens(
            heightToken,
            `    /** @styleType enum @styleProp labelPlacement @styleValues none outer @styleDefault outer */\n    labelPlacement: 'labelPlacement',`,
        );
        const { metadata } = await build();
        assert.equal(metadata[0].params[0].id, 'labelPlacement');
    });

    it('ошибка: id ключа runtimeProps совпадает с id CSS-токена компонента', async () => {
        await writeTokens(
            `${heightToken}\n    /** @styleType dimension @styleProp labelPlacement */\n    textFieldLabelOffset: '--plasma-text-field-label-offset',`,
            `    /** @styleType enum @styleValues none outer @styleDefault outer */\n    labelPlacement: 'labelPlacement',`,
        );
        await assert.rejects(
            build(),
            /TextField runtimeProps\.labelPlacement: id "labelPlacement" is the id of the CSS token textFieldLabelOffset/,
        );
    });

    it('ошибка: ключ runtimeProps совпадает с ключом CSS-токена без @styleProp', async () => {
        await writeTokens(
            `${heightToken}\n    /** @styleType value */\n    labelPlacement: '--plasma-text-field-label-placement',`,
            `    /** @styleType enum @styleValues none outer @styleDefault outer */\n    labelPlacement: 'labelPlacement',`,
        );
        await assert.rejects(build(), /TextField runtimeProps\.labelPlacement: id "labelPlacement" is the id of the CSS token labelPlacement\./);
    });

    it('CSS-токен другого компонента с тем же id ключ не отклоняет', async () => {
        await writeTokens(
            `${heightToken}\n    /** @styleType dimension @styleProp labelPlacement @styleComponent Select */\n    selectLabelOffset: '--plasma-select-label-offset',`,
            `    /** @styleType enum @styleValues none outer @styleDefault outer */\n    labelPlacement: 'labelPlacement',`,
        );
        const { metadata } = await build();
        assert.deepEqual(
            metadata.map(({ componentName }) => componentName),
            ['Select', 'TextField'],
        );
    });

    for (const [title, annotation] of [
        ['@styleType enum', '@styleType enum'],
        ['@styleValues', '@styleType value @styleValues a b'],
        ['@styleDefault', '@styleType value @styleDefault a'],
    ] as const) {
        it(`ошибка: ${title} в словаре CSS-переменных`, async () => {
            await writeTokens(`    /** ${annotation} */\n    textFieldMode: '--plasma-text-field-mode',`);
            await assert.rejects(build(), /token textFieldMode: .*allowed only in runtimeProps/);
        });
    }
});
