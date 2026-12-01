import type { ComponentAPI, PlatformTokens, PropConfig } from '../type';
import { Prop } from './prop';

/**
 * Рантайм-проп ядра (`labelPlacement`): строка из закрытого списка `values`, который объявляет ядро. Значение
 * передаётся в компонент пропом, а не CSS-переменной; у него нет токена, прозрачности, поправки и состояний.
 */
export class EnumProp extends Prop {
    protected readonly type = 'enum';

    private readonly values: string[];

    private readonly defaultValue?: string;

    constructor(name: string, data: PropConfig, platformTokens?: PlatformTokens, api?: ComponentAPI) {
        super(name, data, platformTokens);
        this.values = api?.values ?? [];
        this.defaultValue = api?.defaultValue;
    }

    /** Допустимые значения в порядке ядра. */
    public getValues(): readonly string[] {
        return this.values;
    }

    /** Значение по умолчанию из API-меты. */
    public getDefaultValue() {
        return this.defaultValue;
    }

    /** Значение задано, но не входит в список: при сведении оно не учитывается. */
    public isInvalid() {
        const value = this.getValue();
        return value !== undefined && value !== null && value !== '' && !this.values.includes(String(value));
    }
}
