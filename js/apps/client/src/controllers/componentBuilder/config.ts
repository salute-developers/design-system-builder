import type { ComponentAPI, ComponentPlatform, ComponentVariation, Meta, State } from './type';
import { EnumProp, Props } from './props';
import { Variation } from './variation';
import { Default } from './default';

/** Значения свойств, действующие, когда выбраны все стили из `styleIDs`. */
export interface Combination {
    authoredId?: string;
    styleIDs: string[];
    props: Props;
}

export class Config {
    private name: string;

    private description: string;

    private defaults: Default[];

    private variations: Variation[] = [];

    private invariants: Props;
    private combinations: Combination[] = [];
    private appearanceName = '';
    private revision = 0;
    private readonly previewMetadata?: Meta['preview'];
    private readonly meta: Meta;

    private configurationId?: string;

    private variationNames = new Map<string, string>();

    /** Роль цветовой схемы из модели оформления; `undefined` — данные без роли, она узнаётся по имени. */
    private colorSchemeVariationID?: string | null;

    private readonly platform: ComponentPlatform;
    private readonly coreReleaseId?: string;
    private readonly coreSelectionRevision?: number;
    private readonly componentId?: string;

    constructor(meta: Meta, configID?: string) {
        const { name, description, sources } = meta;
        this.meta = meta;

        this.name = name;
        this.description = description;
        const { api, configs, variations } = sources;
        this.previewMetadata = meta.preview;
        this.platform = meta.platform ?? 'web';
        this.coreReleaseId = meta.serverBinding?.coreReleaseId;
        this.coreSelectionRevision = meta.serverBinding?.coreSelectionRevision;
        this.componentId = meta.serverBinding?.componentId;

        const appearance = configID ? configs.find((item) => item.id === configID) : configs[0];
        const config = appearance?.config;
        this.appearanceName = appearance?.name ?? '';
        this.configurationId = appearance?.id;

        if (!config) {
            this.variations = variations.map(({ id, name }) => new Variation(name, { id, styles: [] }, api));
            this.defaults = [];
            this.invariants = new Props(null, api);

            return;
        }

        // Имя оси в конфигурации важнее имени вариации каталога: ось может быть переименована только здесь.
        this.variationNames = new Map(config.variations.flatMap((item) => (item.name ? [[item.id, item.name]] : [])));
        this.colorSchemeVariationID = config.colorSchemeVariationID;
        this.variations = config.variations.map((item) => {
            const variation = this.getVariationName(variations, item.id);

            return new Variation(variation, item, api);
        });

        this.invariants = new Props(config.invariantProps, api);
        this.combinations = (config.combinations ?? []).map((item) => ({
            styleIDs: item.styleIDs,
            authoredId: item.authoredId,
            props: new Props(item.props, api),
        }));

        this.defaults = config.defaultVariations.map((item) => {
            const variation = this.getVariationName(variations, item.variationID);
            const style = this.getStyleName(item.variationID, item.styleID);

            return new Default(variation, item.variationID, style, item.styleID);
        });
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

    /** Значения свойств для сочетаний стилей нескольких вариаций (например, `size` и `gap`). */
    /** Имена вариаций из каталога компонента по ID: не зависят от переименования оси в конфигурации. */
    public getCatalogVariationNames(): ReadonlyMap<string, string> {
        return new Map(this.meta.sources.variations.map(({ id, name }) => [id, name]));
    }

    /**
     * ID вариации с ролью цветовой схемы оформления. `null` — роль не назначена, `undefined` — данные о роли не пришли
     * (прежний сервер, локальные данные).
     */
    public getColorSchemeVariationID() {
        return this.colorSchemeVariationID;
    }

    public getCombinations() {
        return this.combinations;
    }

    /** Имя конфигурации (appearance): на неё ссылаются свойства-ссылки других компонентов. */
    /** Конфигурации компонента; конфигурация по умолчанию — первой. */
    public getConfigurations() {
        return this.meta.sources.configs.map(({ id, name, isDefault }) => ({
            id,
            name,
            isDefault: Boolean(isDefault),
        }));
    }

    /** ID компонента на сервере; у заглушки и локальных данных — `undefined`. */
    public getComponentId() {
        return this.meta.serverBinding?.componentId;
    }

    /** ID открытой конфигурации (`appearance`); у заглушки без конфигураций — `undefined`. */
    public getConfigurationId() {
        return this.configurationId;
    }

    /** Экземпляр того же компонента, открытый на другой конфигурации. */
    public withConfiguration(configurationId: string) {
        return new Config(this.meta, configurationId);
    }

    public getAppearanceName() {
        return this.appearanceName;
    }

    public getInvariants() {
        return this.invariants;
    }

    /** Core той модели, из которой построено оформление; не входит в конфигурацию генератора. */
    /** Ревизия исходной модели, которую сохраняют вместе с локальной правкой. */
    public getCoreSelectionRevision() {
        return this.coreSelectionRevision;
    }

    public getCoreReleaseId() {
        return this.coreReleaseId;
    }

    public getPlatform() {
        return this.platform;
    }

    public getPreviewMetadata() {
        return {
            componentId: this.previewMetadata?.compose?.componentId,
            storyId: this.previewMetadata?.compose?.storyId,
        };
    }

    public getRevision() {
        return this.revision;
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
        return this.variationNames.get(id) || variations.find((variation) => variation.id === id)?.name || '';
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

        // Значение `enum` — только литерал: прежние поправка, прозрачность и состояния записи сбрасываются.
        if (prop instanceof EnumProp) prop.setLiteral(String(value));
        else prop?.setValue(value);
        this.revision += 1;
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
        this.revision += 1;
    }

    public removeToken(id: string, variationID?: string, styleID?: string) {
        if (!variationID || !styleID) {
            this.invariants?.removeProp(id);
            this.revision += 1;
            return;
        }

        const item = this.getStyleByVariation(variationID, styleID);
        item?.getProps().removeProp(id);
        this.revision += 1;
    }

    public addVariationStyle(api: ComponentAPI[], variationID: string, styleName: string) {
        const item = this.variations.find((item) => item.getID() === variationID);

        item?.addStyle(styleName, api);
        this.revision += 1;
    }

    public removeVariationStyle(variationID?: string, styleID?: string) {
        if (!variationID || !styleID) {
            return;
        }

        const item = this.variations.find((item) => item.getID() === variationID);

        item?.removeStyle(styleID);
        this.revision += 1;
    }

    public addTokenState(tokenID: string, value: State, variationID?: string, styleID?: string) {
        const props = this.getProps(variationID, styleID);
        const prop = props?.getProp(tokenID);

        prop?.addState(value);
        this.revision += 1;
    }

    public updateTokenState(tokenID: string, name: string, value: State, variationID?: string, styleID?: string) {
        const props = this.getProps(variationID, styleID);
        const prop = props?.getProp(tokenID);

        prop?.setState(name, value);
        this.revision += 1;
    }

    public removeTokenState(tokenID: string, name: string, variationID?: string, styleID?: string) {
        const props = this.getProps(variationID, styleID);
        const prop = props?.getProp(tokenID);

        prop?.removeState(name);
        this.revision += 1;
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
        this.revision += 1;
    }

    public getMeta() {
        const newDefaultVariations = this.defaults.map((item) => ({
            variationID: item.getVariationID(),
            styleID: item.getStyleID(),
        }));

        const newInvariantProps = this.invariants.getList().map((item) => ({
            id: item.getID(),
            value: item.getValue(),
            alpha: item.getAlpha(),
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
                        alpha: prop.getAlpha(),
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
