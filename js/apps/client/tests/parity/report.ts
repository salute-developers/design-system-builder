import { readdir, readFile, writeFile } from 'node:fs/promises';
import path from 'node:path';
import type { ComponentResult, RunInfo } from './results.ts';

/** Данные отчёта: сведения о прогоне, результат сверки журнала и компоненты. */
export type ParityReport = Readonly<{
    run: RunInfo;
    finishedAt: string;
    journal: Readonly<{ unchanged: boolean; before: RunInfo['journalBefore']; after: RunInfo['journalBefore'] }>;
    components: readonly ComponentResult[];
}>;

/** Читает результаты компонентов, записанные воркерами. */
export async function readComponentResults(outDir: string): Promise<ComponentResult[]> {
    const dir = path.join(outDir, 'components');
    let files: string[];
    try {
        files = (await readdir(dir)).filter((file) => file.endsWith('.json'));
    } catch {
        return [];
    }
    const results = await Promise.all(
        files.map(async (file) => JSON.parse(await readFile(path.join(dir, file), 'utf8')) as ComponentResult),
    );
    return results.sort((left, right) => left.component.localeCompare(right.component));
}

/** Пишет `report.json` и `index.html`; возвращает путь к HTML. */
export async function writeReport(report: ParityReport, outDir: string): Promise<string> {
    await writeFile(path.join(outDir, 'report.json'), JSON.stringify(report, null, 2));
    const file = path.join(outDir, 'index.html');
    await writeFile(file, renderHtml(report));
    return file;
}

/** Встраиваемый JSON без закрывающих тегов скрипта. */
const embed = (value: unknown) => JSON.stringify(value).replace(/</g, '\\u003c');

export function renderHtml(report: ParityReport): string {
    return `<!doctype html>
<html lang="ru">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Сравнение компонентов: билдер и Storybook</title>
<style>
:root { color-scheme: light; --ink: #1d1d1f; --muted: #6b6b70; --line: #e3e3e6; --bg: #f6f6f7; --card: #fff;
  --ok: #1f7a3d; --bad: #b3261e; --warn: #8a5a00; --accent: #2f5bd3; }
* { box-sizing: border-box; }
body { margin: 0; font: 14px/1.45 -apple-system, BlinkMacSystemFont, "Segoe UI", Inter, sans-serif; color: var(--ink); background: var(--bg); }
header { padding: 28px 32px 8px; }
h1 { font-size: 22px; margin: 0 0 6px; letter-spacing: -0.01em; }
h2 { font-size: 16px; margin: 28px 0 10px; }
main { padding: 0 32px 48px; max-width: 1500px; }
.meta { color: var(--muted); display: flex; flex-wrap: wrap; gap: 4px 18px; }
.banner { margin: 14px 0 0; padding: 10px 14px; border-radius: 8px; background: #fff4e5; color: var(--warn); }
.banner.bad { background: #fdecea; color: var(--bad); }
table { border-collapse: collapse; width: 100%; background: var(--card); border: 1px solid var(--line); border-radius: 8px; overflow: hidden; }
th, td { text-align: left; padding: 7px 10px; border-bottom: 1px solid var(--line); vertical-align: top; }
th { font-weight: 600; color: var(--muted); font-size: 12px; text-transform: none; background: #fafafa; }
td.num { text-align: right; font-variant-numeric: tabular-nums; }
code { font: 12px/1.4 ui-monospace, SFMono-Regular, Menlo, monospace; }
.ok { color: var(--ok); } .bad { color: var(--bad); } .warn { color: var(--warn); }
.filters { display: flex; flex-wrap: wrap; gap: 10px; align-items: center; margin: 8px 0 14px; position: sticky; top: 0; background: var(--bg); padding: 10px 0; z-index: 1; }
select, input { font: inherit; padding: 5px 8px; border: 1px solid var(--line); border-radius: 6px; background: #fff; }
.card { background: var(--card); border: 1px solid var(--line); border-radius: 10px; padding: 14px 16px; margin: 0 0 12px; }
.card h3 { margin: 0 0 4px; font-size: 14px; }
.card .sub { color: var(--muted); font-size: 12px; margin-bottom: 10px; }
.shots { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; margin: 8px 0 10px; }
.shots figure { margin: 0; }
.shots figcaption { color: var(--muted); font-size: 12px; margin-bottom: 4px; }
.shots img { max-width: 100%; border: 1px solid var(--line); border-radius: 6px; background: repeating-conic-gradient(#eee 0% 25%, #fff 0% 50%) 50% / 12px 12px; }
details summary { cursor: pointer; color: var(--accent); margin: 6px 0; }
pre { background: #fafafa; border: 1px solid var(--line); border-radius: 6px; padding: 8px; overflow: auto; font-size: 12px; }
.pill { display: inline-block; padding: 1px 8px; border-radius: 999px; font-size: 12px; background: #eef1fb; color: var(--accent); margin-right: 6px; }
.more { margin: 10px 0; }
button { font: inherit; padding: 6px 12px; border-radius: 6px; border: 1px solid var(--line); background: #fff; cursor: pointer; }
.overlay { border-top: 1px dashed var(--line); margin-top: 12px; padding-top: 10px; }
.overlay h4 { margin: 0 0 4px; font-size: 13px; }
</style>
</head>
<body>
<header>
<h1>Сравнение компонентов: превью билдера и Storybook sdds-serv</h1>
<div class="meta" id="meta"></div>
<div id="banners"></div>
</header>
<main>
<h2>Сводка по компонентам</h2>
<table id="summary"></table>
<h2>Тема</h2>
<div id="theme"></div>
<h2>Находки уровня компонента</h2>
<table id="findings"></table>
<h2>Постоянные расхождения переменных ядра</h2>
<p class="meta">Переменные, которые расходятся не меньше чем в 80% сравнённых точек компонента: обычно это значение свойства дизайн-системы, а не отдельной точки.</p>
<table id="persistent"></table>
<h2>Точки</h2>
<div class="filters">
<select id="f-component"></select>
<select id="f-theme"><option value="">Все темы</option><option value="light">Светлая</option><option value="dark">Тёмная</option></select>
<select id="f-status"><option value="diff,theme-pixels,error">Расхождения и ошибки</option><option value="diff">Расхождения</option><option value="theme-pixels">Тема и пиксели</option><option value="theme">Только из-за темы</option><option value="error">Ошибки</option><option value="match">Совпадения</option><option value="">Все</option></select>
<select id="f-kind"><option value="">Все виды точек</option><option value="combination">Сочетания вариаций</option><option value="variation">Прочие вариации</option><option value="prop">Пропсы</option><option value="state">Состояния</option><option value="scenario">Сценарии поведения</option><option value="full">Полный перебор</option></select>
<input id="f-text" placeholder="Вариация, проп, переменная…" size="28">
<span id="f-count" class="meta"></span>
</div>
<div id="points"></div>
<div class="more"><button id="more" hidden>Показать ещё</button></div>
</main>
<script>
const report = ${embed(report)};
const $ = (id) => document.getElementById(id);
const esc = (v) => String(v ?? '').replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[c]);
const kindNames = { 'unpaired-story': 'История без пары', 'style-missing-in-builder': 'Стиль отсутствует в билдере',
  'style-missing-in-storybook': 'Стиль только в билдере', 'prop-missing-in-builder': 'Проп недоступен в билдере',
  'prop-missing-in-storybook': 'Проп только в билдере', 'default-differs': 'Разное значение по умолчанию',
  'appearance-not-passed': 'Оформление не передаётся пропом appearance', 'hidden-arg-passed': 'Билдер передаёт скрытый аргумент',
  'condition-unsatisfiable': 'Условие невыполнимо', 'variation-missing-in-storybook': 'Вариации нет в истории Storybook',
  'unmatched-component': 'Компонент не сопоставлен' };
const themeName = { light: 'светлая', dark: 'тёмная' };
const fmtMs = (ms) => ms >= 60000 ? Math.round(ms / 6000) / 10 + ' мин' : Math.round(ms / 100) / 10 + ' с';

const run = report.run;
const versions = [...new Set(report.components.map((c) => c.pluginCoreVersion).filter(Boolean))];
$('meta').innerHTML = [
  'Дизайн-система: <b>' + esc(run.designSystem.name) + '</b>',
  'Storybook: ' + esc(run.storybookUrl),
  'Ядро плагина: ' + esc(versions.join(', ') || 'неизвестно'),
  'Ядро Storybook: ' + esc(run.storybookCoreVersion),
  'Темы: ' + run.themes.map((t) => themeName[t]).join(', '),
  'Порог пикселей: ' + (run.pixelThreshold * 100) + '%',
  'Запуск: ' + new Date(run.startedAt).toLocaleString('ru-RU'),
].map((s) => '<span>' + s + '</span>').join('');
const banners = [];
if (!report.journal.unchanged) banners.push('<div class="banner bad">Прогон ошибочный: журнал изменений дизайн-системы изменился во время прогона (было ' + esc(report.journal.before.total) + ', стало ' + esc(report.journal.after.total) + ' записей). Часть точек могла сравниваться с изменённой дизайн-системой.</div>');
const sbVersion = (run.storybookCoreVersion.match(/^\\d[\\w.-]*/) || [])[0];
if (sbVersion && versions.some((v) => v !== sbVersion)) banners.push('<div class="banner">Версии ядра различаются: плагин ' + esc(versions.join(', ')) + ', Storybook ' + esc(sbVersion) + '.</div>');
if (run.full) banners.push('<div class="banner">Полный перебор всех сочетаний (--full).</div>');
$('banners').innerHTML = banners.join('');

// Сводка
const rows = report.components.map((c) => {
  const pts = c.pairs.flatMap((p) => p.points);
  const sc = c.pairs.flatMap((p) => p.scenarios);
  const count = (s) => pts.filter((p) => p.status === s).length + sc.filter((p) => p.status === s).length;
  const layers = pts.filter((p) => p.overlay);
  const layer = layers.length ? layers.filter((p) => p.overlay.status === 'diff').length + ' / ' + layers.filter((p) => p.overlay.status === 'error').length : '—';
  return '<tr><td><b>' + esc(c.component) + '</b>' + (c.status !== 'compared' ? ' <span class="bad">' + esc(c.status === 'error' ? 'ошибка: ' + (c.error || '') : 'не сопоставлен') + '</span>' : '') +
    '</td><td class="num">' + (pts.length + sc.length) + '</td><td class="num ok">' + count('match') + '</td><td class="num">' + count('theme') + '</td><td class="num warn">' + count('theme-pixels') + '</td><td class="num bad">' + count('diff') +
    '</td><td class="num warn">' + count('error') + '</td><td class="num">' + layer + '</td><td class="num">' + c.findings.length + '</td><td class="num">' + fmtMs(c.durationMs) + '</td></tr>';
});
$('summary').innerHTML = '<tr><th>Компонент</th><th>Точек</th><th>Совпало</th><th>Только тема</th><th title="Расхождение темы и разница снимков: проверить вручную">Тема и пиксели</th><th>Расхождений</th><th>Ошибок</th><th title="Точки с расхождением и с ошибкой слоя">Слой: расх. / ошибок</th><th>Находок</th><th>Время</th></tr>' + rows.join('');

// Тема
const themeDiffs = new Map();
for (const c of report.components) for (const d of c.themeDiffs) themeDiffs.set(d.theme + d.name + d.storybook + d.builder, d);
$('theme').innerHTML = themeDiffs.size
  ? '<table><tr><th>Тема</th><th>Переменная</th><th>Storybook</th><th>Билдер</th></tr>' + [...themeDiffs.values()].map((d) =>
      '<tr><td>' + themeName[d.theme] + '</td><td><code>' + esc(d.name) + '</code></td><td><code>' + esc(d.storybook) + '</code></td><td><code>' + esc(d.builder) + '</code></td></tr>').join('') + '</table>'
  : '<p class="ok">Переменные темы и фон совпадают.</p>';

// Находки
const findings = report.components.flatMap((c) => c.findings);
$('findings').innerHTML = findings.length
  ? '<tr><th>Компонент</th><th>Находка</th><th>Что</th><th>Подробности</th></tr>' + findings.map((f) =>
      '<tr><td>' + esc(f.component) + (f.story ? '<div class="meta"><code>' + esc(f.story) + '</code></div>' : '') + '</td><td>' + esc(kindNames[f.kind] || f.kind) + '</td><td><code>' + esc(f.subject) + '</code></td><td>' + esc(f.detail) + '</td></tr>').join('')
  : '<tr><td class="ok">Находок нет</td></tr>';

// Постоянные расхождения переменных
const persistent = [];
for (const c of report.components) {
  const compared = c.pairs.flatMap((p) => p.points).filter((r) => r.comparison);
  const counts = new Map();
  for (const r of compared) for (const d of r.comparison.variableDiffs) {
    const key = r.theme + '|' + d.name;
    const entry = counts.get(key) || { theme: r.theme, d, n: 0 };
    entry.n += 1;
    counts.set(key, entry);
  }
  const perTheme = (theme) => compared.filter((r) => r.theme === theme).length;
  for (const e of counts.values()) if (e.n >= 0.8 * perTheme(e.theme)) persistent.push({ component: c.component, ...e, total: perTheme(e.theme) });
}
$('persistent').innerHTML = persistent.length
  ? '<tr><th>Компонент</th><th>Тема</th><th>Переменная ядра</th><th>Свойство билдера</th><th>Storybook</th><th>Билдер</th><th>Точек</th></tr>' + persistent.map((e) =>
      '<tr><td>' + esc(e.component) + '</td><td>' + themeName[e.theme] + '</td><td><code>' + esc(e.d.name) + '</code></td><td>' + (e.d.property ? '<code>' + esc(e.d.property) + '</code>' : '—') +
      '</td><td><code>' + esc(e.d.storybook) + '</code></td><td><code>' + esc(e.d.builder) + '</code></td><td class="num">' + e.n + ' из ' + e.total + '</td></tr>').join('')
  : '<tr><td class="ok">Нет</td></tr>';

// Точки и сценарии
const items = [];
for (const c of report.components) for (const p of c.pairs) {
  for (const r of p.points) items.push({ component: c.component, story: p.storybook, theme: r.theme, status: r.status, kind: r.point.kind,
    title: r.point.label, state: r.point.state, explainedBy: r.point.explainedBy, error: r.error, comparison: r.comparison, images: r.images, overlay: r.overlay });
  for (const s of p.scenarios) items.push({ component: c.component, story: p.storybook, theme: s.theme, status: s.status, kind: 'scenario',
    title: 'Сценарий: ' + s.step, error: s.error, comparison: s.comparison, images: s.images, aria: s.aria });
}
$('f-component').innerHTML = '<option value="">Все компоненты</option>' + report.components.map((c) => '<option>' + esc(c.component) + '</option>').join('');
let limit = 60;
const statusHtml = (status) => status === 'match' ? '<span class="ok">совпадает</span>' : status === 'error' ? '<span class="warn">ошибка</span>' : status === 'theme' ? '<span class="warn">только из-за темы</span>' : status === 'theme-pixels' ? '<span class="warn">тема и пиксели: проверить</span>' : '<span class="bad">расхождение</span>';
const metrics = (cmp) => cmp ? ' · пиксели ' + (cmp.pixelRatio * 100).toFixed(2) + '% · размер ' + esc(cmp.size.storybook) + ' / ' + esc(cmp.size.builder) : '';
/** Снимки, переменные ядра и вычисленные стили одного сравнения (поле или слой). */
function comparisonHtml(cmp, images) {
  let html = '';
  if (images) html += '<div class="shots"><figure><figcaption>Storybook</figcaption><img loading="lazy" src="' + esc(images.storybook) + '"></figure><figure><figcaption>Билдер</figcaption><img loading="lazy" src="' + esc(images.builder) + '"></figure>' +
    (images.diff ? '<figure><figcaption>Разница</figcaption><img loading="lazy" src="' + esc(images.diff) + '"></figure>' : '') + '</div>';
  if (cmp && cmp.variableDiffs.length) html += '<table><tr><th>Переменная ядра</th><th>Свойство билдера</th><th>Storybook</th><th>Билдер</th></tr>' + cmp.variableDiffs.map((d) =>
    '<tr><td><code>' + esc(d.name) + '</code>' + (d.theme ? ' <span class="pill">тема</span>' : '') + (d.oneSided ? ' <span class="pill">одна сторона</span>' : '') + '</td><td>' + (d.property ? '<code>' + esc(d.property) + '</code>' : '—') + '</td><td><code>' + esc(d.storybook) + '</code></td><td><code>' + esc(d.builder) + '</code></td></tr>').join('') + '</table>';
  if (cmp && (cmp.styleDiffs.length || cmp.missingNodes.length)) html += '<details><summary>Вычисленные стили: ' + cmp.styleDiffs.length + ' расхождений, узлов только на одной стороне: ' + cmp.missingNodes.length + '</summary><table><tr><th>Узел</th><th>Свойство</th><th>Storybook</th><th>Билдер</th></tr>' +
    cmp.styleDiffs.map((d) => '<tr><td><code>' + esc(d.path) + '</code></td><td><code>' + esc(d.property) + '</code>' + (d.theme ? ' <span class="pill">тема</span>' : '') + '</td><td><code>' + esc(d.storybook) + '</code></td><td><code>' + esc(d.builder) + '</code></td></tr>').join('') +
    cmp.missingNodes.map((n) => '<tr><td colspan="2"><code>' + esc(n.path) + '</code></td><td colspan="2">нет в ' + (n.side === 'builder' ? 'билдере' : 'Storybook') + '</td></tr>').join('') + '</table></details>';
  return html;
}
/** Результат слоя рядом с результатом поля. */
function overlayHtml(o) {
  const cropped = o.cropped ? Object.keys(o.cropped).filter((side) => o.cropped[side]).map((side) => side === 'builder' ? 'билдер' : 'Storybook') : [];
  let html = '<div class="overlay"><h4>Слой</h4><div class="sub">' + statusHtml(o.status) + metrics(o.comparison) +
    (cropped.length ? ' · <span class="pill">обрезан: ' + esc(cropped.join(', ')) + '</span>' : '') + '</div>';
  if (o.error) html += '<pre>' + esc(o.error) + '</pre>';
  return html + comparisonHtml(o.comparison, o.images) + '</div>';
}
function card(i) {
  const cmp = i.comparison;
  let html = '<div class="card"><h3>' + esc(i.component) + ' · ' + esc(i.title) + '</h3><div class="sub">' + statusHtml(i.status) + ' · тема ' + themeName[i.theme] + ' · <code>' + esc(i.story) + '</code>' +
    (i.explainedBy ? ' · <span class="pill">' + esc(kindNames[i.explainedBy]) + '</span>' : '') +
    (i.overlay ? ' · поле: ' + statusHtml(cmp ? cmp.status : 'error') : '') + metrics(cmp) + '</div>';
  if (i.error) html += '<pre>' + esc(i.error) + '</pre>';
  html += comparisonHtml(cmp, i.images);
  if (i.aria && i.aria.storybook !== i.aria.builder) html += '<details open><summary>ARIA-снимки различаются</summary><div class="shots" style="grid-template-columns:1fr 1fr"><pre>' + esc(i.aria.storybook) + '</pre><pre>' + esc(i.aria.builder) + '</pre></div></details>';
  if (i.overlay) html += overlayHtml(i.overlay);
  return html + '</div>';
}
function render() {
  const component = $('f-component').value, theme = $('f-theme').value, statuses = $('f-status').value, kind = $('f-kind').value, text = $('f-text').value.trim().toLowerCase();
  const list = items.filter((i) => (!component || i.component === component) && (!theme || i.theme === theme) && (!statuses || statuses.split(',').includes(i.status)) &&
    (!kind || i.kind === kind) && (!text || JSON.stringify([i.title, i.comparison && i.comparison.variableDiffs, i.overlay && i.overlay.error, i.overlay && i.overlay.comparison && i.overlay.comparison.variableDiffs]).toLowerCase().includes(text)));
  $('f-count').textContent = 'Показано ' + Math.min(limit, list.length) + ' из ' + list.length;
  $('points').innerHTML = list.slice(0, limit).map(card).join('') || '<p class="meta">Нет точек по фильтру.</p>';
  $('more').hidden = list.length <= limit;
}
for (const id of ['f-component', 'f-theme', 'f-status', 'f-kind']) $(id).addEventListener('change', () => { limit = 60; render(); });
$('f-text').addEventListener('input', () => { limit = 60; render(); });
$('more').addEventListener('click', () => { limit += 60; render(); });
render();
</script>
</body>
</html>
`;
}
