/** Диагностика зависшего renderer не должна зависать вместе с ним. */
export const within = (operation, timeoutMs = 5_000) => {
    let timer;
    return Promise.race([
        Promise.resolve().then(operation),
        new Promise((_, reject) => {
            timer = setTimeout(() => reject(new Error(`Diagnostic deadline exceeded (${timeoutMs} ms)`)), timeoutMs);
        }),
    ]).finally(() => clearTimeout(timer));
};

/** Каждый шаг, включая cleanup, выполняется даже при отказе предыдущего. */
export async function finishDiagnostics(steps, { primaryError, timeoutMs = 5_000, onError = () => {} } = {}) {
    const failures = [];
    for (const [name, operation] of steps) {
        try {
            await within(operation, timeoutMs);
        } catch (error) {
            failures.push(error);
            try { onError(name, error); } catch { /* Сохраняем исходную ошибку. */ }
        }
    }
    if (!primaryError && failures.length) throw new AggregateError(failures, 'Browser diagnostics or cleanup failed');
}

/** Refresh выдаёт новые JWT, которых ещё нет в исходном окружении процесса. */
export const redactJson = (value, secrets = []) => secrets.filter(Boolean)
    .reduce((text, secret) => text.replaceAll(secret, '[redacted]'), JSON.stringify(value, null, 2))
    .replace(/\beyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\b/g, '[redacted-jwt]');
