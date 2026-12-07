import type { DesignSystemCreationErrorCode } from '../../modules/designSystems/domain/designSystem';
import { ApiError } from '../../shared/data/apiRequest';

type Recovery = 'choose' | 'edit' | 'replay';
type Operation = 'create' | 'search';

interface Feedback {
    nextCursor?: string;
    text: string;
    recovery: Recovery;
}

interface DomainProblem {
    reason: string;
    create: string;
    search: string;
    recovery: Recovery;
}

// Объяснение сервера может содержать конкретный стиль или канал.
// Действие зависит от того, отправляла ли форма команду создания или читала каталог.
const knownCodes = new Map<string, DomainProblem>(
    Object.entries({
        COMPOSE_SEED_CORE_INCOMPATIBLE: {
            reason: 'Стартовые стили несовместимы с релизом Compose Core.',
            create: 'Проверьте доступные версии и подтвердите подходящий Core.',
            search: 'Обновите список совместимых версий.',
            recovery: 'choose',
        },
        COMPOSE_SEED_RELEASE_UNAVAILABLE: {
            reason: 'Релиз отсутствует в текущем канале.',
            create: 'Обновите список и подтвердите доступный Core.',
            search: 'Каталог изменился во время проверки. Начните поиск версий заново.',
            recovery: 'choose',
        },
        COMPOSE_SEED_PROBE_BUSY: {
            reason: 'Сервер уже проверяет стартовые стили.',
            create: 'Повторите попытку позже.',
            search: 'Повторите проверку этой страницы через несколько секунд.',
            recovery: 'replay',
        },
        COMPOSE_SEED_INVALID: {
            reason: 'В стартовом наборе sdds_serv обнаружена ошибка.',
            create: 'После исправления пакета администратором повторите создание.',
            search: 'После исправления пакета администратором повторите проверку версий.',
            recovery: 'edit',
        },
        COMPOSE_SEED_CORE_UNAVAILABLE: {
            reason: 'В канале проекта отсутствует UIKit Compose.',
            create: 'Повторите создание после регистрации релиза в этом канале.',
            search: 'После регистрации релиза обновите список версий.',
            recovery: 'edit',
        },
        INVALID_COMPOSE_RELEASE: {
            reason: 'Идентификатор выбранного релиза Compose Core некорректен.',
            create: 'Выберите версию из обновлённого списка.',
            search: 'Запросите актуальные идентификаторы релизов.',
            recovery: 'choose',
        },
        INVALID_CORE_CURSOR: {
            reason: 'Позиция в каталоге релизов недействительна.',
            create: 'Запросите список версий заново перед созданием.',
            search: 'Начните проверку с первой страницы каталога.',
            recovery: 'choose',
        },
        constraint_conflict: {
            reason: 'Это название дизайн-системы уже занято.',
            create: 'Введите другое название.',
            search: 'Обновите данные проекта и повторите проверку.',
            recovery: 'edit',
        },
        IDEMPOTENCY_KEY_REUSED: {
            reason: 'Ключ попытки уже использован для другого запроса.',
            create: 'Проверьте список дизайн-систем проекта. Если нужной системы нет, нажмите «Создать» для новой попытки.',
            search: 'Вернитесь в проект и проверьте состояние исходной попытки.',
            recovery: 'edit',
        },
    } satisfies Record<DesignSystemCreationErrorCode, DomainProblem>),
);

interface HttpProblem {
    create: string;
    search: string;
    recovery: Record<Operation, Recovery>;
}

const editRequest = { create: 'edit', search: 'edit' } as const;
const retryRequest = { create: 'replay', search: 'replay' } as const;
const restoreAccess = { create: 'replay', search: 'edit' } as const;

const requestErrors: Record<number, HttpProblem> = {
    400: {
        create: 'Сервер отклонил параметры создания. Проверьте название и выбранную версию Core.',
        search: 'Сервер отклонил запрос списка версий. Обновите список и начните проверку заново.',
        recovery: editRequest,
    },
    401: {
        create: 'Сессия истекла. Войдите снова под тем же аккаунтом, чтобы восстановить попытку создания.',
        search: 'Для проверки совместимости требуется действующая сессия. Войдите снова и вернитесь к форме.',
        recovery: restoreAccess,
    },
    403: {
        create: 'Недостаточно прав для создания дизайн-системы. Обратитесь к владельцу проекта.',
        search: 'Для просмотра совместимых версий нужно право создания дизайн-систем. Запросите его у владельца проекта.',
        recovery: restoreAccess,
    },
    404: {
        create: 'Проект недоступен. Вернитесь в список проектов и проверьте доступ.',
        search: 'Не удалось открыть каталог совместимых релизов этого проекта. Проверьте доступ к проекту.',
        recovery: restoreAccess,
    },
    409: {
        create: 'Состояние проекта изменилось. Обновите страницу проекта и проверьте список дизайн-систем.',
        search: 'Состав каталога изменился во время проверки. Начните поиск версий заново.',
        recovery: editRequest,
    },
    408: {
        create: 'Сервер прервал запрос по тайм-ауту. Проверьте результат кнопкой «Проверить результат создания».',
        search: 'Время запроса списка версий истекло. Повторите проверку, когда соединение восстановится.',
        recovery: retryRequest,
    },
    422: {
        create: 'Сервер не смог применить параметры создания. Проверьте название и параметры проекта.',
        search: 'Сервер не смог проверить стартовый набор. Передайте сообщение администратору проекта.',
        recovery: editRequest,
    },
    429: {
        create: 'Сервер ограничил число запросов. Подождите и повторите исходную попытку создания.',
        search: 'Слишком много запросов к каталогу. Подождите и повторите проверку версий.',
        recovery: retryRequest,
    },
    500: {
        create: 'Сервер сообщил о внутренней ошибке. Проверьте результат создания повтором исходного запроса.',
        search: 'Сервер не смог завершить проверку стартовых стилей. Повторите проверку. Если ошибка сохранится, обратитесь к администратору.',
        recovery: retryRequest,
    },
    502: {
        create: 'Шлюз не получил ответ от сервиса дизайн-систем. Проверьте результат исходной попытки.',
        search: 'Шлюз не получил результат проверки релиза. Повторите проверку этой страницы каталога.',
        recovery: retryRequest,
    },
    503: {
        create: 'Сервис временно недоступен. Когда соединение восстановится, повторите исходную попытку с тем же названием.',
        search: 'Сервис проверки совместимости временно недоступен. Повторите проверку позже.',
        recovery: retryRequest,
    },
    504: {
        create: 'Истекло время ожидания ответа. Дизайн-система уже могла быть создана. Проверьте результат исходного запроса.',
        search: 'Проверка релиза не завершилась за время ожидания. Повторите проверку этой страницы каталога.',
        recovery: retryRequest,
    },
};

const operationErrors: Record<Operation, Feedback> = {
    create: {
        text: 'Не удалось подтвердить результат создания. Повторите исходный запрос кнопкой «Проверить результат создания».',
        recovery: 'replay',
    },
    search: {
        text: 'Не удалось проверить версии Compose Core. Повторите проверку.',
        recovery: 'replay',
    },
};

function unexpectedStatus(status: number): HttpProblem {
    return {
        create: `Сервис создания дизайн-систем вернул HTTP ${status}. Проверьте результат исходной попытки перед новым созданием.`,
        search: `Каталог версий вернул HTTP ${status}. Повторите проверку, а если ошибка сохранится, передайте код администратору проекта.`,
        recovery: retryRequest,
    };
}

export function creationFeedback(failure: unknown, operation: Operation): Feedback {
    if (!(failure instanceof ApiError) || failure.status === null) return operationErrors[operation];
    const { status, code, publicMessage, correlationId } = failure;
    const known = knownCodes.get(String(code));
    if (known) {
        const reason = publicMessage ?? known.reason;
        return { recovery: known.recovery, text: [reason, known[operation]].join(' '), nextCursor: failure.nextCursor };
    }
    const http = requestErrors[status] ?? unexpectedStatus(status);
    const reference = correlationId && `Номер запроса для поддержки: ${correlationId}.`;
    return {
        recovery: http.recovery[operation],
        text: [http[operation], reference].filter(Boolean).join(' '),
    };
}
