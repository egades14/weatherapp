'use strict';
// Renders the page with sample data, as doGet does, plus a stand-in for google.script.run, so it can
// be opened in a browser without Google: node web/test/preview.js preview.html [tabletti]
// With "tabletti" the page shows the tablet's share (panel, warnings, history) instead of the recorder.

const fs = require('node:fs');
const { load, post } = require('./env');

const NOW = Date.UTC(2026, 11, 10, 20, 0, 0) / 1000; // 10.12.2026 22.00 Finnish time
const OUT = 'C2:3A:1B:00:11:22';
const IN = 'D1:00:00:00:00:02';
const REC = 'c'.repeat(32);
const VIEW = 'b'.repeat(32);

const env = load({
  props: {
    FOLDER_ID: 'root-id', RECORDER_KEY: REC, VIEW_KEY: VIEW,
    TAGS: JSON.stringify({ [OUT]: 'Ulkona', [IN]: 'Sisällä' }),
  },
  now: NOW,
});

// Eight days of minute readings with a daily rhythm, a cold front and a two-hour gap
let seed = 7;
const noise = () => ((seed = (seed * 16807) % 2147483647) / 2147483647 - 0.5) * 0.3;
const rows = [];
for (let t = NOW - 8 * 86400; t <= NOW - 60; t += 60) {
  if (t > NOW - 30 * 3600 && t < NOW - 28 * 3600) continue;
  const daily = Math.sin(((t / 3600 + 2) % 24) / 24 * 2 * Math.PI - Math.PI / 2);
  const trend = -6 - 8 * Math.max(0, Math.min(1, (t - (NOW - 3 * 86400)) / 86400));
  const out = Math.round((trend + 3 * daily + noise()) * 100) / 100;
  rows.push([t, OUT, out, 86 + 6 * daily, 1004 - (t - NOW) / 86400, 2.98, -78]);
  rows.push([t, IN, Math.round((21 + 0.4 * daily + noise()) * 100) / 100, 31, 1004, 2.41, -61]);
}
for (let i = 0; i < rows.length; i += 1000) post(env.gs, { key: REC, action: 'readings', format: 1, fw: 'fw-1', rows: rows.slice(i, i + 1000) });

const symbols = ['partlycloudy_night', 'cloudy', 'lightsnow', 'snow', 'heavysnow', 'snowshowers_night', 'fair_night',
  'clearsky_night', 'clearsky_polartwilight', 'fair_polartwilight', 'partlycloudy_polartwilight', 'cloudy',
  'lightsleet', 'fog', 'lightsnowshowers_polartwilight', 'cloudy'];
const hours = [];
for (let i = -1; i < 48; i++) {
  const t = NOW + i * 3600;
  const s = symbols[Math.floor((i + 1) / 3) % symbols.length];
  hours.push([t, Math.round(-13 + 4 * Math.sin(i / 7) - i * 0.05), s, /snow|sleet/.test(s) ? Math.round((0.2 + (i % 4) * 0.3) * 10) / 10 : 0]);
}
post(env.gs, {
  key: REC, action: 'readings', format: 1, fw: 'fw-1', rows: [],
  status: { uptime: 93780, reset: 'poweron', rssi: -64, heap: 151000, queue: 0, dropped: 0, rejected: 0, tags: 2, fc: 'ok', err: '' },
  forecast: { fetched: NOW - 1800, hours },
});

const TABLET = process.argv[3] === 'tabletti';
if (TABLET) {
  const KEY = 'tablettiavain-1234';
  const ULKO = '00:00:00:00:00:01';
  env.props.KEY = KEY;
  const share = (x) => post(env.gs, Object.assign({ key: KEY, action: 'share', format: 1, build: 141, names: { [ULKO]: 'Ulkona' } }, x));
  const out = rows.filter((r) => r[1] === OUT && r[0] > NOW - 10 * 86400).map((r) => [r[0], ULKO, r[2], r[3], r[4], null, null]);
  for (let i = 0; i < out.length; i += 1000) share({ rows: out.slice(i, i + 1000) });
  // Hourly history for 400 days: seasons, a daily rhythm and some rain
  const hrs = [];
  for (let t = Math.floor((NOW - 400 * 86400) / 3600) * 3600; t + 3600 <= NOW; t += 3600) {
    const season = -12 * Math.cos(((t / 86400 + 20) % 365) / 365 * 2 * Math.PI) + 3;
    const avg = Math.round((season + 3 * Math.sin(((t / 3600 + 2) % 24) / 24 * 2 * Math.PI - Math.PI / 2) + noise() * 6) * 100) / 100;
    const rain = (Math.floor(t / 3600) * 7919) % 97 < 6 ? Math.round(((Math.floor(t / 3600) * 31) % 23) / 10 * 100) / 100 : null;
    hrs.push([t, avg, Math.round((avg - 0.4) * 100) / 100, Math.round((avg + 0.4) * 100) / 100, rain]);
  }
  for (let i = 0; i < hrs.length; i += 800) share({ rows: [], hours: hrs.slice(i, i + 800) });
  const measured = out.filter((r) => r[0] > NOW - 86400).filter((r, i) => i % 5 === 0).map((r) => [r[0], r[2]]);
  const past = [];
  for (let t = Math.ceil((NOW - 86400) / 3600) * 3600; t < NOW; t += 3600) past.push([t, Math.round((-9 - 5 * (t - NOW + 86400) / 86400) * 10) / 10]);
  share({
    rows: [],
    panel: {
      t: NOW,
      night: { label: 'Viime yö alin', temp: -16.4, t: NOW - 50000 }, nightFc: { temp: -19, t: NOW + 7 * 3600 },
      dayMax: { temp: -11.2, t: NOW - 25000 }, fcNow: -14.1, precipNow: { text: '0,4 mm/h lunta', wet: true },
      precipText: 'Lunta nyt, päättyy noin klo 23.40',
      chart: {
        start: NOW - 86400, end: NOW + 86400, measured, past,
        forecast: hours.map((h) => [h[0], h[1], h[3], /sleet/.test(h[2]) ? 'sleet' : 'snow']),
        rain: [[NOW - 3 * 3600, 0.2], [NOW - 2 * 3600, 0.6], [NOW - 3600, 0.4], [NOW, 0.3]],
      },
      warnings: [
        { event: 'Liukkausvaroitus', level: 'yellow', onset: NOW - 3600, expires: NOW + 86400 },
        { event: 'Tuulivaroitus', level: 'orange', onset: NOW + 9 * 3600, expires: NOW + 30 * 3600 },
      ],
    },
  });
}

const data = TABLET
  ? { 7: env.gs.pageData(VIEW, 1), 30: env.gs.pageData(VIEW, 1, '2026-11-11', '2026-12-10'), 365: env.gs.pageData(VIEW, 1, '2025-12-11', '2026-12-10') }
  : { 1: env.gs.pageData(VIEW, 1), 7: env.gs.pageData(VIEW, 7) };
const stub = '<script>(function () {\n' +
  '  var DATA = ' + JSON.stringify(data) + ';\n' +
  '  function runner(ok) {\n' +
  '    return {\n' +
  '      withSuccessHandler: function (f) { return runner(f); },\n' +
  '      withFailureHandler: function () { return this; },\n' +
  '      palaute: function () { setTimeout(function () { ok({ ok: true }); }, 50); },\n' +
  '      pageData: function (k, d, a) {\n' +
  '        var n = a === "2026-11-11" ? 30 : a === "2025-12-11" ? 365 : a ? 7 : d;\n' +
  '        setTimeout(function () { ok(DATA[n]); }, 50);\n' +
  '      }\n' +
  '    };\n' +
  '  }\n' +
  '  window.google = { script: { run: runner(function () {}) } };\n' +
  '})();</script>\n';
const html = env.gs.doGet({ parameter: { k: VIEW } }).getContent()
  .replace('<meta charset="utf-8">', '<meta charset="utf-8">\n<meta name="viewport" content="width=device-width, initial-scale=1">')
  .replace('<script>\nvar BOOT', stub + '<script>\nvar BOOT');
fs.writeFileSync(process.argv[2] || 'preview.html', html);
console.log('Kirjoitettu ' + (process.argv[2] || 'preview.html'));
