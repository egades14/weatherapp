'use strict';
// Tests for web/Code.gs: run with `node --test web/test/` (no packages needed).

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { load, plain, post, ROOT, WEB } = require('./env');

const KEY = 'tablettiavain-1234';
const REC = 'c'.repeat(32);
const VIEW = 'b'.repeat(32);
const NOW = Date.UTC(2026, 11, 10, 20, 0, 0) / 1000; // 10.12.2026 22.00 Finnish time
const OUT = 'C2:3A:1B:00:11:22';
const IN = 'D1:00:00:00:00:02';
const PROPS = { FOLDER_ID: 'root-id', KEY, RECORDER_KEY: REC, VIEW_KEY: VIEW };
const utc = (s) => Date.parse(s) / 1000;

function row(t, mac = OUT, temp = -12.35) {
  return [t, mac, temp, 85.2, 1003.12, 2.977, -78];
}

function readings(rows, extra = {}) {
  return Object.assign({
    key: REC, action: 'readings', format: 1, fw: 'fw-3',
    status: { uptime: 100, reset: 'poweron', rssi: -60, queue: 0 },
    rows,
  }, extra);
}

test('limits match the shared vectors and the CSV header matches the tablet', () => {
  const { gs } = load();
  const shared = JSON.parse(fs.readFileSync(path.join(ROOT, 'shared/ruuvi-vectors.json'), 'utf8')).limits;
  const names = Object.keys(shared).filter((k) => k !== 'description').sort();
  assert.deepEqual(Object.keys(plain(gs.LIMITS)).sort(), names);
  for (const k of names) assert.equal(gs.LIMITS[k], shared[k], k);
  const backup = fs.readFileSync(path.join(ROOT, 'app/src/main/java/fi/lounassaa/app/Backup.kt'), 'utf8');
  // The tablet adds the role (ulko/sisä) as an extra last column
  assert.ok(backup.includes('StringBuilder("' + gs.CSV_HEADER + ';rooli\\n")'), 'Backup.kt uses the same header');
});

test('only the intended functions are callable from the page', () => {
  const { gs } = load();
  const services = ['console', 'PropertiesService', 'DriveApp', 'LockService', 'ContentService', 'HtmlService', 'Utilities'];
  const open = Object.keys(gs)
    .filter((k) => typeof gs[k] === 'function' && !k.endsWith('_') && !services.includes(k))
    .sort();
  assert.deepEqual(open, ['doGet', 'doPost', 'luoAvaimet', 'pageData', 'palaute', 'tarkistaAsetukset']);
});

test('Finnish time, summer time changes and day boundaries', () => {
  const { gs } = load();
  assert.equal(gs.formatLocal_(utc('2026-12-10T20:00:00Z')), '2026-12-10T22:00:00+02:00');
  assert.equal(gs.formatLocal_(utc('2026-07-01T12:00:00Z')), '2026-07-01T15:00:00+03:00');
  // Spring: the clock jumps from 03.00 to 04.00 at 01.00 UTC on 29.3.2026
  assert.equal(gs.formatLocal_(utc('2026-03-29T00:59:59Z')), '2026-03-29T02:59:59+02:00');
  assert.equal(gs.formatLocal_(utc('2026-03-29T01:00:00Z')), '2026-03-29T04:00:00+03:00');
  // Autumn: 03.30 happens twice on 25.10.2026 and both stay distinct
  const first = gs.formatLocal_(utc('2026-10-25T00:30:00Z'));
  const second = gs.formatLocal_(utc('2026-10-25T01:30:00Z'));
  assert.equal(first, '2026-10-25T03:30:00+03:00');
  assert.equal(second, '2026-10-25T03:30:00+02:00');
  assert.equal(Date.parse(first) / 1000, utc('2026-10-25T00:30:00Z'));
  assert.equal(Date.parse(second) / 1000, utc('2026-10-25T01:30:00Z'));
  // Days change at Finnish midnight
  assert.equal(gs.localDay_(utc('2026-12-09T21:59:59Z')), '2026-12-09');
  assert.equal(gs.localDay_(utc('2026-12-09T22:00:00Z')), '2026-12-10');
  assert.equal(gs.localDay_(utc('2026-07-01T20:59:59Z')), '2026-07-01');
  assert.equal(gs.localDay_(utc('2026-07-01T21:00:00Z')), '2026-07-02');
  assert.equal(gs.dayStart_('2026-12-10'), utc('2026-12-09T22:00:00Z'));
  assert.equal(gs.dayStart_('2026-07-02'), utc('2026-07-01T21:00:00Z'));
  assert.equal(gs.dayStart_('2026-03-29'), utc('2026-03-28T22:00:00Z'));
  assert.equal(gs.dayStart_('2026-03-30'), utc('2026-03-29T21:00:00Z'));
  assert.equal(gs.dayStart_('2026-10-26'), utc('2026-10-25T22:00:00Z'));
});

test('rows are validated', () => {
  const { gs } = load();
  const r = plain(gs.checkRows_([
    row(NOW - 60),
    [NOW - 60, 'c2:3a:1b:00:11:23', -12, 85, 1003, 2.9, null], // lower case MAC, no signal strength
    row(NOW - 32 * 86400), // too old
    row(NOW + 3600), // in the future
    [NOW, 'C2-3A', 1, 50, 1000, 3, -70],
    [NOW, OUT, 70, 50, 1000, 3, -70], // too warm
    [NOW, OUT, 20, 50, 1000, 1.2, -70], // battery voltage impossible
    [NOW, OUT, 20, 50, 1000, 3, 50], // signal strength impossible
    [NOW, OUT, 20, 50, 1000, 3], // too short
    [NOW + 0.5, OUT, 20, 50, 1000, 3, -70], // time not whole seconds
    'x',
  ], NOW));
  assert.equal(r.valid.length, 2);
  assert.equal(r.valid[1].mac, 'C2:3A:1B:00:11:23');
  assert.equal(r.valid[1].rssi, null);
  assert.equal(r.outOfRange, 2);
  assert.equal(r.invalid, 7);
});

test('readings go to Finnish day files, sorted and without duplicates', () => {
  const env = load({ props: PROPS, now: NOW });
  const t0 = utc('2026-12-09T21:58:00Z'); // 9.12. 23.58 Finnish time
  const rows = [row(t0 + 120), row(t0), row(t0 + 60), row(t0 + 60, IN, 21.5), row(t0 + 60)];
  let res = post(env.gs, readings(rows));
  assert.deepEqual(res, { ok: true, stored: 4, skipped: 1, version: 'web-10' });

  const folder = env.root.folder('tallentaja');
  assert.deepEqual(folder.file('mittaukset-2026-12-09.csv').content.split('\n'), [
    'aika;anturi;lampotila;kosteus;paine;jannite;rssi',
    '2026-12-09T23:58:00+02:00;C2:3A:1B:00:11:22;-12.35;85.20;1003.12;2.98;-78',
    '2026-12-09T23:59:00+02:00;C2:3A:1B:00:11:22;-12.35;85.20;1003.12;2.98;-78',
    '2026-12-09T23:59:00+02:00;D1:00:00:00:00:02;21.50;85.20;1003.12;2.98;-78',
    '',
  ]);
  const day10 = folder.file('mittaukset-2026-12-10.csv');
  assert.equal(day10.content.split('\n')[1], '2026-12-10T00:00:00+02:00;C2:3A:1B:00:11:22;-12.35;85.20;1003.12;2.98;-78');

  // The recorder repeats a batch it did not get an answer to: nothing is written twice
  res = post(env.gs, readings(rows));
  assert.equal(res.stored, 0);
  assert.equal(res.skipped, 5);
  assert.equal(day10.writes, 0);
  assert.equal(folder.files.length, 2);
});

test('day files keep lines they do not understand', () => {
  const { gs } = load();
  const old = 'aika;anturi;lampotila;kosteus;paine;jannite;rssi\nkäsin lisätty rivi\n' +
    '2026-12-10T10:00:00+02:00;C2:3A:1B:00:11:22;1.00;50.00;1000.00;3.00;-70\n';
  const merged = plain(gs.mergeCsv_(old, gs.checkRows_([row(utc('2026-12-10T07:59:00Z'))], NOW).valid));
  assert.equal(merged.added, 1);
  assert.deepEqual(merged.content.trim().split('\n').slice(1), [
    'käsin lisätty rivi',
    '2026-12-10T09:59:00+02:00;C2:3A:1B:00:11:22;-12.35;85.20;1003.12;2.98;-78',
    '2026-12-10T10:00:00+02:00;C2:3A:1B:00:11:22;1.00;50.00;1000.00;3.00;-70',
  ]);
});

test('status, latest values and forecast are kept', () => {
  const env = load({ props: PROPS, now: NOW });
  const forecast = {
    fetched: NOW - 600,
    hours: [[NOW + 3600, -13.1, 'clearsky_night', 0], [NOW, -12.9, 'fair_night', 0.2],
      [NOW + 7200, 99, 'cloudy', 0], [NOW + 7200, 1, 'Pilvistä', 0]],
  };
  post(env.gs, readings([row(NOW - 120, OUT, -12), row(NOW - 60, OUT, -11.5)], { forecast }));
  const st = JSON.parse(env.props.RECORDER_STATUS);
  assert.equal(st.received, NOW);
  assert.equal(st.fw, 'fw-3');
  assert.equal(st.status.reset, 'poweron');
  assert.equal(st.stored, 2);
  assert.equal(JSON.parse(env.props.LATEST)[OUT].temp, -11.5);
  const f = JSON.parse(env.props.FORECAST);
  assert.deepEqual(f.hours, [[NOW, -12.9, 'fair_night', 0.2], [NOW + 3600, -13.1, 'clearsky_night', 0]]);
  assert.equal(f.received, NOW);

  // An older row arriving late does not replace the latest value; a heartbeat updates the status
  post(env.gs, readings([row(NOW - 3600, OUT, 5)], { status: { uptime: 400, odd: { x: 1 }, 'bad-key': 1 } }));
  assert.equal(JSON.parse(env.props.LATEST)[OUT].temp, -11.5);
  const later = load({ props: Object.assign({}, env.props), now: NOW + 300 });
  assert.equal(post(later.gs, readings([])).stored, 0);
  const st2 = JSON.parse(later.props.RECORDER_STATUS);
  assert.equal(st2.received, NOW + 300);
  assert.deepEqual(st2.status, { uptime: 100, reset: 'poweron', rssi: -60, queue: 0 });
  // An unusable forecast is reported and the old one kept
  assert.equal(post(later.gs, readings([], { forecast: { fetched: 1, hours: [] } })).forecast, 'hylätty');
  assert.equal(JSON.parse(later.props.FORECAST).fetched, NOW - 600);
});

test('wrong key, unknown format, missing key and a busy lock are refused without writing', () => {
  const env = load({ props: PROPS, now: NOW });
  assert.equal(post(env.gs, readings([row(NOW)], { key: VIEW })).error, 'väärä avain');
  assert.equal(post(env.gs, readings([row(NOW)], { key: KEY })).error, 'väärä avain');
  assert.equal(post(env.gs, readings([row(NOW)], { key: REC.slice(1) })).error, 'väärä avain');
  assert.match(post(env.gs, readings([row(NOW)], { format: 2 })).error, /datamuoto/);
  assert.match(post(env.gs, readings('x')).error, /rivilista/);
  assert.equal(env.root.folder('tallentaja'), undefined);
  assert.equal(env.props.RECORDER_STATUS, undefined);

  const busy = load({ props: PROPS, now: NOW, lockFree: false });
  assert.equal(post(busy.gs, readings([row(NOW)])).ok, false);
  const noKey = load({ props: { FOLDER_ID: 'root-id', RECORDER_KEY: 'lyhyt' }, now: NOW });
  assert.match(post(noKey.gs, readings([row(NOW)], { key: 'lyhyt' })).error, /luoAvaimet/);
  const bad = JSON.parse(env.gs.doPost({ postData: { contents: '{' } }).getContent());
  assert.deepEqual(bad, { ok: false, error: 'kelvoton JSON', version: 'web-10' });
});

test('tablet backups work as before', () => {
  const env = load({ props: PROPS, now: NOW });
  const backup = (x) => post(env.gs, Object.assign({ key: KEY, device: 'tabletti' }, x));
  assert.equal(backup({ name: 'mittaukset-2026-12-09.csv', content: 'a' }).created, true);
  assert.equal(backup({ name: 'mittaukset-2026-12-09.csv', content: 'b' }).kept, true);
  assert.equal(env.root.folder('tabletti').file('mittaukset-2026-12-09.csv').content, 'a');
  assert.equal(backup({ name: 'tila.json', content: '{}' }).created, true);
  assert.equal(backup({ name: 'tila.json', content: '{"x":1}', replace: true }).replaced, true);
  assert.equal(env.root.folder('tabletti').file('tila.json').content, '{"x":1}');
  assert.equal(env.root.folder('tabletti').file('tila.json').mime, 'application/json');
  assert.equal(backup({ name: '../x', content: '' }).error, 'kelvoton nimi');
  assert.equal(post(env.gs, { key: REC, name: 'x.csv', content: '' }).error, 'väärä avain');
  // A short tablet key chosen by hand earlier keeps working
  const short = load({ props: { FOLDER_ID: 'root-id', KEY: 'lyhyt' } });
  assert.equal(post(short.gs, { key: 'lyhyt', name: 'a.csv', content: '' }).ok, true);
  assert.ok(short.root.folder('sääasema').file('a.csv')); // without a device name: the station's default folder
});

test('page data: averages, extremes, names, forecast window and the 7-day view', () => {
  const env = load({ props: Object.assign({ TAGS: JSON.stringify({ [OUT]: 'Ulkona' }) }, PROPS), now: NOW });
  const rows = [];
  for (let t = NOW - 8 * 86400; t <= NOW; t += 60) {
    rows.push(row(t, OUT, Math.round((-10 + 5 * Math.sin(t / 7200)) * 100) / 100));
    rows.push(row(t, IN, 21));
  }
  for (let i = 0; i < rows.length; i += 1000) assert.equal(post(env.gs, readings(rows.slice(i, i + 1000))).ok, true);
  const hours = [];
  for (let t = NOW - 7200; t < NOW + 72 * 3600; t += 3600) hours.push([t, -10, 'cloudy', 0]);
  post(env.gs, readings([], { forecast: { fetched: NOW, hours: hours.slice(0, 72) } }));

  const day = plain(env.gs.pageData(VIEW, 1));
  assert.equal(day.version, 'web-10');
  assert.equal(day.step, 300);
  assert.equal(day.series[OUT].length, 289); // buckets 0..288: the row at exactly now starts a new one
  assert.ok(day.series[IN].every((p) => p[1] === 21));
  assert.equal(day.series[IN][0][0], NOW - 86400 + 150);
  assert.ok(day.extremes[OUT].min[1] <= -14.9 && day.extremes[OUT].max[1] >= -5.1);
  assert.equal(day.names[OUT], 'Ulkona');
  assert.equal(day.latest[OUT].t, NOW);
  assert.equal(day.status.received, NOW);
  assert.equal(day.forecast, undefined); // the forecast card is gone (web-6)
  assert.equal(day.panel, null);

  const week = plain(env.gs.pageData(VIEW, 7));
  assert.equal(week.step, 1800);
  assert.equal(week.series[OUT].length, 337);
  assert.equal(plain(env.gs.pageData(VIEW, 99)).days, 1);
  assert.equal(plain(env.gs.pageData(VIEW, 30)).days, 1);
  assert.throws(() => env.gs.pageData('x', 1), /väärä avain/);
  assert.throws(() => env.gs.pageData(REC, 1), /väärä avain/);
});

test('the page needs the view key and embeds its data safely', () => {
  const tricky = '</script><b>$& "x"\u2028';
  const env = load({ props: Object.assign({ TAGS: JSON.stringify({ [OUT]: tricky }) }, PROPS), now: NOW });
  assert.equal(env.gs.doGet({ parameter: {} }).getContent(), '');
  assert.equal(env.gs.doGet({ parameter: { k: REC } }).getContent(), '');
  assert.equal(env.gs.doGet(undefined).getContent(), '');
  const page = env.gs.doGet({ parameter: { k: VIEW } });
  const html = page.getContent();
  assert.ok(!html.includes('<?!= boot ?>'));
  assert.ok(!html.includes('</script><b>'));
  const boot = JSON.parse(html.match(/var BOOT = (.*);\n/)[1]);
  assert.equal(boot.key, VIEW);
  assert.equal(boot.data.names[OUT], tricky);
  assert.equal(boot.data.days, 1);
  assert.equal(page.title, 'Sääasema');
  assert.equal(page.meta.viewport, 'width=device-width, initial-scale=1');
  assert.equal(JSON.parse(env.gs.doGet({ parameter: { k: VIEW, d: '7' } }).getContent().match(/var BOOT = (.*);\n/)[1]).data.days, 7);
});

test('luoAvaimet creates missing keys once and tarkistaAsetukset reports the setup', () => {
  const env = load({ props: { FOLDER_ID: 'root-id', KEY } });
  assert.equal(env.gs.luoAvaimet(), undefined);
  const rec = env.props.RECORDER_KEY;
  const view = env.props.VIEW_KEY;
  assert.match(rec, /^[0-9a-f]{32}$/);
  assert.match(view, /^[0-9a-f]{32}$/);
  assert.notEqual(rec, view);
  env.gs.luoAvaimet();
  assert.equal(env.props.RECORDER_KEY, rec);
  assert.ok(env.logs.join('\n').includes(view));

  env.logs.length = 0;
  assert.equal(env.gs.tarkistaAsetukset(), undefined);
  const log = env.logs.join('\n');
  assert.match(log, /Tallentajan alikansio: tallentaja/);
  assert.match(log, /RECORDER_KEY: asetettu/);
  assert.match(log, /viimeisin yhteys: ei vielä/);
  assert.ok(env.root.folder('tallentaja'));

  const broken = load({ props: {} });
  broken.gs.tarkistaAsetukset();
  assert.match(broken.logs.join('\n'), /VIRHE: FOLDER_ID/);
});

test('Apps Script project files are the ones clasp pushes', () => {
  const manifest = JSON.parse(fs.readFileSync(path.join(WEB, 'appsscript.json'), 'utf8'));
  assert.equal(manifest.runtimeVersion, 'V8');
  assert.deepEqual(manifest.webapp, { executeAs: 'USER_DEPLOYING', access: 'ANYONE_ANONYMOUS' });
  const ignore = fs.readFileSync(path.join(WEB, '.claspignore'), 'utf8').trim().split('\n');
  assert.deepEqual(ignore, ['**/**', '!Code.gs', '!Page.html', '!appsscript.json']);
  assert.ok(fs.readFileSync(path.join(WEB, 'Page.html'), 'utf8').includes('var BOOT = <?!= boot ?>;\n'));
});

// ---------- tablet's share (web-4) ----------

const ULKO = '00:00:00:00:00:01';
const SISA = '00:00:00:00:00:02';

function share(extra = {}) {
  return Object.assign({
    key: KEY, action: 'share', format: 1, build: 137,
    names: { [ULKO]: 'Ulkona', [SISA]: 'Sisällä' },
    rows: [
      [NOW - 120, ULKO, -12.5, 85, 1003, 2.9, -70],
      [NOW - 60, ULKO, -12.4, 85, 1003, null, null], // from the sensor's memory: no voltage
      [NOW - 60, SISA, 21.2, 30, 1003, 3.0, -55],
    ],
  }, extra);
}

test('the tablet shares rows, names and summary; the page shows them', () => {
  const env = load({ props: { FOLDER_ID: 'root-id', KEY }, now: NOW });
  const res = post(env.gs, share({
    summary: [['2026-12-09', -15, -9, -12], ['2026-12-08', -10, -4, -7]],
  }));
  assert.equal(res.ok, true);
  assert.equal(res.stored, 3);
  // No VIEW_KEY yet: the share creates it and tells the tablet
  assert.match(res.view, /^[0-9a-f]{32}$/);
  assert.equal(env.props.VIEW_KEY, res.view);
  const folder = env.root.folder('sivu-tabletti');
  assert.ok(folder.file('mittaukset-2026-12-10.csv').content.includes(';-12.40;85.00;1003.00;;'));
  assert.equal(folder.file('yhteenveto.csv').content,
    'paiva;alin;ylin;keskiarvo\n2026-12-08;-10.00;-4.00;-7.00\n2026-12-09;-15.00;-9.00;-12.00\n');
  // The summary is replaced whole
  post(env.gs, share({ rows: [], summary: [['2026-12-09', -15, -9, -12]] }));
  assert.equal(folder.file('yhteenveto.csv').content, 'paiva;alin;ylin;keskiarvo\n2026-12-09;-15.00;-9.00;-12.00\n');

  const day = plain(env.gs.pageData(res.view, 1));
  assert.equal(day.source, 'tabletti');
  assert.equal(day.names[ULKO], 'Ulkona');
  assert.equal(day.latest[ULKO].temp, -12.4);
  assert.equal(day.latest[ULKO].volt, null);
  assert.equal(day.status.build, 137);
  assert.deepEqual(day.series, {});
  // Default history: the last 7 days, readings from the day files (outdoor only)
  assert.equal(day.history.from, '2026-12-04');
  assert.equal(day.history.to, '2026-12-10');
  assert.equal(day.history.daily, false);
  assert.ok(day.history.points.length >= 1);
  assert.ok(day.history.points.every((p) => p[1] < 0));
  // Over two weeks per day; the summary fills days without hours
  const year = plain(env.gs.pageData(res.view, 1, '2025-12-11', '2026-12-10'));
  assert.equal(year.history.daily, true);
  assert.deepEqual(year.history.points, [[utc('2026-12-09T10:00:00Z'), -12, -15, -9]]);
});

function panel(extra = {}) {
  return Object.assign({
    t: NOW,
    nightHours: 'yö 22–07',
    night: { label: 'Viime yö alin', temp: -18.234, t: NOW - 50000 },
    nightFc: { temp: -20, t: NOW + 6 * 3600 },
    dayMax: { temp: -9.5, t: NOW - 20000 },
    fcNow: -12.2,
    precipNow: { text: '0,4 mm/h lunta', wet: true },
    precipText: 'Lunta nyt, päättyy noin klo 23.40',
    chart: {
      start: NOW - 86400, end: NOW + 86400,
      measured: [[NOW - 600, -12.5], [NOW - 300, -12.4], ['x', 1], [NOW, 999]],
      past: [[NOW - 3600, -12]],
      forecast: [[NOW, -12, 0.4, 'snow'], [NOW + 3600, -13, null, 'hail'], [NOW + 7200, -13, -1, 'rain']],
      rain: [[NOW - 3600, 0.3]],
    },
    warnings: [
      { event: 'Liukkausvaroitus', level: 'yellow', onset: NOW - 3600, expires: NOW + 86400, area: 'x' },
      { event: 'Outo', level: 'purple', onset: NOW, expires: NOW },
    ],
    place: 'ei kuulu sivulle',
  }, extra);
}

test('the panel and the hourly history reach the page, kept to known fields', () => {
  const env = load({ props: { FOLDER_ID: 'root-id', KEY, VIEW_KEY: VIEW }, now: NOW });
  const h0 = utc('2026-11-30T22:00:00Z'); // 1.12. 00.00 Finnish time
  const hours = [
    [h0 - 3600, -5, -6, -4, null],         // 30.11. 23.00: November's file
    [h0, -6, -7, -5, 0.5],
    [h0 + 3600, null, null, null, 1.5],    // rain only
    [h0 + 7200, -6, -5, -7, null],         // lowest above highest: dropped
    [h0 + 1800, -6, -7, -5, null],         // not an hour start: dropped
  ];
  const res = post(env.gs, share({ rows: [], panel: panel(), hours }));
  assert.equal(res.hours, 3);
  assert.equal(res.panel, true);
  const folder = env.root.folder('sivu-tabletti');
  assert.equal(folder.file('tunnit-2026-11.csv').content, 'tunti;keskiarvo;alin;ylin;sade\n2026-11-30T23:00:00+02:00;-5.00;-6.00;-4.00;\n');
  assert.equal(folder.file('tunnit-2026-12.csv').content,
    'tunti;keskiarvo;alin;ylin;sade\n2026-12-01T00:00:00+02:00;-6.00;-7.00;-5.00;0.50\n2026-12-01T01:00:00+02:00;;;;1.50\n');
  assert.equal(env.props.SHARE_HOURS_FIRST, '2026-11-30');
  // A later value replaces the hour's old one
  post(env.gs, share({ rows: [], hours: [[h0, -6.5, -7, -5, 0.7]] }));
  assert.ok(folder.file('tunnit-2026-12.csv').content.includes('2026-12-01T00:00:00+02:00;-6.50;-7.00;-5.00;0.70\n'));
  assert.equal(post(env.gs, share({ hours: new Array(801).fill([h0, 1, 1, 1, null]) })).error, 'kelvoton tuntilista');

  const d = plain(env.gs.pageData(VIEW, 1));
  const p = d.panel;
  assert.equal(p.received, NOW);
  assert.equal(p.place, undefined);
  assert.equal(p.night.temp, -18.23);
  assert.equal(p.nightHours, 'yö 22–07');
  assert.equal(plain(env.gs.pageData(VIEW, 1)).panel.nightHours, 'yö 22–07');
  assert.equal(p.precipNow.wet, true);
  assert.deepEqual(p.chart.measured, [[NOW - 600, -12.5], [NOW - 300, -12.4]]);
  assert.deepEqual(p.chart.forecast, [[NOW, -12, 0.4, 'snow'], [NOW + 3600, -13, null, 'rain']]);
  assert.deepEqual(p.warnings, [{ event: 'Liukkausvaroitus', level: 'yellow', onset: NOW - 3600, expires: NOW + 86400 }]);
  assert.equal(post(env.gs, share({ rows: [], panel: panel({ t: NOW - 3 * 86400 }) })).panel, false);
  post(env.gs, share({ rows: [], panel: panel({ nightHours: '<b>yö</b>' }) }));
  assert.equal(plain(env.gs.pageData(VIEW, 1)).panel.nightHours, undefined);

  // Short range: hours where the day files have nothing, hourly rain bars
  let h = plain(env.gs.pageData(VIEW, 1, '2026-11-30', '2026-12-01')).history;
  assert.equal(h.daily, false);
  assert.equal(h.first, '2026-11-30');
  assert.deepEqual(h.points, [[h0 - 1800, -5, -6, -4], [h0 + 1800, -6.5, -7, -5]]);
  assert.deepEqual(h.rain, [[h0, h0 + 3600, 0.7], [h0 + 3600, h0 + 7200, 1.5]]);
  // Long range: one point per day, daily rain sums; the days swap if given the wrong way round
  h = plain(env.gs.pageData(VIEW, 1, '2026-12-10', '2026-11-01')).history;
  assert.equal(h.from, '2026-11-01');
  assert.equal(h.daily, true);
  assert.deepEqual(h.points, [
    [utc('2026-11-30T10:00:00Z'), -5, -6, -4],
    [utc('2026-12-01T10:00:00Z'), -6.5, -7, -5],
  ]);
  assert.deepEqual(h.rain, [[utc('2026-11-30T22:00:00Z'), utc('2026-12-01T22:00:00Z'), 2.2]]);
  // The page's own address can carry the days too
  const html = env.gs.doGet({ parameter: { k: VIEW, a: '2026-11-01', b: '2026-12-10' } }).getContent();
  assert.equal(JSON.parse(html.match(/var BOOT = (.*);\n/)[1]).data.history.from, '2026-11-01');
});

test('the share refuses a wrong key and a bad summary, and off and delete hide it', () => {
  const env = load({ props: Object.assign({}, PROPS, { RECORDER_STATUS: JSON.stringify({ received: NOW - 60, fw: 'fw-6' }) }), now: NOW });
  assert.equal(post(env.gs, share({ key: 'väärä' })).error, 'väärä avain');
  assert.equal(post(env.gs, share({ summary: [['2026-12-09', -5, -9, -7]] })).error, 'kelvoton yhteenveto');
  assert.equal(env.root.folder('sivu-tabletti'), undefined);
  assert.equal(post(env.gs, share()).ok, true);
  assert.equal(plain(env.gs.pageData(VIEW, 1)).source, 'tabletti');

  // Off: the page goes back to the recorder, and the tablet's data stays
  assert.deepEqual(post(env.gs, { key: KEY, action: 'share', format: 1, enabled: false }), { ok: true, off: true, version: 'web-10' });
  let d = plain(env.gs.pageData(VIEW, 7));
  assert.equal(d.source, 'tallentaja');
  assert.equal(d.shareOff, true);
  assert.equal(d.days, 7);
  assert.ok(env.root.folder('sivu-tabletti'));
  // On again with the next share
  post(env.gs, share({ rows: [] }));
  assert.equal(plain(env.gs.pageData(VIEW, 1)).source, 'tabletti');

  // Delete: folder to the bin, properties gone, share off
  assert.equal(post(env.gs, { key: 'väärä', action: 'shareDelete' }).ok, false);
  assert.equal(post(env.gs, { key: KEY, action: 'shareDelete' }).deleted, 1);
  assert.equal(env.root.folder('sivu-tabletti'), undefined);
  for (const k of ['SHARE_LATEST', 'SHARE_STATUS', 'SHARE_FORECAST', 'SHARE_NAMES', 'SHARE_HOURS_FIRST']) assert.equal(env.props[k], undefined, k);
  assert.equal(env.props.SHARE_OFF, '1');
  d = plain(env.gs.pageData(VIEW, 1));
  assert.equal(d.source, 'tallentaja');
});

test('the recorder still needs the battery voltage', () => {
  const { gs } = load();
  assert.equal(plain(gs.checkRows_([[NOW, OUT, 1, 50, 1000, null, -70]], NOW)).invalid, 1);
  assert.equal(plain(gs.checkRows_([[NOW, OUT, 1, 50, 1000, null, -70]], NOW, true)).valid.length, 1);
});

test('feedback from the station and the page goes to the end of the feedback file', () => {
  const env = load({ props: { FOLDER_ID: 'root-id', KEY, VIEW_KEY: VIEW, FEEDBACK_FILE_ID: 'fb' }, now: NOW });
  env.files.fb = new env.FakeFile('Sääasema-palaute.txt', 'Otsikko\n', 'text/plain');
  assert.deepEqual(post(env.gs, { action: 'feedback', key: KEY, build: 144, t: NOW - 3600, text: ' Hieno!\r\nToinen rivi ' }), { ok: true, version: 'web-10' });
  assert.equal(plain(env.gs.palaute(VIEW, 'Sivulta')).ok, true);
  assert.equal(env.files.fb.content,
    'Otsikko\n\n2026-12-10T21:00:00+02:00 (sääasema build 144)\n  Hieno!\n  Toinen rivi\n' +
    '\n2026-12-10T22:00:00+02:00 (nettisivu)\n  Sivulta\n');
  // Wrong keys, empty text, a time far off
  assert.equal(post(env.gs, { action: 'feedback', key: 'x', text: 'a' }).error, 'väärä avain');
  assert.throws(() => env.gs.palaute('väärä', 'a'), /väärä avain/);
  assert.equal(post(env.gs, { action: 'feedback', key: KEY, text: '   ' }).error, 'tyhjä palaute');
  post(env.gs, { action: 'feedback', key: KEY, t: 1, text: 'Vanha aika' });
  assert.ok(env.files.fb.content.endsWith('2026-12-10T22:00:00+02:00 (sääasema)\n  Vanha aika\n'));
  // At most 2000 characters, at most 30 a day
  post(env.gs, { action: 'feedback', key: KEY, text: 'x'.repeat(3000) });
  assert.ok(env.files.fb.content.endsWith('  ' + 'x'.repeat(2000) + '\n'));
  for (let i = 0; i < 30; i++) post(env.gs, { action: 'feedback', key: KEY, text: 'täyttö' });
  assert.equal(post(env.gs, { action: 'feedback', key: KEY, text: 'liikaa' }).error, 'päivän palauteraja täynnä');
  // No file set
  const none = load({ props: { KEY }, now: NOW });
  assert.equal(post(none.gs, { action: 'feedback', key: KEY, text: 'a' }).error, 'palautetiedostoa ei ole asetettu');
});
