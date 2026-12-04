import { test } from 'node:test';
import assert from 'node:assert/strict';
import { finishDiagnostics, within, redactJson } from './seed-browser-diagnostics.mjs';

test('a frozen renderer cannot prevent saving resources and closing the browser/server', async () => {
    const calls = [];
    await finishDiagnostics([
        ['renderer', () => new Promise(() => {})],
        ['resources', () => calls.push('resources')],
        ['browser-close', () => calls.push('browser')],
        ['server-close', () => calls.push('server')],
    ], { primaryError: new Error('render timeout'), timeoutMs: 5 });
    assert.deepEqual(calls, ['resources', 'browser', 'server']);
});

test('artifact write failure preserves the render error and still attempts both closes', async () => {
    const original = new Error('render timeout');
    const calls = [];
    await assert.rejects(async () => {
        let primaryError;
        try { throw original; } catch (error) { primaryError = error; throw error; } finally {
            await finishDiagnostics([
                ['write', () => { throw new Error('ENOSPC'); }],
                ['browser-close', () => { calls.push('browser'); throw new Error('browser disconnected'); }],
                ['server-close', () => calls.push('server')],
            ], { primaryError });
        }
    }, (error) => error === original);
    assert.deepEqual(calls, ['browser', 'server']);
});

test('diagnostic failure cannot silently turn a passing render into a successful job', async () => {
    let closed = false;
    await assert.rejects(() => finishDiagnostics([
        ['write', () => { throw new Error('EACCES'); }],
        ['close', () => { closed = true; }],
    ]), AggregateError);
    assert.equal(closed, true);
});

test('synchronous collection errors are handled by the same deadline wrapper', async () => {
    await assert.rejects(() => within(() => { throw new Error('renderer gone'); }), /renderer gone/);
});

test('reports redact initial secrets and newly refreshed JWTs', () => {
    const rotated = 'eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ1c2VyIn0.newSignature';
    const result = redactJson({ message: 'initial-secret ' + rotated }, ['initial-secret']);
    assert.equal(result.includes('initial-secret'), false);
    assert.equal(result.includes(rotated), false);
    assert.equal(result.includes('[redacted-jwt]'), true);
});
