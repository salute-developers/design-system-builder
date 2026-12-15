import { describe, expect, it } from 'vitest';
import { AxiosError, type AxiosResponse } from 'axios';

import {
    keepaliveRequest,
    httpFailure,
    parseMutationMetadata,
    readRequest,
    tokenValueKey,
    variationReadRequest,
} from './editorHttp';

const context = { projectId: 'project', designSystemId: 'ds', tenantId: 'theme' };

describe('параметры предметных запросов редактора', () => {
    it('передаёт историческую границу и тот же сигнал отмены', () => {
        const signal = new AbortController().signal;
        expect(readRequest({ ...context, versionId: 'published' }, signal)).toEqual({
            signal,
            params: { versionId: 'published' },
        });
        expect(readRequest(context, signal)).toEqual({ signal, params: undefined });
    });

    it('ограничивает чтение вариаций дизайн-системой контекста и сохраняет границу версии', () => {
        const signal = new AbortController().signal;
        expect(variationReadRequest({ ...context, versionId: 'published' }, signal)).toEqual({
            signal,
            params: { versionId: 'published' },
        });
        expect(variationReadRequest(context)).toEqual({ signal: undefined, params: undefined });
    });

    it('включает fetch keepalive только при явном запросе', () => {
        expect(keepaliveRequest(false)).toEqual({});
        expect(keepaliveRequest(true)).toEqual({ adapter: 'fetch', fetchOptions: { keepalive: true } });
    });

    it('различает редакции платформ и режимов, сохраняя ключ режима по умолчанию', () => {
        expect(tokenValueKey('token', 'web', 'light')).toBe('token:web:light');
        expect(tokenValueKey('token', 'ios', 'dark')).toBe('token:ios:dark');
        expect(tokenValueKey('token', null, null)).toBe('token::');
    });

    it('сохраняет метаданные ответа и допускает их отсутствие или повреждённый JSON', () => {
        const metadata = [{ entityType: 'token', entityId: 'id', revision: 9 }];
        expect(parseMutationMetadata(JSON.stringify(metadata))).toEqual(metadata);
        expect(parseMutationMetadata(undefined)).toEqual([]);
        expect(parseMutationMetadata('{')).toEqual([]);
    });
});

describe('разбор отказов HTTP редактора', () => {
    it.each([
        [400, 'invalid'],
        [403, 'forbidden'],
        [404, 'not-found'],
        [409, 'invalid'],
        [500, 'network'],
    ] as const)('сохраняет поля конверта и классифицирует статус %s', (status, kind) => {
        const error = new AxiosError('request failed', undefined, undefined, undefined, {
            status,
            data: {
                message: 'Неверное значение',
                code: 'INVALID_VALUE',
                error: 'LEGACY',
                details: { field: 'size', address: 'token:ios:light' },
                editRevision: 7,
            },
        } as AxiosResponse);
        expect(httpFailure(error)).toEqual({
            status,
            kind,
            message: 'Неверное значение',
            code: 'INVALID_VALUE',
            legacyCode: 'LEGACY',
            field: 'size',
            address: 'token:ios:light',
            editRevision: 7,
        });
    });
    it('различает сетевой отказ и постороннюю ошибку, не показывает объект вместо текста', () => {
        expect(httpFailure(new Error('local'))).toBeUndefined();
        expect(httpFailure(new AxiosError('offline'))).toMatchObject({ kind: 'network', status: undefined });
        const error = new AxiosError('bad', undefined, undefined, undefined, {
            status: 400,
            data: { error: { size: 'invalid' }, message: '' },
        } as AxiosResponse);
        expect(httpFailure(error)).toMatchObject({ message: 'Ошибка API (400)', code: null, legacyCode: null });
    });
});
