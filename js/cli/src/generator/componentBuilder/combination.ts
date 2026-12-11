import { Props } from './props/index.ts';
import type { ComponentAPI, PropConfig } from './type.ts';

/** Член пересечения: вариация и её стиль по именам; у флаговой вариации значение — `true`. */
export interface CombinationMember {
    variation: string;
    style: string;
    flag: boolean;
}

/** Пересечение вариаций: значения свойств под сочетанием стилей нескольких вариаций. */
export class Combination {
    private members: CombinationMember[];

    private props: Props;

    constructor(members: CombinationMember[], props: PropConfig[], api: ComponentAPI[]) {
        this.members = members;
        this.props = new Props(props, api);
    }

    /** Члены в форме движка ядра и правил: вариация → имя стиля или `true`. */
    public getWhen(): Record<string, string | boolean> {
        return Object.fromEntries(this.members.map(({ variation, style, flag }) => [variation, flag ? true : style]));
    }

    public getProps() {
        return this.props;
    }
}
