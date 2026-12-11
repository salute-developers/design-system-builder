/** Markdown URLs must also resolve as literal archive paths in the documentation service. */
export const bundlePath = (path: string): string =>
    path
        .split('/')
        .map((segment) =>
            encodeURIComponent(segment).replace(/[!'()*]/g, (char) => '%' + char.charCodeAt(0).toString(16)),
        )
        .join('/');
