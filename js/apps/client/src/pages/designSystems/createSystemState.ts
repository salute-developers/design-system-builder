/** Доступные действия формы зависят от того, подтвердил ли сервер результат предыдущей команды. */
export type CreatePhase = 'editing' | 'creating' | 'checking' | 'choosing' | 'noChoice' | 'unconfirmed' | 'replaying';

interface FormControls {
    submitLabel: string;
    status: string;
    canEdit: boolean;
    canSubmit: boolean;
    canSearch: boolean;
}

export const formControls: Record<CreatePhase, FormControls> = {
    editing: {
        status: '',
        submitLabel: 'Создать',
        canEdit: true,
        canSubmit: true,
        canSearch: false,
    },
    creating: {
        status: 'Сервер импортирует стартовые стили и проверяет их на выбранном Core.',
        submitLabel: 'Создаём дизайн-систему…',
        canEdit: false,
        canSubmit: false,
        canSearch: false,
    },
    checking: {
        status: 'Проверяем стартовые стили на релизах канала. Проверка может занять несколько минут.',
        submitLabel: 'Проверяем совместимость стилей…',
        canEdit: false,
        canSubmit: false,
        canSearch: false,
    },
    choosing: {
        status: 'Выберите версию из списка и подтвердите создание. Можно продолжить поиск других совместимых версий.',
        submitLabel: 'Создать на выбранном Core',
        canEdit: true,
        canSubmit: true,
        canSearch: true,
    },
    noChoice: {
        status: '',
        submitLabel: 'Создать',
        canEdit: true,
        canSubmit: false,
        canSearch: true,
    },
    unconfirmed: {
        status: 'Проверьте результат исходной попытки. Перед новой попыткой проверьте список ДС проекта: система уже могла быть создана.',
        submitLabel: 'Проверить результат создания',
        canEdit: false,
        canSubmit: true,
        canSearch: false,
    },
    replaying: {
        status: 'Ожидаем подтверждения исходной попытки создания.',
        submitLabel: 'Проверяем результат создания…',
        canEdit: false,
        canSubmit: false,
        canSearch: false,
    },
};
