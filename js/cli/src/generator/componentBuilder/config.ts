import {
    buildRuntimeRules,
    variationTreeOrder,
    type RuntimeKey,
    type RuntimeKeySpec,
    type RuntimeRuleData,
    type RuntimeSource,
} from '../../web-mapping/index.ts';
import type { CombinationConfig, ComponentAPI, ComponentVariation, Meta, State } from './type.ts';
import { EnumProp, Props } from './props/index.ts';
import { Variation } from './variation.ts';
import { Default } from './default.ts';
import { Combination, type CombinationMember } from './combination.ts';

/** Правила рантайм-пропсов одной конфигурации и ключи из API-меты; `skipped` — значения вне списка. */
export interface RuntimeSpecData {
    keys: Record<string, RuntimeKeySpec>;
    rules: RuntimeRuleData[];
    skipped: Array<{ property: string; value: string }>;
}

/** Значения рантайм-пропсов набора свойств по ключам `runtimeProps` ядра. */
const runtimeValuesOf = (props: Props): Record<string, string> =>
    props
        .getList()
        .reduce<Record<string, string>>(
            (acc, prop) => (prop instanceof EnumProp ? { ...acc, ...prop.getRuntimeValue() } : acc),
            {},
        );

export class Config {
    private name: string;

    private description: string;

    private defaults: Default[];

    private variations: Variation[] = [];

    private invariants: Props;

    private combinations: Combination[] = [];

    private runtimeKeys: RuntimeKey[];

    /** Имя конфигурации (`default`, `clear`): по нему выбираются шаблоны web-параметров. */
    private configurationName: string | undefined;

    constructor(meta: Meta, configID?: string) {
        const { name, description, sources } = meta;

        this.name = name;
        this.description = description;

        const { api, configs, variations } = sources;
        this.runtimeKeys = sources.runtimeProps ?? [];

        const source = configID ? configs.find((item) => item.id === configID) : configs[0];
        const config = source?.config;
        this.configurationName = source?.name;

        if (!config) {
            this.variations = variations.map(({ id, name }) => new Variation(name, { id, styles: [] }, api));
            this.defaults = [];
            this.invariants = new Props(null, api);

            return;
        }

        // Порядок дерева «Структуры»: вариации в порядке модели, вариация с ролью цветовой схемы последней.
        this.variations = variationTreeOrder(
            config.variations.map((item) => {
                const variation = this.getVariationName(variations, item.id);

                return new Variation(variation, item, api);
            }),
            (item) => item.getID() === config.colorSchemeVariationID,
        );

        this.combinations = (config.combinations ?? [])
            .map((item) => this.toCombination(item, api))
            .filter((item): item is Combination => item !== null);

        this.invariants = new Props(config.invariantProps, api);

        this.defaults = config.defaultVariations.map((item) => {
            const variation = this.getVariationName(variations, item.variationID);
            const style = this.getStyleName(item.variationID, item.styleID);

            return new Default(variation, item.variationID, style, item.styleID);
        });
    }

    public getConfigurationName() {
        return this.configurationName;
    }

    public getName() {
        return this.name;
    }

    public getDescription() {
        return this.description;
    }

    public getDefaults() {
        return this.defaults;
    }

    public getVariations() {
        return this.variations;
    }

    public getInvariants() {
        return this.invariants;
    }

    /** Пересечения вариаций; члены — в порядке дерева. */
    public getCombinations() {
        return this.combinations;
    }

    /** Значения `enum` по источникам: инвариант, стили вариаций, пересечения. */
    private getRuntimeSources(): RuntimeSource[] {
        const variations = this.variations.flatMap((variation) =>
            (variation.getStyles() ?? []).map(
                (style): RuntimeSource => ({
                    kind: 'variation',
                    when: { [variation.getName()]: variation.isFlag() ? true : style.getName() },
                    values: runtimeValuesOf(style.getProps()),
                }),
            ),
        );
        const combinations = this.combinations.map(
            (combination): RuntimeSource => ({
                kind: 'combination',
                when: combination.getWhen(),
                values: runtimeValuesOf(combination.getProps()),
            }),
        );
        const invariant: RuntimeSource = { kind: 'invariant', when: {}, values: runtimeValuesOf(this.invariants) };

        return [invariant, ...variations, ...combinations].filter((source) => Object.keys(source.values).length > 0);
    }

    /**
     * Ключи и правила рантайм-пропсов в общем порядке перекрытия; `null`, если у компонента нет рантайм-пропа в API-мете.
     * Ключи берутся из меты, поэтому спецификация есть и у конфигурации без единого значения `enum`.
     */
    public getRuntimeSpec(): RuntimeSpecData | null {
        if (this.runtimeKeys.length === 0) {
            return null;
        }
        const keys = Object.fromEntries(
            this.runtimeKeys.map((key): [string, RuntimeKeySpec] => [key.name, { values: key.values, default: key.default }]),
        );
        const { rules, skipped } = buildRuntimeRules(
            this.getRuntimeSources(),
            this.variations.map((variation) => variation.getName()),
            keys,
        );

        return { keys, rules, skipped };
    }

    /** Пересечение по идентификаторам стилей; член, которого нет среди вариаций конфигурации, исключает пересечение. */
    private toCombination(item: CombinationConfig, api: ComponentAPI[]) {
        const members = this.variations.flatMap((variation): CombinationMember[] => {
            const style = variation.getStyles()?.find((candidate) => item.styleIDs.includes(candidate.getID()));
            return style ? [{ variation: variation.getName(), style: style.getName(), flag: variation.isFlag() }] : [];
        });
        if (members.length !== item.styleIDs.length || members.length < 2) {
            return null;
        }

        return new Combination(members, item.props, api);
    }

    public getVariation(variationID?: string) {
        if (!variationID) {
            return;
        }

        return this.variations.find((item) => item.getID() === variationID);
    }

    private getProps(variationID?: string, styleID?: string) {
        const isVariationToken = variationID && styleID;

        return isVariationToken ? this.getStyleByVariation(variationID, styleID)?.getProps() : this.invariants;
    }

    private getVariationName(variations: ComponentVariation[], id: string) {
        return variations.find((variation) => variation.id === id)?.name || '';
    }

    private getStyleName(variationID: string, styleID: string) {
        return this.getStyleByVariation(variationID, styleID)?.getName() || '';
    }

    public getStyleByVariation(variationID: string, styleID?: string) {
        const styles = this.variations.find((item) => item.getID() === variationID);

        return styles?.getStyle(styleID);
    }

    public updateDefaults(variationID: string, newStyledID: string) {
        const defaultItem = this.defaults.find((item) => item.getVariationID() === variationID);
        const style = this.getStyleName(variationID, newStyledID);

        if (defaultItem) {
            defaultItem.setStyle(style, newStyledID);

            return;
        }

        const variation = this.variations.find((v) => v.getID() === variationID);
        const newDefault = new Default(variation?.getName() || '', variationID, style, newStyledID);
        this.defaults.push(newDefault);
    }

    public removeDefault(variationID: string) {
        this.defaults = this.defaults.filter((item) => item.getVariationID() !== variationID);
    }

    public updateToken(tokenID: string, value: string | number, variationID?: string, styleID?: string) {
        const props = this.getProps(variationID, styleID);
        const prop = props?.getProp(tokenID);

        prop?.setValue(value);
    }

    public addToken(
        tokenID: string,
        value: string | number,
        api: ComponentAPI[],
        variationID?: string,
        styleID?: string,
    ) {
        const props = this.getProps(variationID, styleID);

        props?.addProp(tokenID, value, api);
    }

    public removeToken(id: string, variationID?: string, styleID?: string) {
        if (!variationID || !styleID) {
            this.invariants?.removeProp(id);
            return;
        }

        const item = this.getStyleByVariation(variationID, styleID);
        item?.getProps().removeProp(id);
    }

    public addVariationStyle(api: ComponentAPI[], variationID: string, styleName: string) {
        const item = this.variations.find((item) => item.getID() === variationID);

        item?.addStyle(styleName, api);
    }

    public removeVariationStyle(variationID?: string, styleID?: string) {
        if (!variationID || !styleID) {
            return;
        }

        const item = this.variations.find((item) => item.getID() === variationID);

        item?.removeStyle(styleID);
    }

    public addTokenState(tokenID: string, value: State, variationID?: string, styleID?: string) {
        const props = this.getProps(variationID, styleID);
        const prop = props?.getProp(tokenID);

        prop?.addState(value);
    }

    public updateTokenState(tokenID: string, name: string, value: State, variationID?: string, styleID?: string) {
        const props = this.getProps(variationID, styleID);
        const prop = props?.getProp(tokenID);

        prop?.setState(name, value);
    }

    public removeTokenState(tokenID: string, name: string, variationID?: string, styleID?: string) {
        const props = this.getProps(variationID, styleID);
        const prop = props?.getProp(tokenID);

        prop?.removeState(name);
    }

    public updateTokenAdjustment(
        tokenID: string,
        value: string | number | undefined,
        variationID?: string,
        styleID?: string,
    ) {
        const props = this.getProps(variationID, styleID);
        const prop = props?.getProp(tokenID);

        prop?.setAdjustment(value);
    }

    public getMeta() {
        const newDefaultVariations = this.defaults.map((item) => ({
            variationID: item.getVariationID(),
            styleID: item.getStyleID(),
        }));

        const newInvariantProps = this.invariants.getList().map((item) => ({
            id: item.getID(),
            value: item.getValue(),
            states: item.getStates(),
            adjustment: item.getAdjustment(),
        }));

        const newVariations = this.variations.map((item) => ({
            id: item.getID(),
            styles: item.getStyles()?.map((style) => ({
                name: style.getName(),
                id: style.getID(),
                intersections: style.getIntersections(),
                props: style
                    .getProps()
                    ?.getList()
                    .map((prop) => ({
                        id: prop.getID(),
                        value: prop.getValue(),
                        states: prop.getStates(),
                        adjustment: prop.getAdjustment(),
                    })),
            })),
        }));

        return {
            defaultVariations: newDefaultVariations,
            variations: newVariations,
            invariantProps: newInvariantProps,
        };
    }
}
