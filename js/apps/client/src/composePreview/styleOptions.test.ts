import { act, cleanup, renderHook } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { parseComposeStyleOptions, useComposeStyleApi } from './styleOptions';
import { buttonMeta } from './nestedStyleFixture';

vi.mock('./ComposePreviewHost', () => ({
    useComposePreviewHost: () => ({ pluginUrl: '/preview' }),
}));

afterEach(() => {
    cleanup();
    vi.unstubAllGlobals();
});

describe('Compose API style options', () => {
    it('uses configured enum names and merges overloads without inventing options for free values', () => {
        expect(
            parseComposeStyleOptions([
                {
                    componentName: 'Slider',
                    params: [
                        {
                            id: 'orientation',
                            type: 'value',
                            values: [{ name: 'Horizontal' }, { name: 'Vertical', configName: 'vertical' }],
                        },
                        { id: 'orientation', type: 'value', values: [{ name: 'Horizontal' }] },
                        { id: 'label', type: 'value' },
                        { id: 'size', type: 'dimension' },
                    ],
                },
            ]),
        ).toEqual({ Slider: { orientation: ['Horizontal', 'vertical'] } });
    });
});

it('keeps the text-input fallback when the plugin URL throws before fetch', async () => {
    const fetch = vi.fn();
    vi.stubGlobal('fetch', fetch);
    const api = buttonMeta().sources.api;
    const { result } = renderHook(() => useComposeStyleApi(api, 'BasicButton', true));
    await act(async () => {
        await Promise.resolve();
    });
    expect(fetch).not.toHaveBeenCalled();
    expect(result.current[0].valueOptions).toBeUndefined();
    expect(result.current[0].name).toBe(api[0].name);
});
