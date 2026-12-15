import { afterEach, expect, it, vi } from 'vitest';

const sdds = 'https://sdds.sberdevices.ru';
const prodBase = '/design-system-builder/';
const devBase = '/dev/design-system-builder/client/';

async function loadClient(base: string, origin = sdds) {
    vi.resetModules();
    vi.stubEnv('BASE_URL', base);
    vi.stubGlobal('location', new URL(base, origin));
    const { tokenStore } = await import('./tokenStore');
    const { listenAuthChanges } = await import('./syncTabs');
    const { ACCESS_KEY, REFRESH_KEY, EXPIRES_AT_KEY } = await import('./constants');
    return { tokenStore, listenAuthChanges, keys: [ACCESS_KEY, REFRESH_KEY, EXPIRES_AT_KEY] };
}

const tokens = (name: string) => ({ access_token: name, refresh_token: name + '-refresh', expires_in: 60 });

afterEach(() => {
    localStorage.clear();
    vi.unstubAllEnvs();
    vi.unstubAllGlobals();
    vi.resetModules();
});

it('keeps existing keys on Plasma, on dev and in local builds', async () => {
    const original = ['auth.access_token', 'auth.refresh_token', 'auth.expires_at'];
    expect((await loadClient(prodBase, 'https://plasma.sberdevices.ru')).keys).toEqual(original);
    expect((await loadClient(devBase)).keys).toEqual(original);
    expect((await loadClient('/', 'http://localhost:5173')).keys).toEqual(original);
});

it.each([
    [sdds, prodBase, 'auth.dsb.prod.'],
    [sdds, devBase, 'auth.'],
    [sdds, '/design-system-builder-preview/', 'auth.'],
    ['https://plasma.sberdevices.ru', prodBase, 'auth.'],
    ['http://localhost:5173', prodBase, 'auth.'],
])('uses the same keys for the client and test helpers at %s%s', async (origin, base, prefix) => {
    const { keys } = await loadClient(base, origin);
    const { getAuthStorageKeys } = await import('./authStorageKeys');
    const page = new URL(base + 'projects/example?tab=overview', origin);
    const { accessToken, refreshToken, expiresAt } = getAuthStorageKeys(page);
    expect([accessToken, refreshToken, expiresAt]).toEqual(keys);
    expect(keys).toEqual(['access_token', 'refresh_token', 'expires_at'].map((name) => prefix + name));
});

it('does not import a dev session into production or clear the other session on logout', async () => {
    const dev = (await loadClient(devBase)).tokenStore;
    dev.save(tokens('dev'));
    const prod = (await loadClient(prodBase)).tokenStore;
    expect([prod.access, prod.refresh, prod.expiresAt]).toEqual([null, null, null]);
    prod.save(tokens('prod'));
    expect([dev.access, dev.refresh]).toEqual(['dev', 'dev-refresh']);
    dev.clear();
    const reloaded = (await loadClient(prodBase)).tokenStore;
    expect([reloaded.access, reloaded.refresh, reloaded.isExpired()]).toEqual(['prod', 'prod-refresh', false]);
    dev.save(tokens('dev2'));
    prod.clear();
    expect([dev.access, dev.refresh, dev.isExpired()]).toEqual(['dev2', 'dev2-refresh', false]);
});

it('syncs only the current build’s session across tabs', async () => {
    const dev = await loadClient(devBase);
    const prod = await loadClient(prodBase);
    const changed = vi.fn();
    const stop = prod.listenAuthChanges(changed);
    try {
        dev.keys.forEach((key) => window.dispatchEvent(new StorageEvent('storage', { key })));
        expect(changed).not.toHaveBeenCalled();
        prod.keys.forEach((key) => window.dispatchEvent(new StorageEvent('storage', { key })));
        expect(changed).toHaveBeenCalledTimes(3);
        window.dispatchEvent(new StorageEvent('storage', { key: null }));
        expect(changed).toHaveBeenCalledTimes(4);
    } finally {
        stop();
    }
});
