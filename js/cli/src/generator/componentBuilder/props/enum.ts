import type { PlatformTokens, PropConfig } from '../type.ts';
import { Prop } from './prop.ts';

/**
 * Рантайм-проп ядра (`labelPlacement`): литерал из списка API-меты, который передаётся в `_runtimeProps` компонента.
 * CSS-переменной у него нет, в конфиг он не пишется — его значения уходят в правила файла обёртки.
 */
export class EnumProp extends Prop {
    protected readonly type = 'enum';

    constructor(name: string, data: PropConfig, platformTokens?: PlatformTokens) {
        super(name, data, platformTokens);
    }

    /** В конфиг рантайм-проп не попадает. */
    public getWebTokenValue() {
        return undefined;
    }

    /** Значение по ключу `runtimeProps` ядра (`paramName` меты); без значения — `undefined`. */
    public getRuntimeValue(): Record<string, string> | undefined {
        if (this.value === undefined || this.value === null || this.value === '') {
            return;
        }

        return { [this.webTokens?.[0]?.name ?? this.name]: String(this.value) };
    }
}
