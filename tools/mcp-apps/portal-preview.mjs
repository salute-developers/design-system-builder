// Run from any directory after building the portal with a relative API URL.
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import { resolve } from 'node:path';

const root = fileURLToPath(new URL('../../js/apps/client/', import.meta.url));
const require = createRequire(resolve(root, 'package.json'));
const { preview } = require('vite');
const target = process.env.DSBUILDER_API_URL || 'https://gateway-dev.design-system-builder.ru';
const port = 7850;
const origin = 'http://127.0.0.1:' + port;
const server = await preview({
    root, configFile: false,
    plugins: [{
        name: 'loopback-only',
        configurePreviewServer(server) {
            server.middlewares.use((request, response, next) => {
                if (request.headers.host !== new URL(origin).host ||
                    (request.headers.origin && request.headers.origin !== origin)) {
                    response.writeHead(403).end();
                    return;
                }
                next();
            });
        },
    }],
    preview: {
        host: '127.0.0.1', port, strictPort: true, cors: false,
        proxy: { '/api/': { target, changeOrigin: true }, '/auth/': { target, changeOrigin: true } },
    },
});
server.printUrls();
