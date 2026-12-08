/** Доступные действия формы зависят от того, подтвердил ли сервер результат предыдущей команды. */
export type CreatePhase = 'editing' | 'creating' | 'unconfirmed' | 'replaying';

interface FormControls {
    submitLabel: string;
    status: string;
    canEdit: boolean;
    canSubmit: boolean;
}

export const formControls: Record<CreatePhase, FormControls> = {
    editing: {
        status: '',
        submitLabel: 'Создать',
        canEdit: true,
        canSubmit: true,
    },
    creating: {
        status: 'Подготавливаем дизайн-систему…',
        submitLabel: 'Создаём дизайн-систему…',
        canEdit: false,
        canSubmit: false,
    },
    unconfirmed: {
        status: 'Проверьте результат исходной попытки. Перед новой попыткой проверьте список ДС проекта: система уже могла быть создана.',
        submitLabel: 'Проверить результат создания',
        canEdit: false,
        canSubmit: true,
    },
    replaying: {
        status: 'Ожидаем подтверждения исходной попытки создания.',
        submitLabel: 'Проверяем результат создания…',
        canEdit: false,
        canSubmit: false,
    },
};
