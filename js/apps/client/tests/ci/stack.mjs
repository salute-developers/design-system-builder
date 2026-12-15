import assert from 'node:assert/strict';
import { createServer } from 'node:net';
import { resolve } from 'node:path';
import { pathToFileURL } from 'node:url';
import { readJSON } from './results.mjs';

export function localURL(value) {
    const url = new URL(value);
    assert(
        url.protocol === 'http:' && ['localhost', '127.0.0.1'].includes(url.hostname),
        'Разрешён только локальный HTTP',
    );
    assert(!url.username && !url.password && !url.search && !url.hash, 'Недопустимый локальный URL');
    return url;
}
export function validateCompose(config, project) {
    assert(/^dsb-e2e-[1-9]\d*-[1-9]\d*$/u.test(project) && config.name === project, 'Некорректный Compose project');
    const backend = config.services?.backend;
    assert(backend?.image === `${project}:test`, 'Backend image не принадлежит запуску');
    const environment = backend.environment;
    const expected = {
        DS_DATABASE_URL: 'jdbc:postgresql://ds-db:5432/ds_registry',
        PROJECTS_DATABASE_URL: 'jdbc:postgresql://projects-db:5432/projects_service',
        DOCUMENTATION_DATABASE_URL: 'jdbc:postgresql://documentation-db:5432/documentation_service',
        KEYCLOAK_JWKS_URL: 'http://keycloak:8080/realms/dsbuilder/protocol/openid-connect/certs',
        PROJECTS_IDENTITY_KEYCLOAK_BASE_URL: 'http://keycloak:8080',
        DS_PLUGIN_S3_ENDPOINT: 'http://minio:9000',
        DOCUMENTATION_S3_ENDPOINT: 'http://minio:9000',
        KEYCLOAK_ISSUER: 'http://localhost:8080/realms/dsbuilder',
        BACKEND_PUBLIC_URL: 'http://localhost:8080',
        DS_PLUGIN_PUBLIC_BASE_URL: 'http://localhost:9000/compose-preview',
        DS_WEB_PLUGIN_PUBLIC_BASE_URL: 'http://localhost:9000/web-preview',
        AI_ENABLED: 'false',
    };
    for (const [key, value] of Object.entries(expected))
        assert(String(environment[key]) === value, `Недопустимый ${key}`);
    assert(
        Object.keys(config.services).sort().join(',') ===
            'backend,documentation-db,ds-db,keycloak,minio,minio-init,projects-db',
        'Неожиданный состав стека',
    );
    for (const [name, volume] of Object.entries(config.volumes ?? {})) {
        assert(!volume.external && volume.name === `${project}_${name}`, 'Чужой volume');
    }
    for (const network of Object.values(config.networks ?? {}))
        assert(!network.external && network.name.startsWith(`${project}_`), 'Чужая сеть');
    for (const service of Object.values(config.services))
        assert(!service.container_name, 'Фиксированное имя контейнера');
}
async function request(path, token, body) {
    const url = path.startsWith('http:') ? localURL(path) : new URL(path, 'http://localhost:8080');
    localURL(url.href);
    const response = await fetch(url, {
        method: body ? 'POST' : 'GET',
        redirect: 'error',
        signal: AbortSignal.timeout(10_000),
        headers: token ? { Authorization: `Bearer ${token}` } : undefined,
        body: body ? new URLSearchParams(body) : undefined,
    });
    assert(response.ok, `${url.pathname}: HTTP ${response.status}`);
    const text = await response.text();
    return text && response.headers.get('content-type')?.includes('json') ? JSON.parse(text) : text;
}
async function login(username) {
    const session = await request('/auth/token', null, {
        client_id: 'dsbuilder-api',
        grant_type: 'password',
        username,
        password: 'password',
        scope: 'openid',
    });
    assert(session?.access_token && session.refresh_token, 'Нет локальной сессии');
    return session;
}
async function logout(session) {
    if (!session) return;
    await request('/auth/logout', null, { client_id: 'dsbuilder-api', refresh_token: session.refresh_token });
}
export async function ready() {
    await request('/ready');
    let owner, member, admin, failure;
    try {
        owner = await login('user@example.com');
        member = await login('user2@example.com');
        const claims = (s) => JSON.parse(Buffer.from(s.access_token.split('.')[1], 'base64url'));
        assert(claims(owner).sub !== claims(member).sub, 'Ожидались две разные учётки');
        for (const session of [owner, member]) {
            const claim = claims(session);
            const roles = [claim.realm_access, ...Object.values(claim.resource_access ?? {})].flatMap(
                (a) => a?.roles ?? [],
            );
            assert(!roles.includes('system_admin'), 'Тестовая учётка имеет system_admin');
            assert(Array.isArray(await request('/api/projects', session.access_token)), 'Недоступны проекты');
        }
        admin = await login('admin@example.com');
        const projects = await request('/api/projects', admin.access_token);
        const project = projects.find((p) => p.ownerUserId === claims(admin).sub && p.status === 'active');
        assert(project, 'Нет bootstrap-проекта');
        const prefix = `/api/projects/${encodeURIComponent(project.id)}/design-systems/catalog/`;
        for (const platform of ['compose', 'web']) {
            const plugin = await request(prefix + platform + '-preview/plugin', admin.access_token);
            const pluginUrl = localURL(plugin.pluginUrl);
            assert(pluginUrl.port === '9000', 'Плагин не из локального MinIO');
            const manifestUrl = new URL(
                'preview-plugin.json',
                pluginUrl.href.endsWith('/') ? pluginUrl : pluginUrl.href + '/',
            );
            const manifest = await request(manifestUrl.href);
            assert(manifest.coreRelease, 'В плагине нет привязки Core');
            console.log(`${platform}: plugin и Core доступны`);
        }
        const icons = await request(prefix + 'icons', admin.access_token);
        assert(icons.icons?.length > 0 && icons.source, 'Пустой каталог иконок');
        localURL(icons.assetsBaseUrl);
        console.log('Сервисы, учётки и каталоги готовы');
    } catch (error) {
        failure = error;
        throw error;
    } finally {
        // Закрываются все созданные проверкой сессии, даже если одна из них дала ошибку.
        const results = await Promise.allSettled([owner, member, admin].map(logout));
        if (results.some((r) => r.status === 'rejected')) {
            if (failure) console.error('Дополнительно: не удалось закрыть проверочные сессии');
            else throw new Error('Не удалось закрыть проверочные сессии');
        }
    }
}
async function main([command, file, project]) {
    if (command === 'config') validateCompose(await readJSON(file), project);
    else if (command === 'ready') await ready();
    else if (command === 'ports') {
        for (const port of [8080, 8090, 5433, 5434, 9000, 9001, 4173]) {
            await new Promise((accept, reject) => {
                const server = createServer();
                server.once('error', () => reject(new Error(`Порт ${port} занят; нужен чистый runner`)));
                server.listen(port, '0.0.0.0', () => server.close(accept));
            });
        }
    } else throw new Error('Неизвестная проверка стека');
}
if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
    main(process.argv.slice(2)).catch((error) => {
        console.error(error.message);
        process.exitCode = 1;
    });
}
