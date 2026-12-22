import assert from 'node:assert/strict';
import { describe, it } from 'node:test';

import { createTypographyTokens } from './generator/themeBuilder/creators/createTypographyTokens.ts';
import type { TokenType } from './generator/themeBuilder/types/index.ts';

const token = (name: string): TokenType =>
    ({
        type: 'typography',
        name,
        tags: name.split('.'),
        displayName: name,
        description: name,
        enabled: true,
    }) as TokenType;

const value = (family: string) => ({
    fontFamilyRef: `fontFamily.${family}`,
    fontSize: '1rem',
    fontWeight: '400',
    lineHeight: '1.25rem',
    letterSpacing: 'normal',
    fontStyle: 'normal',
});

describe('createTypographyTokens', () => {
    it('выпускает свои группы и стили с произвольным именем рядом с системными', () => {
        const names = ['screen-s.body.m.normal', 'screen-s.header.h1.bold', 'screen-s.caption.promo-title.medium'];
        const typography = {
            'screen-s.body.m.normal': value('body'),
            'screen-s.header.h1.bold': value('header'),
            'screen-s.caption.promo-title.medium': value('caption'),
        };
        const fontFamily = {
            body: { name: 'SB Sans Text' },
            header: { name: 'SB Sans Display' },
            caption: { name: 'SB Sans Caption' },
        };

        const { light } = createTypographyTokens(typography, fontFamily, names.map(token));

        assert.match(light.root, /--plasma-typo-caption-font-family: 'SB Sans Caption', sans-serif;/);
        assert.match(
            light.root,
            /--plasma-typo-caption-promo-title-medium-font-family: var\(--plasma-typo-caption-font-family\);/,
        );
        assert.match(light.root, /--plasma-typo-body-m-font-family: var\(--plasma-typo-body-font-family\);/);
        assert.match(light.screens.screenS, /--plasma-typo-h1-bold-font-size: 1rem;/);
        assert.match(light.screens.screenS, /--plasma-typo-caption-promo-title-medium-font-size: 1rem;/);
    });

    it('называет переменные своей группы `constructor` её именем, а не свойством Object.prototype', () => {
        const names = ['screen-s.constructor.m.normal'];
        const typography = { 'screen-s.constructor.m.normal': value('constructor') };
        const fontFamily = { constructor: { name: 'SB Sans Constructor' } };

        const css = createTypographyTokens(typography, fontFamily, names.map(token)).light;
        const js = createTypographyTokens(typography, fontFamily, names.map(token), true).light;

        assert.match(css.root, /--plasma-typo-constructor-font-family: 'SB Sans Constructor', sans-serif;/);
        assert.match(css.screens.screenS, /--plasma-typo-constructor-m-font-size: 1rem;/);
        assert.match(js.screens.screenS, /export const constructorM = \{/);
        assert.doesNotMatch(js.screens.screenS, /native code/);
    });

    it('собирает набор на каждый экран по тегу и основу от первого экрана', () => {
        const names = ['tablet.body.m.normal', 'wide2.body.m.normal'];
        const typography = Object.fromEntries(names.map((name) => [name, value('body')]));
        const breakpoints = [
            { name: 'tablet', to: 959 },
            { name: 'wide2', from: 960 },
            { name: 'empty', from: 2000 },
        ];

        const css = createTypographyTokens(
            typography,
            { body: { name: 'SB Sans Text' } },
            names.map(token),
            false,
            breakpoints,
        ).light;

        assert.deepEqual(Object.keys(css.screens), ['tablet', 'wide2', 'empty']);
        assert.match(css.screens.tablet, /--plasma-typo-body-m-font-size: 1rem;/);
        assert.match(css.screens.wide2, /--plasma-typo-body-m-font-size: 1rem;/);
        assert.equal(css.screens.empty, '');
        assert.match(css.root, /--plasma-typo-body-m-font-family: var\(--plasma-typo-body-font-family\);/);
    });

    it('даёт пустой набор каждому экрану темы без типографики, в том числе `constructor`', () => {
        const { light } = createTypographyTokens({}, {}, [], false, [{ name: 'constructor' }]);

        assert.equal(Object.hasOwn(light.screens, 'constructor'), true);
        assert.equal(light.screens.constructor, '');
    });

    it('прерывает генерацию, если два стиля дают одну переменную', () => {
        const typography = {
            'screen-s.body.m.normal': value('body'),
            'screen-s.header.body-m.normal': value('header'),
        };
        assert.throws(
            () => createTypographyTokens(typography, {}, Object.keys(typography).map(token)),
            /screen-s\.body\.m\.normal и screen-s\.header\.body-m\.normal дают одну переменную пакета body-m/,
        );
    });
});
