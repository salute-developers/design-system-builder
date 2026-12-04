/** Сохраняет данные темы под именем `<имя>.json`; формат совпадает с `themeData` редактора. */
export const downloadThemeFile = (name: string, file: object) => {
    const url = URL.createObjectURL(new Blob([JSON.stringify(file, null, 2)], { type: 'application/json' }));
    const link = document.createElement('a');
    link.href = url;
    link.download = `${name}.json`;
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    URL.revokeObjectURL(url);
};
