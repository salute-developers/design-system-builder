import { FormulaMode } from './formulas';

export const DEFAULT_WHITE_COLOR = '#FFFFFFFF';
export const DEFAULT_BLACK_COLOR = '#000000FF';

// TODO: Подумать как сделать этот список динамическим, либо добавить механизм к группе
// который будет указывать как применять формулы для генерации active и hover состояний
export const sectionToFormulaMap: Record<string, FormulaMode> = {
    text: 'text',
    outline: 'stroke',
    surface: 'fill',
    data: 'fill',
    // Подсветка кода: формула контура даёт `-hover`/`-active` темы sdds_serv.
    syntax: 'stroke',
};

export const grayTones = [
    { value: 'gray', label: 'Без примесей' },
    { value: 'warmGray', label: 'Тёплый' },
    { value: 'coolGray', label: 'Холодный' },
];
