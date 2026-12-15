#!/usr/bin/env node
// Запуск сравнения компонентов билдера и Storybook sdds-serv: параметры командной строки → переменные окружения.
import { spawn } from 'node:child_process';
import console from 'node:console';
import process from 'node:process';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.dirname(path.dirname(fileURLToPath(import.meta.url)));
const flags = {
    '--components': 'PARITY_COMPONENTS',
    '--themes': 'PARITY_THEMES',
    '--storybook': 'PARITY_STORYBOOK_URL',
    '--client': 'PARITY_CLIENT_URL',
    '--gateway': 'PARITY_GATEWAY_URL',
    '--design-system': 'PARITY_DESIGN_SYSTEM',
    '--project': 'PARITY_PROJECT_ID',
    '--plasma-dir': 'PARITY_PLASMA_DIR',
    '--threshold': 'PARITY_PIXEL_THRESHOLD',
    '--workers': 'PARITY_WORKERS',
    '--out': 'PARITY_OUT_DIR',
};
const usage = `npm run parity -- [параметры]
  --components=Button,TextField   компоненты (по умолчанию пилот: Button, TextField, Switch, Checkbox, Select)
  --themes=light,dark             темы (по умолчанию обе)
  --design-system=base            имя дизайн-системы в билдере
  --project=<id>                  проект, если имя дизайн-системы неоднозначно
  --plasma-dir=<путь>             исходники plasma: привязка переменных к свойствам и версия ядра Storybook
  --storybook=http://localhost:7012/   --client=http://localhost:3002/   --gateway=http://localhost:8080/
  --threshold=0.002               доля разных пикселей для расхождения
  --workers=3                     параллельных компонентов
  --full                          полный перебор всех вариаций и пропсов
  --out=<каталог>                 каталог отчёта (по умолчанию parity-report/<время>)`;

const env = { ...process.env };
for (const arg of process.argv.slice(2)) {
    if (arg === '--help' || arg === '-h') {
        console.log(usage);
        process.exit(0);
    }
    if (arg === '--full') {
        env.PARITY_FULL = 'true';
        continue;
    }
    const [flag, ...rest] = arg.split('=');
    const name = flags[flag];
    if (!name || !rest.length) {
        console.error(`Неизвестный параметр: ${arg}\n\n${usage}`);
        process.exit(2);
    }
    env[name] = rest.join('=');
}
const stamp = new Date().toISOString().replace(/[:.]/g, '-');
env.PARITY_OUT_DIR = path.resolve(root, env.PARITY_OUT_DIR ?? path.join('parity-report', stamp));
console.log(`Каталог отчёта: ${env.PARITY_OUT_DIR}`);

const child = spawn('npx', ['playwright', 'test', '--config', 'playwright.parity.config.ts'], { cwd: root, env, stdio: 'inherit' });
child.on('exit', (code) => process.exit(code ?? 1));
