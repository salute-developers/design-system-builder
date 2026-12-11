// Проверяет протокол через установленный CLI. С аргументом --live также читает данные выбранной ДС.
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { createInterface } from 'node:readline';
import { fileURLToPath } from 'node:url';

const live = process.argv.includes('--live');
const executable = process.env.DSBUILDER_CLI || 'dsbuilder';
const native = process.argv.includes('--native');
const args = native ? ['mcp', 'serve', '--read-only-apps'] :
  [fileURLToPath(new URL('./server.mjs', import.meta.url)), executable, 'mcp', 'serve'];
if (process.env.DSBUILDER_WORKSPACE) args.push('--workspace', process.env.DSBUILDER_WORKSPACE);
const child = spawn(native ? executable : process.execPath, args, { stdio: ['pipe', 'pipe', 'inherit'] });
const lines = createInterface({ input: child.stdout })[Symbol.asyncIterator]();
let sequence = 0;
const timer = setTimeout(() => child.kill(), 30000);
function send(message) {
  child.stdin.write(JSON.stringify({jsonrpc:'2.0', ...message}) + '\n');
}
async function request(method, params = {}) {
  const id = ++sequence;
  send({id, method, params});
  for (;;) {
    const line = await lines.next();
    assert(!line.done, 'MCP connection closed before ' + method);
    const message = JSON.parse(line.value);
    if (message.id === id) return message;
  }
}
try {
  const init = await request('initialize', {protocolVersion:'2025-03-26',capabilities:{},clientInfo:{name:'dev-smoke',version:'1'}});
  assert(init.result?.capabilities.resources);
  send({method:'notifications/initialized'});
  const {result:{resources}} = await request('resources/list');
  const {result:{tools}} = await request('tools/list');
  for (const name of ['tokens_list','token_values_get','component_config_get']) {
    const uri = tools.find(tool => tool.name === name)?._meta?.ui?.resourceUri;
    const tool = tools.find(item => item.name === name);
    assert(tool.outputSchema.required.includes('payload'), name);
    if (name === 'component_config_get') assert.equal(tool.inputSchema.properties.propertyNames.items.type, 'string');
    if (name !== 'token_values_get') assert.deepEqual(tool.inputSchema.properties.tokenFormat.enum, ['raw','swift','kotlin','xml','react']);
    assert(uri?.startsWith('ui://'), name);
    assert(resources.some(item => item.uri === uri && item.mimeType === 'text/html;profile=mcp-app'), name);
    const resource = await request('resources/read', {uri});
    assert.equal(resource.result.contents[0].mimeType, 'text/html;profile=mcp-app');
    assert.match(resource.result.contents[0].text, /ui\/initialize/);
  }
  assert(!tools.some(tool => tool.name === 'token_update'));
  assert((await request('tools/call', {name:'token_update',arguments:{}})).error);
  console.log('OK: real MCP handshake, three tool bindings, HTML resources, write rejection');
  if (live) {
    const designSystem = process.env.DSBUILDER_DESIGN_SYSTEM;
    assert(designSystem || process.env.DSBUILDER_WORKSPACE, 'Select a design system or workspace');
    const reply = await request('tools/call', {name:'tokens_list',arguments:{...(designSystem && {designSystem}),limit:1,tokenFormat:'xml'}});
    if (reply.error || reply.result?.isError) {
      const message = reply.result?.content?.find(item => item.type === 'text')?.text;
      let code = reply.error?.code ?? 'tool error';
      if (message) {
        try { code = JSON.parse(message).code ?? code; } catch { code = 'unstructured tool error'; }
      }
      throw new Error('Dev tokens_list failed: ' + code);
    }
    assert.equal(reply.result.structuredContent.operation,'tokens_list');
    console.log('OK: dev tokens_list returned structured data');
  }
  if (process.argv.includes('--button-m')) {
    const scope = process.env.DSBUILDER_DESIGN_SYSTEM ? { designSystem: process.env.DSBUILDER_DESIGN_SYSTEM } : {};
    async function data(name, args) {
      const { result } = await request('tools/call', { name, arguments: {...scope, ...args} });
      assert(result && !result.isError, name);
      const body = JSON.parse(result.content[0].text);
      return body.data ?? body;
    }
    const { items: buttons } = await data('components_list', { name: 'Button', platform: 'web' });
    assert(buttons.length, 'Expected a web Button in this design system');
    const component = { componentId: buttons[0].id };
    const configs = await data('component_configurations_list', component);
    const appearance = { appearanceId: configs.items.find(item => item.isDefault).id };
    const axes = await data('component_variations_get', appearance);
    const styles = await data('component_styles_get', {...component, limit: 200});
    const medium = styles.items.find(style => style.name === 'm');
    assert(medium, 'Expected a size M');
    const selectedValueIds = axes.flatMap(axis => {
      const value = axis.values.find(item => item.styleId === medium.id) ??
        axis.values.find(item => item.styleId === axis.defaultStyleId);
      return value ? [value.id] : [];
    });
    const args = {...scope, ...appearance, selectedValueIds, tokenFormat:'xml', propertyNames:['height']};
    if (process.env.DSBUILDER_PREVIEW_TENANT) args.previewTenantId = process.env.DSBUILDER_PREVIEW_TENANT;
    const { result } = await request('tools/call', { name:'component_config_get', arguments:args });
    const { payload, preview } = result.structuredContent;
    assert.deepEqual(JSON.parse(result.content[0].text), payload);
    assert(payload.data.propertyValues.length && payload.data.propertyValues.every(row => row.propertyName === 'height'));
    assert.equal(preview.rows.find(row => row.name === 'height').value, payload.data.propertyValues[0].value);
    assert(preview.rows.some(row => row.name === 'backgroundColor' && row.value));
    console.log('OK: live Button M preview with resolved theme and separately filtered layout');
  }
} finally {
  clearTimeout(timer);
  child.stdin.end();
}
