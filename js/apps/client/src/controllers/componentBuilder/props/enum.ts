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

    /**
     * Запись хранит то, чего у литерала быть не может: поправку, прозрачность или состояния. Так бывает у значения,
     * сохранённого до смены типа свойства на `enum`.
     */
    public hasExtras() {
        return (
            (this.adjustment !== undefined && this.adjustment !== null && this.adjustment !== '') ||
            (this.alpha !== undefined && this.alpha !== null) ||
            Boolean(this.states?.length)
        );
    }

    /** Записывает чистый литерал: без поправки, прозрачности и состояний. */
    public setLiteral(value: string) {
        this.value = value;
        this.adjustment = undefined;
        this.alpha = undefined;
        this.states = null;
    }

    /**
     * Запись, которую сведение не учитывает: значение задано, но не входит в список, или запись хранит поправку,
     * прозрачность или состояния (`hasExtras`), в том числе без базового значения. Действует значение источника с
     * меньшим приоритетом.
     */
    public isInvalid() {
        const value = this.getValue();
        const set = value !== undefined && value !== null && value !== '';
        return this.hasExtras() || (set && !this.values.includes(String(value)));
    }
}
