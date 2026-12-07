import type { KeyboardEvent } from 'react';
import { TyGlyph } from '../TyGlyph';
import type { TokenPlatform } from './TokenPlatformMenu';

const tabs: ReadonlyArray<{ id: TokenPlatform; label: string; glyph: 'layers' | 'web' | 'ios' | 'android' }> = [
    { id: 'all', label: 'Все платформы', glyph: 'layers' },
    { id: 'web', label: 'Web', glyph: 'web' },
    { id: 'ios', label: 'iOS', glyph: 'ios' },
    { id: 'android', label: 'Android', glyph: 'android' },
];

/** Атрибуты панели, связанной с иконочными вкладками платформы. */
export const platformPanelAttributes = (id: string, platform: TokenPlatform, interactive: boolean) => ({
    id,
    ...(interactive ? { role: 'tabpanel', 'aria-labelledby': `${id}-${platform}` } : {}),
});

/** Иконочные вкладки области редактирования; предпросмотр при выборе вкладки не меняется. */
export const TokenPlatformTabs = ({
    platform,
    onSelect,
    panelId,
}: {
    platform: TokenPlatform;
    onSelect: (platform: TokenPlatform) => void;
    panelId: string;
}) => {
    const move = (event: KeyboardEvent<HTMLButtonElement>, index: number) => {
        const next =
            event.key === 'ArrowRight'
                ? (index + 1) % tabs.length
                : event.key === 'ArrowLeft'
                  ? (index + tabs.length - 1) % tabs.length
                  : event.key === 'Home'
                    ? 0
                    : event.key === 'End'
                      ? tabs.length - 1
                      : undefined;
        if (next === undefined) return;
        event.preventDefault();
        onSelect(tabs[next].id);
        event.currentTarget.parentElement?.querySelectorAll<HTMLButtonElement>('[role="tab"]')[next]?.focus();
    };
    return (
        <div className="tw-platform-tabs" role="tablist" aria-label="Платформа редактирования">
            {tabs.map((tab, index) => (
                <button
                    key={tab.id}
                    type="button"
                    role="tab"
                    id={`${panelId}-${tab.id}`}
                    aria-controls={panelId}
                    aria-selected={platform === tab.id}
                    aria-label={tab.label}
                    title={tab.label}
                    tabIndex={platform === tab.id ? 0 : -1}
                    onClick={() => onSelect(tab.id)}
                    onKeyDown={(event) => move(event, index)}
                >
                    <TyGlyph name={tab.glyph} />
                </button>
            ))}
        </div>
    );
};
