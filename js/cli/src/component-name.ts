/** Имя компонента в написании пакета: `IconTabItem` → `icon-tab-item`, как у `fetch`. */
export const componentKebab = (name: string) =>
    name
        .replace(/([a-z0-9])([A-Z])/g, '$1-$2')
        .replace(/([A-Z])([A-Z][a-z])/g, '$1-$2')
        .toLowerCase();
