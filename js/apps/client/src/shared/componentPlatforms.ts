export const COMPONENT_PLATFORM_LABELS = {
    web: 'Web',
    compose: 'Compose',
    xml: 'Android View',
    ios: 'iOS',
} as const;

export type ComponentPlatform = keyof typeof COMPONENT_PLATFORM_LABELS;
