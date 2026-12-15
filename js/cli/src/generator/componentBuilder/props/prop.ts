import { applyTemplate, selectTemplate, STATE_PARAM_SUFFIX } from '../../../web-mapping/index.ts';
import type { PlatformTokens, PropConfig, PropType, State, WebToken, WebTokenValues } from '../type.ts';

export abstract class Prop {
    protected name = '';

    protected id = '';

    protected type?: PropType;

    protected value?: string | number;

    protected default?: string | number;

    protected states?: State[] | null;

    protected adjustment?: string | number;

    protected webTokens?: WebToken[] | null;

    /** Значения вариаций места вывода (стиль, пересечение; у инвариантов пусто): по ним выбирается шаблон. */
    private templateSelection: Readonly<Record<string, string>> = {};

    /** Конфигурация, конфиг темы которой выводится: по ней выбирается запись шаблонов web-параметра. */
    private templateConfiguration: string | undefined;

    constructor(name: string, data: PropConfig, platformTokens?: PlatformTokens) {
        const { value, id, adjustment, states } = data;

        this.name = name;
        this.id = id;
        this.value = value;
        this.default = value;
        this.adjustment = adjustment;
        this.states = states;

        this.webTokens = platformTokens?.web;
    }

    public getName() {
        return this.name;
    }

    public setName(value: string) {
        this.name = value;
    }

    public getID() {
        return this.id;
    }

    public getValue() {
        return this.value;
    }

    public setValue(value: string | number) {
        this.value = value;
    }

    public getDefault() {
        return this.default;
    }

    public getType() {
        return this.type;
    }

    public getStates() {
        return this.states;
    }

    public removeState(name: string) {
        if (!this.states) {
            return;
        }

        const newStates = this.states.filter((item) => item.state[0] !== name);

        if (!newStates.length) {
            this.states = null;
        }

        this.states = newStates;
    }

    public setState(name: string, value: State) {
        if (!this.states) {
            return;
        }

        // TODO: поддержать работу с несколькими стейтами
        const stateIndex = this.states.findIndex((item) => item.state[0] === name);

        if (stateIndex === -1) {
            return;
        }

        this.states[stateIndex] = value;
    }

    public addState(value: State) {
        this.states ??= [];

        this.states?.push(value);
    }

    public getAdjustment() {
        return this.adjustment;
    }

    public setAdjustment(value?: string | number) {
        this.adjustment = value;
    }

    public getWebTokens() {
        return this.webTokens;
    }

    protected getAdditionalTokens(token: string, getValue: (state: State) => string | number | undefined) {
        if (!this.states?.length) {
            return null;
        }

        return this.states.reduce<WebTokenValues>((acc, item) => {
            const state = item.state[0]; // TODO поддержать работу с несколькими стейтами

            const value = getValue(item);

            if (value === undefined) {
                return acc;
            }

            return {
                ...acc,
                [`${token}${STATE_PARAM_SUFFIX[state]}`]: value.toString(),
            };
        }, {});
    }

    /**
     * Задаёт значения вариаций и конфигурацию, по которым `createWebToken` выбирает шаблон; вывод конфига сбрасывает
     * их после себя.
     */
    public setTemplateSelection(selection: Readonly<Record<string, string>>, configuration?: string) {
        this.templateSelection = selection;
        this.templateConfiguration = configuration;
    }

    public createWebToken(value: string | number): WebTokenValues | null {
        if (!this.webTokens || !this.webTokens.length || !value) {
            return null;
        }

        return this.webTokens.reduce<WebTokenValues>((acc, token) => {
            const { name } = token;
            const own = this.templateConfiguration ? token.configurationAdjustments?.[this.templateConfiguration] : undefined;
            const { adjustment, variationAdjustments } = own ?? token;
            const template = selectTemplate(adjustment ?? undefined, variationAdjustments, this.templateSelection);
            const newValue = template ? applyTemplate(template, [value.toString()]) : value.toString();

            return {
                ...acc,
                [name]: newValue,
            };
        }, {});
    }
}
