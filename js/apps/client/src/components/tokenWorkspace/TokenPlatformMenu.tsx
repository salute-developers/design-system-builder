import { useEffect, useState } from 'react';

import { TyGlyph } from '../TyGlyph';
import { WorkbenchMenu } from '../../pages/components/ui/WorkbenchMenu';

export type TokenPlatform = 'all' | 'web' | 'ios' | 'android';
export type TokenPreviewPlatform = Exclude<TokenPlatform, 'all'>;
export const MIXED_PLATFORM_VALUE = 'Переопределено в платформе';

/** Одинаковая подсказка редактируемого смешанного значения во всех инспекторах. */
export const mixedValueHint = (mixed: boolean, placeholder = MIXED_PLATFORM_VALUE) =>
    mixed ? { placeholder, title: MIXED_PLATFORM_VALUE } : {};

const PLATFORMS: ReadonlyArray<{ id: TokenPlatform; label: string; glyph: 'layers' | 'web' | 'ios' | 'android' }> = [
    { id: 'all', label: 'Все платформы', glyph: 'layers' },
    { id: 'web', label: 'Web', glyph: 'web' },
    { id: 'ios', label: 'iOS', glyph: 'ios' },
    { id: 'android', label: 'Android', glyph: 'android' },
];

const STORAGE_KEY = 'dsb.tokens.platform';
const EDIT_STORAGE_KEY = 'dsb.tokens.edit-platform';

const readPlatform = (key: string, fallback: TokenPlatform): TokenPlatform => {
    try {
        const stored = localStorage.getItem(key);
        return PLATFORMS.some(({ id }) => id === stored) ? (stored as TokenPlatform) : fallback;
    } catch {
        return fallback;
    }
};

/** Просмотр и область записи независимы; явный выбор платформы обзора также выбирает её в инспекторе. */
export const useTokenPlatforms = () => {
    const [previewPlatform, setPreview] = useState<TokenPreviewPlatform>(() => {
        const stored = readPlatform(STORAGE_KEY, 'web');
        return stored === 'all' ? 'web' : stored;
    });
    const [editPlatform, setEditPlatform] = useState<TokenPlatform>(() =>
        readPlatform(EDIT_STORAGE_KEY, previewPlatform),
    );
    useEffect(() => {
        try {
            localStorage.setItem(STORAGE_KEY, previewPlatform);
            localStorage.setItem(EDIT_STORAGE_KEY, editPlatform);
        } catch {
            /* Выбор платформ не требует доступного хранилища. */
        }
    }, [previewPlatform, editPlatform]);
    const setPreviewPlatform = (next: TokenPreviewPlatform) => {
        setPreview(next);
        setEditPlatform(next);
    };
    return { previewPlatform, editPlatform, setPreviewPlatform, setEditPlatform };
};

export const tokenPlatformLabel = (platform: TokenPlatform) =>
    PLATFORMS.find(({ id }) => id === platform)?.label ?? platform;

/** Переключатель платформы в шапке панели «Предпросмотр», как меню платформы редактора компонентов. */
export const TokenPlatformMenu = ({
    platform,
    onSelect,
}: {
    platform: TokenPreviewPlatform;
    onSelect: (platform: TokenPreviewPlatform) => void;
}) => {
    const previewPlatforms = PLATFORMS.filter(
        (item): item is typeof item & { id: TokenPreviewPlatform } => item.id !== 'all',
    );
    const current = previewPlatforms.find(({ id }) => id === platform) ?? previewPlatforms[0];
    return (
        <WorkbenchMenu
            className="token-platform-menu"
            label={`Платформа: ${current.label}`}
            title="Платформа"
            trigger={<TyGlyph name={current.glyph} />}
            items={previewPlatforms.map((item) => ({
                key: item.id,
                label: item.label,
                icon: <TyGlyph name={item.glyph} />,
                checked: item.id === platform,
                onSelect: () => onSelect(item.id),
            }))}
        />
    );
};
