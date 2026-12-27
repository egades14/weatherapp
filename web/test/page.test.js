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
    forecast: { fetched: NOW - 1800, received: NOW - 1700, hours: [[NOW - 3600, -11, 'cloudy', 0], [NOW, -12, 'lightsnow', 0.4], [NOW + 3600, -13, 'clearsky_night', 0]] },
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

test('every MET symbol code gets an icon and a Finnish description', () => {
  const L = lq();
  const withVariants = ['clearsky', 'fair', 'partlycloudy', 'rainshowers', 'rainshowersandthunder', 'sleetshowers',
    'snowshowers', 'sleetshowersandthunder', 'snowshowersandthunder', 'lightrainshowersandthunder',
    'heavyrainshowersandthunder', 'lightssleetshowersandthunder', 'heavysleetshowersandthunder',
    'lightssnowshowersandthunder', 'heavysnowshowersandthunder', 'lightrainshowers', 'heavyrainshowers',
    'lightsleetshowers', 'heavysleetshowers', 'lightsnowshowers', 'heavysnowshowers'];
  const plain = ['cloudy', 'rain', 'heavyrain', 'heavyrainandthunder', 'sleet', 'snow', 'snowandthunder', 'fog',
    'rainandthunder', 'sleetandthunder', 'lightrainandthunder', 'lightsleetandthunder', 'heavysleetandthunder',
    'lightsnowandthunder', 'heavysnowandthunder', 'lightrain', 'lightsleet', 'heavysleet', 'lightsnow', 'heavysnow'];
  const codes = plain.slice();
  withVariants.forEach((c) => ['day', 'night', 'polartwilight'].forEach((v) => codes.push(c + '_' + v)));
  for (const code of codes) {
    const d = L.describe(code);
    assert.ok(d, code);
    assert.ok(d.text && !/undefined/.test(d.text), code);
    const svg = L.icon(code, 36);
    assert.match(svg, /^<svg viewBox="0 0 48 48" width="36" height="36" role="img"/, code);
    assert.ok(!/NaN|undefined/.test(svg), code);
  }
  assert.equal(L.describe('lightssnowshowersandthunder_night').text, 'heikkoja lumikuuroja, ukkosta');
  assert.equal(L.describe('heavysleet').text, 'voimakasta räntää');
  assert.equal(L.describe('fair_day').text, 'enimmäkseen selkeää');
  assert.equal(L.describe('clearsky_night').variant, 'night');
  assert.equal(L.describe(''), null);
  assert.equal(L.describe('Pilvi-1'), null);
  assert.equal(L.icon('tuntematon', 36), '');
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

test('page sections: warnings, forecast window and status', () => {
  const L = lq();
  const d = sample();
  let html = L.page(d, L.sensors(d), NOW, '');
  assert.ok(!/class="warn"/.test(html));
  assert.match(html, /Ulkona/);
  assert.match(html, /−12,4 °C/);
  assert.match(html, /MET Norway, haettu klo 21\.30/);
  assert.equal((html.match(/class="hour"/g) || []).length, 2); // the past hour is left out
  assert.match(html, /paristo 2,20 V, vaihda paristo/); // 2,2 V indoors is low
  assert.match(html, /Anturit saa nimettyä/);
  assert.match(html, /aria-pressed="true">24 h/);
  assert.equal((html.match(/class="chart" data-i=/g) || []).length, 2); // a chart per sensor
  assert.match(html, /alin \u221215,2° klo 21\.00 · ylin \u22125,1° klo 10\.53/);
  const week = sample({ days: 7 });
  assert.match(L.extremesText(week, OUT), /^alin \u221215,2° to 10\.12\. · ylin \u22125,1° to 10\.12\.$/);
  assert.ok(!/NaN|undefined/.test(html));

  const stale = sample({ now: NOW + 3 * 3600 });
  html = L.page(stale, L.sensors(stale), NOW, '');
  assert.match(html, /Uusin lukema on 3 t 1 min sitten/);
  assert.ok(!/Ennuste<\/h2>/.test(html) || /haettu/.test(html));
  const old = sample({ now: NOW + 7 * 3600 });
  assert.equal(L.forecastHours(old).length, 0); // older than six hours: hidden
  assert.ok(!/<h2>Ennuste<\/h2>/.test(L.page(old, L.sensors(old), NOW, '')));

  const none = sample({ latest: {}, series: {}, status: null, forecast: null });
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
});

test('tablet source: status title, periods, daily chart and no battery line without voltage', () => {
  const L = lq();
  const data = sample({
    source: 'tabletti', dailyAvailable: true, status: { received: NOW - 120, build: 137 },
    latest: { [OUT]: { t: NOW - 60, temp: -12.36, hum: 85.2, pres: 1003.1, volt: null, rssi: null } },
  });
  const list = L.sensors(data);
  let html = L.page(data, list, NOW, '');
  assert.ok(html.includes('<h2>Tabletti</h2>'));
  assert.ok(html.includes('build 137'));
  assert.ok(html.includes('data-days="365"'));
  assert.ok(!html.includes('vaihda paristo'));
  // 30 days from the summary
  const month = sample({
    source: 'tabletti', dailyAvailable: true, days: 30, step: 86400, series: {},
    daily: [['2026-12-08', -10, -4, -7], ['2026-12-09', -15, -9, -12]],
  });
  html = L.page(month, L.sensors(month), NOW, '');
  assert.ok(html.includes('data-daily="1"'));
  assert.ok(html.includes('alin −15,0° 9.12. · ylin −4,0° 8.12.'));
  const c = L.dailyChart(month, 600, 180);
  assert.match(c.svg, /fill-opacity="0.22"/);
  assert.equal(L.dayAt(month, Date.UTC(2026, 11, 9, 11) / 1000), 'ke 9.12.: alin −15,0°, ylin −9,0°, keskiarvo −12,0°');
  // Nothing shared
  html = L.page({ version: 'web-4', now: NOW, days: 1, source: null, shareOff: true }, [], NOW, '');
  assert.ok(html.includes('Tabletin tietoja ei jaeta tällä hetkellä.'));
  // The recorder has only 24 h and 7 days
  assert.ok(!L.page(sample(), L.sensors(sample()), NOW, '').includes('data-days="30"'));
});
