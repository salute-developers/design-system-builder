import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { createInterface } from 'node:readline';
import test from 'node:test';
import { fileURLToPath } from 'node:url';

const server = fileURLToPath(new URL('./server.mjs', import.meta.url));
const fixture = `
  import { createInterface } from 'node:readline';
  for await (const line of createInterface({input:process.stdin})) {
    const {id, method, params} = JSON.parse(line);
    if (method === 'ping') console.log('broken child line');
    const text = params?.arguments?.name === 'invalid' ? 'success' : JSON.stringify({items:[]});
    const result = method === 'ping' ? {} : {content:[{type:'text', text}]};
    console.log(JSON.stringify({jsonrpc:'2.0', id, result}));
  }
`;

test('compatibility launcher survives invalid host and CLI frames, and replaces malformed tool results', async () => {
  const child = spawn(process.execPath, [server, process.execPath, '--input-type=module', '-e', fixture]);
  const closed = once(child, 'close');
  const lines = createInterface({input:child.stdout})[Symbol.asyncIterator]();
  async function next() {
    const line = await lines.next();
    assert.equal(line.done, false);
    return JSON.parse(line.value);
  }
  function send(id, method, params) {
    child.stdin.write(JSON.stringify({jsonrpc:'2.0', id, method, params}) + '\n');
  }
  try {
    child.stdin.write('[\n');
    assert.equal((await next()).error.code, -32700);
    send(1, 'ping');
    assert.equal((await next()).error.code, -32700);
    assert.deepEqual((await next()).result, {});
    send(2, 'tools/call', {name:'tokens_list', arguments:{name:'invalid'}});
    const invalid = (await next()).result;
    assert.equal(invalid.isError, true);
    assert.equal(JSON.parse(invalid.content[0].text).code, 'INVALID_BACKEND_RESPONSE');
    assert.equal(invalid.structuredContent, undefined);
    send(3, 'tools/call', {name:'tokens_list', arguments:{}});
    assert.deepEqual((await next()).result.structuredContent.payload.items, []);
  } finally {
    child.stdin.end();
    await closed;
  }
});
