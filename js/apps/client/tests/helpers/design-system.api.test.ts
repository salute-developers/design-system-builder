import assert from 'node:assert/strict';
import { test } from 'node:test';
import { designSystem } from './design-system.api.ts';

const system = { id: 'system', name: 'Test DS', projectId: 'project', tenantCount: 0 };

test('Design system DTO preserves visibility and supports legacy responses without it', () => {
    assert.equal(designSystem(system).visibility, 'private');
    for (const visibility of ['private', 'public']) {
        assert.equal(designSystem({ ...system, visibility }).visibility, visibility);
    }
});

test('Design system DTO rejects unsupported visibility', () => {
    assert.throws(() => designSystem({ ...system, visibility: 'shared' }));
});
