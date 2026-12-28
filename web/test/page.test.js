'use strict';
// Tests for the page's script (web/Page.html): formatting, weather symbols, the chart and the sections.

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const { WEB } = require('./env');

const NOW = Date.UTC(2026, 11, 10, 20, 0, 0) / 1000; // 10.12.2026 22.00 Finnish time
const OUT = 'C2:3A:1B:00:11:22';
const IN = 'D1:00:00:00:00:02';

function script() {
  const html = fs.readFileSync(path.join(WEB, 'Page.html'), 'utf8');
  // The template's scriptlet as doGet leaves it when there is no data
  return html.match(/<script>([\s\S]*?)<\/script>/)[1].replace('<?!= boot ?>', 'null');
}

function lq() {
  const ctx = { Intl, Math, JSON, Object, String, Number, Date };
  vm.createContext(ctx);
  vm.runInContext(script(), ctx, { filename: 'Page.html' });
  return ctx.LQ;
}

function sample(extra = {}) {
  const series = { [OUT]: [], [IN]: [] };
  for (let t = NOW - 86400 + 150; t < NOW; t += 300) {
    series[OUT].push([t, -10 + 5 * Math.sin(t / 7200)]);
    series[IN].push([t, 21]);
  }
  return Object.assign({
    version: 'web-2', now: NOW, days: 1, step: 300, source: 'tallentaja',
    names: { [OUT]: 'Ulkona' },
    latest: {
      [OUT]: { t: NOW - 60, temp: -12.36, hum: 85.2, pres: 1003.1, volt: 2.98, rssi: -78 },
      [IN]: { t: NOW - 60, temp: 21.04, hum: 30, pres: 1003.2, volt: 2.2, rssi: -60 },
    },
    status: { received: NOW - 120, fw: 'fw-1', status: { uptime: 93780, reset: 'poweron', rssi: -62, queue: 0, fc: 'ok', err: '' } },
    series,
    extremes: { [OUT]: { min: [NOW - 3600, -15.2], max: [NOW - 40000, -5.1] }, [IN]: { min: [NOW, 21], max: [NOW, 21] } },
  }, extra);
}

test('the page script compiles and its BOOT line is where doGet puts the data', () => {
  assert.doesNotThrow(() => new vm.Script(script(), { filename: 'Page.html' }));
  const raw = fs.readFileSync(path.join(WEB, 'Page.html'), 'utf8');
  assert.match(raw, /<script>\nvar BOOT = <\?!= boot \?>;\n/);
});

test('Finnish formats in Finnish time', () => {
  const L = lq();
  assert.equal(L.clock(NOW), '22.00');
  assert.equal(L.clock(Date.UTC(2026, 6, 1, 6, 5) / 1000), '09.05'); // summer time
  assert.equal(L.dayLabel(NOW), 'to 10.12.');
  assert.equal(L.temp(-12.36), '−12,4 °C');
  assert.equal(L.temp(21.04), '21,0 °C');
  assert.equal(L.ago(30), 'juuri nyt');
  assert.equal(L.ago(600), '10 min sitten');
  assert.equal(L.ago(7800), '2 t 10 min sitten');
  assert.equal(L.ago(3 * 86400), '3 vrk sitten');
  assert.equal(L.duration(93780), '1 vrk 2 t');
  assert.equal(L.esc('<a href="x">&\'</a>'), '&lt;a href=&quot;x&quot;&gt;&amp;&#39;&lt;/a&gt;');
});

test('battery warning follows the tablet: lower limits in the cold', () => {
  const L = lq();
  assert.equal(L.lowBattery(2.4, 10), true);
  assert.equal(L.lowBattery(2.4, -5), false);
  assert.equal(L.lowBattery(2.2, -5), true);
  assert.equal(L.lowBattery(2.1, -25), false);
  assert.equal(L.lowBattery(1.9, -25), true);
});

test('chart axes, ticks and gaps', () => {
  const L = lq();
  assert.deepEqual(JSON.parse(JSON.stringify(L.yAxis(-15.2, -5.1))), { lo: -16, hi: -4, ticks: [-16, -14, -12, -10, -8, -6, -4] });
  assert.deepEqual(JSON.parse(JSON.stringify(L.yAxis(21, 21))).ticks, [19, 20, 21, 22, 23]);
  const day = JSON.parse(JSON.stringify(L.xTicks(NOW - 86400, NOW, 1))).map((k) => k.label);
  assert.deepEqual(day, ['00', '03', '06', '09', '12', '15', '18', '21']);
  const week = JSON.parse(JSON.stringify(L.xTicks(NOW - 7 * 86400, NOW, 7, false))).filter((k) => k.label).map((k) => k.label);
  assert.deepEqual(week, ['pe 4.12.', 'la 5.12.', 'su 6.12.', 'ma 7.12.', 'ti 8.12.', 'ke 9.12.', 'to 10.12.']);
  const narrow = JSON.parse(JSON.stringify(L.xTicks(NOW - 7 * 86400, NOW, 7, true))).filter((k) => k.label).map((k) => k.label);
  assert.deepEqual(narrow, ['pe', 'la', 'su', 'ma', 'ti', 'ke', 'to']);
  assert.equal(JSON.parse(JSON.stringify(L.xTicks(NOW - 7 * 86400, NOW, 7, true))).filter((k) => k.grid).length, 7);
  const segs = L.segments([[0, 1], [300, 1], [600, 1], [2000, 1], [2300, 1]], 300);
  assert.equal(segs.length, 2);
  assert.equal(segs[1][0][0], 2000);
  const c = L.chart(sample(), L.sensors(sample()), 600, 220);
  assert.match(c.svg, /^<svg viewBox="0 0 600 220"/);
  assert.match(L.chart(sample(), L.sensors(sample()).slice(0, 1), 400).svg, /^<svg viewBox="0 0 400 160"/);
  assert.ok(!/NaN|undefined/.test(c.svg));
  assert.equal((c.svg.match(/<path /g) || []).length, 2);
  const empty = L.chart(sample({ series: {} }), [], 320);
  assert.ok(!/NaN|undefined/.test(empty.svg));
  const at = L.valuesAt(sample(), L.sensors(sample()), NOW - 3600);
  assert.equal(at.length, 2);
  assert.equal(at[1].v, 21);
});

test('sensors are named and ordered by TAGS', () => {
  const L = lq();
  const list = JSON.parse(JSON.stringify(L.sensors(sample({ names: { [IN]: 'Sisällä', [OUT]: 'Ulkona' } }))));
  assert.deepEqual(list.map((s) => s.name), ['Sisällä', 'Ulkona']);
  assert.deepEqual(list.map((s) => s.color), ['var(--s0)', 'var(--s1)']);
  assert.deepEqual(JSON.parse(JSON.stringify(L.sensors(sample({ names: {} })))).map((s) => s.name), [OUT, IN].sort());
});

test('recorder page: warnings, sensors, charts and status; no forecast card', () => {
  const L = lq();
  const d = sample();
  let html = L.page(d, L.sensors(d), NOW, '');
  assert.ok(!/class="warn"/.test(html));
  assert.match(html, /Ulkona/);
  assert.match(html, /−12,4\u00a0°C/);
  assert.ok(!html.includes('<h2>Ennuste</h2>'));
  assert.match(html, /paristo 2,20\u00a0V, vaihda paristo/); // 2,2 V indoors is low
  assert.match(html, /Anturit saa nimettyä/);
  assert.match(html, /aria-pressed="true">24 h/);
  assert.ok(!html.includes('data-days="30"'));
  assert.equal((html.match(/class="chart" data-i=/g) || []).length, 2); // a chart per sensor
  assert.match(html, /alin \u221215,2° klo 21\.00 · ylin \u22125,1° klo 10\.53/);
  const week = sample({ days: 7 });
  assert.match(L.extremesText(week, OUT), /^alin \u221215,2° to 10\.12\. · ylin \u22125,1° to 10\.12\.$/);
  assert.ok(!/NaN|undefined/.test(html));

  const stale = sample({ now: NOW + 3 * 3600 });
  html = L.page(stale, L.sensors(stale), NOW, '');
  assert.match(html, /Uusin lukema on 3 t 1 min sitten/);

  const none = sample({ latest: {}, series: {}, status: null });
  html = L.page(none, L.sensors(none), NOW, 'Päivitys epäonnistui');
  assert.match(html, /ei ole vielä lähettänyt lukemia/);
  assert.match(html, /ei vielä yhteyttä/);
  assert.match(html, /Päivitys epäonnistui/);

  const trouble = sample();
  trouble.status.status = { uptime: 60, reset: 'task_wdt', rssi: -85, queue: 400, dropped: 12, rejected: 3, fc: 'virhe: MET: HTTP 403', err: 'lähetys: väärä avain' };
  html = L.page(trouble, L.sensors(trouble), NOW, '');
  for (const s of ['heikko', '400 lukemaa', 'Pudotettu', 'Hylätty', 'MET: HTTP 403', 'väärä avain', 'task_wdt']) assert.ok(html.includes(s), s);

  const tricky = sample({ names: { [OUT]: '<img src=x onerror=alert(1)>' } });
  assert.ok(!L.page(tricky, L.sensors(tricky), NOW, '').includes('<img'));
  // Nothing shared
  html = L.page({ version: 'web-6', now: NOW, days: 1, source: null, shareOff: true }, [], NOW, '');
  assert.ok(html.includes('Sääaseman tietoja ei jaeta tällä hetkellä.'));
});

const ULKO = '00:00:00:00:00:01';

function tabletPanel() {
  const measured = [];
  for (let t = NOW - 86400 + 150; t < NOW; t += 300) measured.push([t, -10 + 3 * Math.sin(t / 9000)]);
  const forecast = [];
  for (let t = NOW - 3600; t <= NOW + 48 * 3600; t += 3600) forecast.push([t, -12, t === NOW + 3600 ? 3.1 : t === NOW + 7200 ? 0.4 : 0, t === NOW + 7200 ? 'sleet' : 'snow']);
  const past = [];
  for (let t = NOW - 86400; t < NOW; t += 3600) past.push([t, -11]);
  return {
    t: NOW, received: NOW, nightHours: 'yö 22–07',
    night: { label: 'Viime yö alin', temp: -18.23, t: NOW - 50000 },
    nightFc: { temp: -20, t: NOW + 6 * 3600 },
    dayMax: { temp: -9.5, t: NOW - 20000 },
    fcNow: -12.2,
    precipNow: { text: '0,4 mm/h lunta', wet: true },
    precipText: 'Lunta nyt, päättyy noin klo 23.40',
    chart: { start: NOW - 86400, end: NOW + 86400, measured, past, forecast, rain: [[NOW, 0.3, 'snow'], [NOW - 3600, 0, 'rain']] },
    warnings: [
      { event: 'Liukkausvaroitus', level: 'yellow', onset: NOW - 3600, expires: NOW + 86400 },
      { event: 'Tuulivaroitus', level: 'orange', onset: NOW + 7200, expires: NOW + 86400 },
      { event: 'Vanha', level: 'red', onset: NOW - 9000, expires: NOW - 60 },
    ],
  };
}

function tabletData(extra = {}) {
  return Object.assign({
    version: 'web-6', now: NOW, days: 1, source: 'tabletti',
    names: { [ULKO]: 'Ulkona' },
    latest: { [ULKO]: { t: NOW - 60, temp: -12.36, hum: 85.2, pres: 1003.1, volt: null, rssi: null } },
    status: { received: NOW - 120, build: 141 },
    series: {}, extremes: {},
    panel: tabletPanel(),
    history: {
      from: '2026-12-04', to: '2026-12-10', start: Date.UTC(2026, 11, 3, 22) / 1000, end: NOW, daily: false, bucket: 1440,
      points: [[NOW - 5 * 86400, -8, -9, -7], [NOW - 5 * 86400 + 1440, -8.5, -9, -8], [NOW - 3600, -12, -12.5, -11.5]],
      rain: [[NOW - 3600, NOW, 0.7]], first: '2026-11-30',
    },
  }, extra);
}

test('tablet page: outdoor values, warnings, the 48 h chart and the history; no forecast card', () => {
  const L = lq();
  const d = tabletData();
  const list = L.sensors(d);
  const html = L.page(d, list, NOW, '');
  for (const s of ['<h2>Ulkona</h2>', '−12,4 °C', '85 % · 1 003 hPa', 'Viime yö alin', '−18,2 °C', '>08.06 · yö 22–07<',
    'Ensi yö ennuste', '−20,0 °C', '>04.00 · yö 22–07<', 'Päivän ylin', 'Ennuste nyt', '0,4 mm/h lunta', 'Lunta nyt, päättyy',
    '<h2>Säävaroitukset</h2>', 'Liukkausvaroitus', 'Tuulivaroitus pe 00.00 alkaen', 'taso oranssi',
    '<h2>Lämpötila</h2>', 'data-kind="main"', '<h2>Historia</h2>', 'data-kind="hist"', '4.12.–10.12.2026',
    'data-range="7" aria-pressed="true"', 'min="2026-11-30"', 'max="2026-12-10"', '<h2>Sääasema</h2>', 'build 141']) {
    assert.ok(html.replace(/\u00a0/g, ' ').replace(/\u202f/g, ' ').includes(s), s);
  }
  assert.ok(!html.includes('Vanha'));
  assert.ok(!html.includes('<h2>Ennuste</h2>'));
  assert.ok(!html.includes('paristo'));
  assert.ok(!/NaN|undefined/.test(html));
  // Legend: the forecast types on the chart and the observed rain
  const legend = L.mainLegend(d.panel);
  assert.ok(legend.includes('Lumi') && legend.includes('Räntä') && !legend.includes('Vesi') && !legend.includes('Satanut'));
  // Observed rain alone brings its type into the legend
  const dry = tabletPanel();
  dry.chart.forecast = dry.chart.forecast.map((p) => [p[0], p[1], 0, p[3]]);
  dry.chart.rain = [[NOW, 0.3, 'rain']];
  assert.ok(L.mainLegend(dry).includes('Vesi'));
  // No warnings: no card; no panel yet: the latest reading only
  assert.equal(L.warningsCard(tabletData({ panel: Object.assign(tabletPanel(), { warnings: [] }) })), '');
  const bare = L.page(tabletData({ panel: null }), list, NOW, '');
  assert.ok(bare.includes('−12,4\u00a0°C') && !bare.includes('data-kind="main"'));
});

test('the 48 h chart follows the app', () => {
  const L = lq();
  const p = tabletPanel();
  const c = L.mainChart(p, 600, 230);
  assert.ok(!/NaN|undefined/.test(c.svg));
  assert.match(c.svg, /stroke-dasharray="7 5"/);           // the forecast curve
  assert.match(c.svg, /fill="var\(--p-snow\)"/);
  assert.match(c.svg, /fill="var\(--p-sleet\)"/);
  assert.ok(!c.svg.includes('var(--rained)'));             // observed rain in the type colours
  assert.match(c.svg, />3,1</);                             // over the 2 mm/h scale: labelled
  assert.match(c.svg, />2 mm\/h</);
  assert.match(c.svg, />−15°</);                            // fixed −15…+15
  assert.match(c.svg, />15°</);
  assert.equal(c.geom.from, NOW - 86400);
  const past = L.mainAt(p, NOW - 3600 + 60);
  assert.match(past, /^to 10\.12\. klo 21\.01: Ulkona −\d+,\d\u00a0°C · ennuste −11,0\u00a0°C · satanut 0,3\u00a0mm$/);
  assert.equal(L.mainAt(p, NOW + 7200 + 60), 'pe 11.12. klo 00.01: ennuste −12,0\u00a0°C · 0,4\u00a0mm/h räntää');
  const empty = L.mainChart(Object.assign({}, p, { chart: { start: NOW - 86400, end: NOW + 86400, measured: [], past: [], forecast: [], rain: [] } }), 400);
  assert.match(empty.svg, /Ei vielä dataa/);
});

test('history: ticks, rain scale, daily band and values', () => {
  const L = lq();
  const ticks = (a, b) => JSON.parse(JSON.stringify(L.historyTicks(a, b))).map((k) => k[1]);
  const start = Date.UTC(2026, 11, 3, 22) / 1000; // 4.12. 00.00
  assert.deepEqual(ticks(start, start + 86400), ['00', '06', '12', '18', '00']);
  assert.deepEqual(ticks(start, start + 7 * 86400), ['pe 4.12.', 'la 5.12.', 'su 6.12.', 'ma 7.12.', 'ti 8.12.', 'ke 9.12.', 'to 10.12.', 'pe 11.12.']);
  assert.deepEqual(JSON.parse(JSON.stringify(L.historyTicks(start, start + 2 * 86400 + 1, true))).map((k) => k[1]), ['pe', 'la', 'su']);
  assert.deepEqual(ticks(start, start + 30 * 86400), ['7.12.', '14.12.', '21.12.', '28.12.']);
  const year = ticks(Date.UTC(2025, 11, 10, 22) / 1000, start);
  assert.equal(year.length, 12);
  assert.equal(year[0], 'tammi');
  assert.ok(year.includes('huhti')); // summer time changes do not shift the days
  assert.equal(L.rainTop(1.2, false), 2);
  assert.equal(L.rainTop(3.1, false), 5);
  assert.equal(L.rainTop(8, true), 10);
  assert.equal(L.rainTop(14, true), 20);
  assert.equal(L.isoDay(NOW), '2026-12-10');
  assert.deepEqual(JSON.parse(JSON.stringify(L.quickRange(NOW, 30))), { from: '2026-11-11', to: '2026-12-10' });

  const h = tabletData().history;
  let c = L.historyChart(h, 600, 220);
  assert.ok(!/NaN|undefined/.test(c.svg));
  assert.match(c.svg, />mm\/h</);
  assert.ok(!c.svg.includes('fill-opacity="0.22"'));
  assert.equal(L.historyAt(h, NOW - 3600 + 1000), 'to 10.12. klo 21.00: −12,0\u00a0°C · sade 0,7\u00a0mm');
  const daily = { from: '2026-11-11', to: '2026-12-10', start: Date.UTC(2026, 10, 10, 22) / 1000, end: NOW, daily: true, bucket: 86400,
    points: [[Date.UTC(2026, 11, 8, 10) / 1000, -7, -10, -4], [Date.UTC(2026, 11, 9, 10) / 1000, -12, -15, -9]],
    rain: [[Date.UTC(2026, 11, 8, 22) / 1000, Date.UTC(2026, 11, 9, 22) / 1000, 2.2]] };
  c = L.historyChart(daily, 600, 220);
  assert.match(c.svg, /fill-opacity="0.22"/);
  assert.match(c.svg, />mm\/vrk</);
  assert.equal(L.historyAt(daily, Date.UTC(2026, 11, 9, 12) / 1000), 'ke 9.12.: keskiarvo −12,0°, alin −15,0°, ylin −9,0° · sade 2,2\u00a0mm');
  assert.equal(L.rangeLabel(daily), '11.11.–10.12.2026');
  assert.equal(L.rangeLabel({ from: '2025-12-11', to: '2026-12-10' }), '11.12.2025–10.12.2026');
  const none = L.historyChart(Object.assign({}, daily, { points: [], rain: [] }), 400);
  assert.match(none.svg, /Ei mittauksia tältä ajalta/);
});

test('the page has the feedback form outside the re-rendered part', () => {
  const html = require('fs').readFileSync(require('path').join(__dirname, '..', 'Page.html'), 'utf8');
  const app = html.indexOf('<main id="app">'), box = html.indexOf('id="fb-box"');
  assert.ok(app > 0 && box > app);
  assert.match(html, /maxlength="2000"/);
  assert.match(html, /\.palaute\(key, text\)/);
  assert.match(html, /var SHOW_FEEDBACK = false;/); // hidden on the page for now
});
