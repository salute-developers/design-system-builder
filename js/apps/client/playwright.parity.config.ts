import { defineConfig } from '@playwright/test';

/** Сравнение компонентов билдера и Storybook sdds-serv; запускается только через `npm run parity`. */
export default defineConfig({
    testDir: './tests/parity',
    testMatch: 'parity.spec.ts',
    globalSetup: './tests/parity/global-setup.ts',
    globalTeardown: './tests/parity/global-teardown.ts',
    timeout: 0,
    fullyParallel: true,
    workers: Number(process.env.PARITY_WORKERS ?? 3),
    retries: 0,
    forbidOnly: true,
    outputDir: 'test-results/parity',
    reporter: [['line']],
    use: {
        browserName: 'chromium',
        channel: 'chrome',
        actionTimeout: 15_000,
        navigationTimeout: 60_000,
        serviceWorkers: 'block',
    },
});
