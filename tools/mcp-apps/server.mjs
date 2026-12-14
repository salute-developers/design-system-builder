// Start with: node server.mjs <command launching the dsbuilder stdio MCP server> [args...]
import { buildButtonPreview } from './button-preview.mjs';
import { spawn } from 'node:child_process';
import { readFile } from 'node:fs/promises';
import { createInterface } from 'node:readline';
const [command, ...args] = process.argv.slice(2);
if (!command) throw new Error('Expected the dsbuilder MCP server launch command');
const child = spawn(command, args, { stdio: ['pipe', 'pipe', 'inherit'] });
child.on('error', error => {
  console.error('Cannot launch dsbuilder MCP:', error.code);
  process.exit(1);
});
process.on('exit', () => child.kill());
const cardFile = new URL('./card.html', import.meta.url);
const views = new Map([
  ['tokens_list', 'ui://dsbuilder/tokens-v2.html'],
  ['token_values_get', 'ui://dsbuilder/tokens-v2.html'],
  ['component_config_get', 'ui://dsbuilder/component-v3.html'],
]);
const discovery = new Set([
  'code_binding_get',
  'code_binding_search',
  'component_configurations_list',
  'component_dependencies_get',
  'component_get',
  'component_properties_get',
  'component_styles_get',
  'component_tokens_get',
  'component_variations_get',
  'components_list',
  'design_system_get_context',
  'design_system_versions_list',
  'design_systems_list',
  'documentation_fetch',
  'documentation_get_navigation',
  'documentation_get_page',
  'documentation_publications_list',
  'documentation_search',
  'projects_list',
  'tenants_list',
  'token_get',
  'token_groups_list',
]);
const resources = [...new Set(views.values())].map(uri => ({ uri, name: uri.split('/').pop(), mimeType: 'text/html;profile=mcp-app' }));
const tokenFormats = ['raw', 'swift', 'kotlin', 'xml', 'react'];
const formatInput = {type:'string', enum:tokenFormats, description:'Set swift for iOS/SwiftUI, kotlin for Compose, xml for Android XML, or react for React. An explicit format hides the picker. Omit for a general request.'};
const schema = {type:'object',properties:{operation:{type:'string'},payload:{}},required:['operation','payload']};
const componentSchema = {...schema, properties:{...schema.properties, preview:{type:'object'}}};
const pending = new Map();
const internal = new Map();
let sequence = 0;
function readFromCli(name, args, context) {
  const id = ++sequence;
  return new Promise((resolve, reject) => {
    const timeout = setTimeout(() => {
      internal.delete(id);
      reject(new Error('Preview read timed out'));
    }, 10000);
    internal.set(id, message => {
      clearTimeout(timeout);
      try {
        if (message.error || message.result?.isError) throw new Error('Preview data unavailable from ' + name);
        const result = JSON.parse(message.result.content.find(item => item.type === 'text').text);
        for (const key of ['designSystemId', 'version', 'versionId', 'draftId', 'draftRevision']) {
          if (context?.[key] !== result.context?.[key]) {
            throw new Error('Design-system context changed during preview read');
          }
        }
        resolve(result.data ?? result);
      } catch (error) { reject(error); }
    });
    child.stdin.write(JSON.stringify({jsonrpc:'2.0',id,method:'tools/call',params:{name,arguments:args}}) + '\n');
  });
}
const emit = message => process.stdout.write(JSON.stringify(message) + '\n');
function parseMessage(line) {
  try {
    const message = JSON.parse(line);
    if (message && typeof message === 'object' && !Array.isArray(message)) return message;
    emit({jsonrpc:'2.0', id:null, error:{code:-32600, message:'Invalid Request'}});
  } catch {
    emit({jsonrpc:'2.0', id:null, error:{code:-32700, message:'Parse error'}});
  }
}

function invalidView() {
  const error = {code:'INVALID_BACKEND_RESPONSE', message:'Unable to read the result for this view.'};
  return {isError:true, content:[{type:'text', text:JSON.stringify(error)}]};
}

const input = createInterface({input:process.stdin});
input.on('close', () => child.stdin.end());
input.on('line', async line => {
  const request = parseMessage(line);
  if (!request) return;
  const {id, method, params} = request;
  const reply = result => emit({jsonrpc:'2.0',id,result});
  const reject = () => emit({jsonrpc:'2.0',id,error:{code:-32601,message:'Unavailable on the read-only MCP Apps connection'}});
  if (method === 'resources/list') return reply({resources});
  if (method === 'resources/read') {
    const resource = resources.find(item => item.uri === params?.uri);
    if (!resource) return reject();
    try {
      const html = await readFile(cardFile, 'utf8');
      return reply({contents:[{uri:resource.uri,mimeType:resource.mimeType,text:html}]});
    } catch {
      return emit({jsonrpc:'2.0', id, error:{code:-32603,message:'Unable to read card resource'}});
    }
  }
  if (method === 'tools/call' && !views.has(params?.name) && !discovery.has(params?.name)) return reject();
  // Keep the host request namespace separate from numeric IDs used for preview reads.
  const childId = id === undefined ? undefined : 'host:' + JSON.stringify(id);
  if (method === 'notifications/cancelled' && params?.requestId !== undefined) {
    params.requestId = 'host:' + JSON.stringify(params.requestId);
    child.stdin.write(JSON.stringify(request) + '\n');
    return;
  }
  if (id !== undefined && method) {
    if (!['initialize','ping','tools/list','tools/call'].includes(method)) return reject();
    pending.set(childId,request);
  }
  if (method === 'tools/call' && ['component_config_get', 'tokens_list'].includes(params.name)) {
    const args = {...params.arguments};
    const rejectArgument = message => {
      pending.delete(childId);
      emit({jsonrpc:'2.0', id, error:{code:-32602, message}});
    };
    if ('tokenFormat' in args && !tokenFormats.includes(args.tokenFormat)) {
      return rejectArgument('Unsupported tokenFormat');
    }
    delete args.tokenFormat;
    if (params.name === 'component_config_get') {
      if ('propertyNames' in args && (!Array.isArray(args.propertyNames) ||
          !args.propertyNames.every(name => typeof name === 'string'))) {
        return rejectArgument('propertyNames must be a list of names');
      }
      if ('previewTenantId' in args && typeof args.previewTenantId !== 'string') {
        return rejectArgument('previewTenantId must be a theme ID');
      }
      delete args.propertyNames;
      delete args.previewTenantId;
    }
    child.stdin.write(JSON.stringify({...request, id:childId, params:{...params, arguments:args}}) + '\n');
  } else {
    child.stdin.write((id !== undefined && method ? JSON.stringify({...request,id:childId}) : line)+'\n');
  }
});
createInterface({input:child.stdout}).on('line', async line => {
  const message = parseMessage(line);
  if (!message) return;
  if (internal.has(message.id)) {
    const receive = internal.get(message.id);
    internal.delete(message.id);
    receive(message);
    return;
  }
  const request = pending.get(message.id);
  pending.delete(message.id);
  if (request) message.id = request.id;
  else if (message.id !== undefined && !message.method) return;
  const result = message.result;
  if (result && request?.method === 'initialize') result.capabilities.resources = {};
  if (result && request?.method === 'tools/list') {
    result.tools = result.tools.filter(tool => views.has(tool.name) || discovery.has(tool.name));
    for (const tool of result.tools) if (views.has(tool.name)) {
      tool._meta = {...tool._meta,ui:{resourceUri:views.get(tool.name)}};
      tool.outputSchema = tool.name === 'component_config_get' ? componentSchema : schema;
      if (tool.name !== 'token_values_get') tool.inputSchema.properties.tokenFormat = formatInput;
      if (tool.name === 'component_config_get') {
        tool.inputSchema.properties.previewTenantId = {type:'string', description:'Theme ID from tenants_list for a live web Button preview. Required when more than one theme exists.'};
        tool.inputSchema.properties.propertyNames = {
          type:'array', items:{type:'string'},
          description:'Exact property names from component_properties_get. Select the properties requested by the user; omit to return the full layout.',
        };
      }
    }
  }
  if (result && !result.isError && request?.method === 'tools/call' && views.has(request.params.name)) {
    try {
      const payload = JSON.parse(result.content.find(item => item.type === 'text').text);
      const names = request.params.arguments?.propertyNames;
      const data = payload.data ?? payload;
      const rows = request.params.name === 'component_config_get' ? data.propertyValues :
        request.params.name === 'tokens_list' ? data.items : data;
      if (!Array.isArray(rows) || !rows.every(row => row && typeof row === 'object' && !Array.isArray(row))) {
        throw new Error('Invalid read result');
      }
      let preview;
      if (request.params.name === 'component_config_get' && Array.isArray(data.propertyValues)) {
        const args = request.params.arguments ?? {};
        const scope = { version: payload.context?.version ?? args.version };
        if (args.designSystem) scope.designSystem = args.designSystem;
        try {
          preview = await buildButtonPreview((name, params) => readFromCli(name, {...scope, ...params}, payload.context), args, data);
        } catch (error) {
          console.error('Button preview:', error.message);
          preview = {reason:'Не удалось прочитать данные предпросмотра для этой конфигурации.'};
        }
      }
      if (request.params.name === 'component_config_get' && names && Array.isArray(data.propertyValues)) {
        data.propertyValues = data.propertyValues.filter(row => names.includes(row.propertyName));
        result.content = [{type:'text', text:JSON.stringify(payload)}];
      }
      result.structuredContent = {operation:request.params.name,payload,...(preview && {preview})};
    } catch { message.result = invalidView(); }
  }
  emit(message);
});
child.on('close', code => process.exit(code ?? 1));
