// The same scoped MCP reads supply the card and the preview. No browser credentials are required.
export async function buildButtonPreview(read, args, data) {
  async function itemsOf(name, params) {
    const items = [];
    const seen = new Set();
    let cursor;
    do {
      const page = await read(name, { ...params, limit: 50, ...(cursor && { cursor }) });
      items.push(...page.items);
      cursor = page.nextCursor;
      if (cursor && seen.has(cursor)) throw new Error('Repeated preview page cursor');
      seen.add(cursor);
    } while (cursor);
    return items;
  }

  const { items } = await read('components_list', { name: 'Button', platform: 'web', limit: 1 });
  const button = items.find(item => item.name === 'Button' && item.platform === 'web');
  if (!button) return;
  const component = { componentId: button.id };
  const configs = await itemsOf('component_configurations_list', component);
  const config = configs.find(item => item.id === args.appearanceId);
  if (!config) return;

  const [axes, styles, tenants] = await Promise.all([
    read('component_variations_get', { appearanceId: config.id }),
    itemsOf('component_styles_get', component),
    args.previewTenantId ? itemsOf('tenants_list', {}) : read('tenants_list', { limit: 2 }).then(page => page.items),
  ]);
  const selected = new Set(data.selectedValueIds);
  const names = new Map(styles.map(item => [item.id, item.name]));
  const variants = axes.flatMap(axis => axis.values.filter(v => selected.has(v.id))
    .map(v => v.displayName || names.get(v.styleId) || v.authoredId)).filter(Boolean);
  const title = ['Button', ...variants].join(' · ');
  const tenant = args.previewTenantId ? tenants.find(item => item.id === args.previewTenantId) : tenants[0];
  if (!args.previewTenantId && tenants.length > 1) return { title, reason: 'Для предпросмотра выберите тему через previewTenantId.' };
  const tenantId = tenant?.id;
  if (!tenantId) return { title, reason: 'В дизайн-системе нет темы для предпросмотра.' };

  const reads = new Map();
  function webValue(id) {
    if (!reads.has(id)) reads.set(id, read('token_values_get', { tokenId: id, platform: 'web', tenantId })
      .then(rows => {
        const values = rows.filter(row => row.platform === 'web' && row.tenantId === tenantId);
        const row = values.find(row => row.mode === 'light') ?? values.find(row => row.mode == null);
        return Array.isArray(row?.value) && row.value.length === 1 ? row.value[0] : row?.value;
      }));
    return reads.get(id);
  }

  const properties = new Set(['height', 'minHeight', 'width', 'minWidth', 'maxWidth', 'paddingTop', 'paddingBottom', 'paddingStart', 'paddingEnd', 'iconMargin', 'valueMargin',
    'shape', 'backgroundColor', 'labelColor', 'valueColor', 'focusColor', 'labelStyle']);
  const rows = await Promise.all(data.propertyValues.filter(row => properties.has(row.propertyName)).map(async row => {
    let value = row.value;
    if (row.tokenId) value = await webValue(row.tokenId);
    else if (row.propertyName === 'labelStyle' && typeof value === 'string') {
      const name = value.startsWith('screen-') ? value : 'screen-s.' + value;
      const { items } = await read('tokens_list', { type: 'typography', name, limit: 1 });
      value = items.length ? await webValue(items[0].id) : undefined;
    }
    return { name: row.propertyName, states: row.states, value };
  }));
  if (!rows.some(row => row.states?.length === 0 && row.value != null)) {
    return { title, reason: 'Для выбранных вариаций нет значений, по которым можно построить Button.' };
  }
  return { title, theme: tenant.name, mode: 'light', rows };
}
