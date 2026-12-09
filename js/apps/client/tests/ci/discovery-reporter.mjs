import { writeFileSync } from 'node:fs';
export default class DiscoveryReporter {
    onBegin(_config, suite) {
        if (!process.env.E2E_DISCOVERY_FILE) throw new Error('Не задан E2E_DISCOVERY_FILE');
        writeFileSync(process.env.E2E_DISCOVERY_FILE, JSON.stringify(suite.allTests().map((test) => test.id)));
    }
}
