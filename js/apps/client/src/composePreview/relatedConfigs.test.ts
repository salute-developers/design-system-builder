import { describe, expect, it } from 'vitest';

import type { DesignSystem } from '../controllers';
import type { Meta } from '../controllers/componentBuilder/type';
import { loadWebBaseFixture } from './__fixtures__/webBaseSnapshot';
import { collectRelatedConfigs } from './relatedConfigs';

const fixture = loadWebBaseFixture();

/** Данные компонентов снимка `base` с заменой связей: так читается ДС после `version-core-entities-and-preview`. */
const designSystemWith = (deps: Record<string, Meta['deps']>): DesignSystem => {
    const data = fixture.designSystem
        .getComponentsData()
        .map((item) => (item.name in deps ? { ...item, deps: deps[item.name], composeParents: [] } : item));
    return { getComponentsData: () => data } as unknown as DesignSystem;
};

const namesOf = (designSystem: DesignSystem, component: string, described?: readonly string[]) =>
    collectRelatedConfigs(designSystem, fixture.config(component), new Map(), described).map((config) =>
        config.getName(),
    );

describe('collectRelatedConfigs', () => {
    it('adds a component named only by the plugin description', () => {
        const designSystem = designSystemWith({ ButtonGroup: [] });

        expect(namesOf(designSystem, 'ButtonGroup')).toEqual(['ButtonGroup']);
        expect(namesOf(designSystem, 'ButtonGroup', ['Button'])).toEqual(['ButtonGroup', 'Button']);
    });

    it('keeps dependencies of the design system without a description', () => {
        expect(namesOf(fixture.designSystem, 'ButtonGroup')).toEqual(['ButtonGroup', 'Button']);
    });

    it('merges both sources without repeats and skips the component itself', () => {
        expect(namesOf(fixture.designSystem, 'ButtonGroup', ['Button', 'ButtonGroup', 'Button'])).toEqual([
            'ButtonGroup',
            'Button',
        ]);
    });

    it('takes compose relatives from the description when the Core release has none', () => {
        const designSystem = designSystemWith({ Tabs: [] });

        expect(namesOf(designSystem, 'Tabs', ['IconTabItem', 'TabItem'])).toEqual(['Tabs', 'IconTabItem', 'TabItem']);
        expect(namesOf(designSystem, 'TabItem', ['Tabs'])).toEqual(['TabItem', 'Tabs']);
    });

    it('keeps the compose parent found in the design system data', () => {
        expect(namesOf(fixture.designSystem, 'TabItem')).toEqual(['TabItem', 'Tabs']);
    });

    it('skips a described component without data in the design system', () => {
        expect(namesOf(fixture.designSystem, 'ButtonGroup', ['Avatar'])).toEqual(['ButtonGroup', 'Button']);
    });
});
