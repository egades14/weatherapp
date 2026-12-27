/**
 * Sääasema (aiemmin Lounassää) – Google Apps Script -verkkosovellus. Ohjeet: web/README.md.
 *
 * 1. Tabletin varmuuskopiot: POST ilman action-kenttää kirjoittaa tiedoston Drive-kansion alikansioon.
 * 2. Kotitallentajan lukemat: POST {"action": "readings", ...} lisää rivit päiväkohtaisiin
 *    CSV-tiedostoihin alikansiossa "tallentaja" ja tallentaa tallentajan tilan ja sääennusteen.
 * 3. Verkkosivu: GET ?k=<sivun avain> näyttää lukemat, graafin, ennusteen ja tallentajan tilan.
 *
 * Skriptin ominaisuudet (Project Settings → Script properties):
 *   FOLDER_ID     Drive-kansion tunnus (kansion osoitteen loppuosa)
 *   KEY           tabletin varmuuskopioavain, sama kuin tabletin asetuksissa
 *   RECORDER_KEY  tallentajan avain (luoAvaimet luo)
 *   VIEW_KEY      sivun linkkiavain (luoAvaimet luo)
 *   TAGS          valinnainen JSON, anturien nimet: {"C2:3A:1B:00:11:22": "Ulkona"}
 * Skripti kirjoittaa itse: LATEST (uusimmat lukemat), RECORDER_STATUS (tallentajan tila) ja
 * FORECAST (ennuste). Paikkatietoja skripti ei saa eikä tallenna.
 *
 * Tietoturva: kaikki funktiot, joiden nimi ei pääty alaviivaan, ovat sivulta kutsuttavissa
 * (google.script.run). Uusi tällainen funktio tarkistaa aina avaimen; apufunktioiden nimet päättyvät
 * alaviivaan. Muuta VERSION-merkintää jokaisen muutoksen yhteydessä.
 */

var VERSION = 'web-3';
var RECORDER_FOLDER = 'tallentaja';
var FORMAT = 1;
/** Same columns as the tablet's backup files (Backup.kt); time has the UTC offset. */
var CSV_HEADER = 'aika;anturi;lampotila;kosteus;paine;jannite;rssi';
/** Plausibility limits, the same as shared/ruuvi-vectors.json (checked by the tests). */
var LIMITS = {
  tempMinC: -60, tempMaxC: 60,
  humidityMin: 0, humidityMax: 100,
  pressureMinHpa: 850, pressureMaxHpa: 1090,
  voltageMinV: 1.6, voltageMaxV: 3.7
};
var MAX_AGE_S = 31 * 86400;
var MAX_FUTURE_S = 600;
var MAX_ROWS = 1000;
var MIN_KEY_LENGTH = 16;
var MAC_RE = /^[0-9A-F]{2}(:[0-9A-F]{2}){5}$/;
var SYMBOL_RE = /^[a-z_]{0,48}$/;

// ---------- web app entry points ----------

function doPost(e) {
  var req;
  try {
    req = JSON.parse(e.postData.contents);
  } catch (err) {
    return reply_({ ok: false, error: 'kelvoton JSON' });
  }
  try {
    var props = PropertiesService.getScriptProperties();
    if (req && req.action === 'readings') return reply_(handleReadings_(req, props, nowS_()));
    return reply_(handleBackup_(req || {}, props));
  } catch (err) {
    return reply_({ ok: false, error: String(err && err.message ? err.message : err) });
  }
}

function doGet(e) {
  var props = PropertiesService.getScriptProperties();
  var param = (e && e.parameter) || {};
  if (!keyMatches_(param.k, props.getProperty('VIEW_KEY'), MIN_KEY_LENGTH)) {
    return ContentService.createTextOutput('');
  }
  var days = param.d === '7' ? 7 : 1;
  var boot = safeJson_({ key: param.k, data: pageDataFor_(props, nowS_(), days) });
  var html = HtmlService.createHtmlOutputFromFile('Page').getContent()
    .replace('/*BOOT*/null', function () { return boot; });
  return HtmlService.createHtmlOutput(html)
    .setTitle('Sääasema')
    .addMetaTag('viewport', 'width=device-width, initial-scale=1');
}

/** Called by the page every 5 minutes and when the period changes. */
function pageData(key, days) {
  var props = PropertiesService.getScriptProperties();
  if (!keyMatches_(key, props.getProperty('VIEW_KEY'), MIN_KEY_LENGTH)) throw new Error('väärä avain');
  return pageDataFor_(props, nowS_(), days === 7 ? 7 : 1);
}

// ---------- run from the editor (Suorita) ----------

/**
 * Luo puuttuvat avaimet RECORDER_KEY ja VIEW_KEY ja näyttää ne suorituslokissa. Olemassa olevaa
 * avainta ei vaihdeta; vaihda se poistamalla ominaisuus ja suorittamalla tämä uudelleen.
 */
function luoAvaimet() {
  var props = PropertiesService.getScriptProperties();
  ['RECORDER_KEY', 'VIEW_KEY'].forEach(function (name) {
    var v = props.getProperty(name);
    if (!v || v.length < MIN_KEY_LENGTH) props.setProperty(name, newKey_());
  });
  console.log('Tallentajan avain (RECORDER_KEY): ' + props.getProperty('RECORDER_KEY'));
  console.log('Sivun avain (VIEW_KEY): ' + props.getProperty('VIEW_KEY'));
  console.log('Sivun osoite: verkkosovelluksen osoite (…/exec) ja perään ?k=' + props.getProperty('VIEW_KEY'));
}

/** Tarkistaa asetukset, luo tallentajan kansion ja kirjoittaa tuloksen suorituslokiin. */
function tarkistaAsetukset() {
  var props = PropertiesService.getScriptProperties();
  var out = ['Versio: ' + VERSION];
  try {
    var root = DriveApp.getFolderById(props.getProperty('FOLDER_ID'));
    out.push('Kansio: ' + root.getName());
    out.push('Tallentajan alikansio: ' + recorderFolder_(props).getName());
  } catch (err) {
    out.push('VIRHE: FOLDER_ID puuttuu tai kansiota ei voi avata (' + err + ')');
  }
  out.push('KEY (tabletti): ' + (props.getProperty('KEY') ? 'asetettu' : 'puuttuu'));
  ['RECORDER_KEY', 'VIEW_KEY'].forEach(function (name) {
    var v = props.getProperty(name);
    out.push(name + ': ' + (v && v.length >= MIN_KEY_LENGTH ? 'asetettu' : 'puuttuu tai liian lyhyt: suorita luoAvaimet'));
  });
  var tags = props.getProperty('TAGS');
  if (tags) out.push('TAGS: ' + (parseJson_(tags) ? Object.keys(parseJson_(tags)).length + ' nimeä' : 'VIRHE: ei kelvollista JSONia'));
  var st = parseJson_(props.getProperty('RECORDER_STATUS'));
  out.push('Tallentajan viimeisin yhteys: ' + (st ? formatLocal_(st.received) + ', ' + st.fw : 'ei vielä'));
  console.log(out.join('\n'));
}

// ---------- tablet backups ----------

function handleBackup_(req, props) {
  if (!keyMatches_(req.key, props.getProperty('KEY'), 1)) return { ok: false, error: 'väärä avain' };
  var name = String(req.name || '');
  if (!/^[\w.\-äöåÄÖÅ]{1,80}$/.test(name)) return { ok: false, error: 'kelvoton nimi' };
  var device = String(req.device || 'tabletti').replace(/[^\w\-äöåÄÖÅ ]/g, '').slice(0, 40) || 'tabletti';

  var root = DriveApp.getFolderById(props.getProperty('FOLDER_ID'));
  var folder = subfolder_(root, device);
  var existing = folder.getFilesByName(name);
  if (existing.hasNext()) {
    var file = existing.next();
    // Only files meant to be replaced (status) are overwritten; daily files are never changed
    if (req.replace) {
      file.setContent(String(req.content || ''));
      return { ok: true, replaced: true };
    }
    return { ok: true, kept: true };
  }
  folder.createFile(name, String(req.content || ''), /\.json$/.test(name) ? 'application/json' : 'text/csv');
  return { ok: true, created: true };
}

// ---------- recorder ----------

function handleReadings_(req, props, now) {
  var expected = props.getProperty('RECORDER_KEY');
  if (!expected || expected.length < MIN_KEY_LENGTH) return { ok: false, error: 'RECORDER_KEY puuttuu: suorita luoAvaimet' };
  if (!keyMatches_(req.key, expected, MIN_KEY_LENGTH)) return { ok: false, error: 'väärä avain' };
  if (req.format !== FORMAT) return { ok: false, error: 'tuntematon datamuoto: ' + req.format };
  var rows = req.rows == null ? [] : req.rows;
  if (!Array.isArray(rows) || rows.length > MAX_ROWS) return { ok: false, error: 'kelvoton rivilista' };
  var checked = checkRows_(rows, now);

  var lock = LockService.getScriptLock();
  if (!lock.tryLock(30000)) return { ok: false, error: 'kiireinen, yritä myöhemmin' };
  try {
    var stored = 0;
    if (checked.valid.length) {
      var folder = recorderFolder_(props);
      var byDay = groupByDay_(checked.valid);
      Object.keys(byDay).sort().forEach(function (day) {
        var name = 'mittaukset-' + day + '.csv';
        var found = folder.getFilesByName(name);
        var file = found.hasNext() ? found.next() : null;
        var merged = mergeCsv_(file ? file.getBlob().getDataAsString('UTF-8') : '', byDay[day]);
        if (merged.added) {
          if (file) file.setContent(merged.content);
          else folder.createFile(name, merged.content, 'text/csv');
        }
        stored += merged.added;
      });
      props.setProperty('LATEST', JSON.stringify(mergeLatest_(parseJson_(props.getProperty('LATEST')), checked.valid)));
    }
    var forecast = req.forecast == null ? null : checkForecast_(req.forecast);
    if (forecast) {
      forecast.received = now;
      props.setProperty('FORECAST', JSON.stringify(forecast));
    }
    var skipped = rows.length - stored;
    props.setProperty('RECORDER_STATUS', JSON.stringify({
      received: now,
      fw: String(req.fw || '').slice(0, 24),
      status: sanitizeStatus_(req.status),
      stored: stored,
      skipped: skipped,
      invalid: checked.invalid
    }));
    var res = { ok: true, stored: stored, skipped: skipped };
    if (req.forecast != null && !forecast) res.forecast = 'hylätty';
    return res;
  } finally {
    lock.releaseLock();
  }
}

/** Validates rows [t, mac, temp, hum, pres, volt, rssi]; returns {valid, invalid, outOfRange}. */
function checkRows_(rows, now) {
  var out = { valid: [], invalid: 0, outOfRange: 0 };
  for (var i = 0; i < rows.length; i++) {
    var r = rows[i];
    if (!Array.isArray(r) || r.length < 7 || !isInt_(r[0]) || typeof r[1] !== 'string') { out.invalid++; continue; }
    var mac = r[1].toUpperCase();
    if (!MAC_RE.test(mac)) { out.invalid++; continue; }
    if (r[0] < now - MAX_AGE_S || r[0] > now + MAX_FUTURE_S) { out.outOfRange++; continue; }
    var rssi = r[6] == null ? null : r[6];
    if (!inRange_(r[2], LIMITS.tempMinC, LIMITS.tempMaxC) ||
        !inRange_(r[3], LIMITS.humidityMin, LIMITS.humidityMax) ||
        !inRange_(r[4], LIMITS.pressureMinHpa, LIMITS.pressureMaxHpa) ||
        !inRange_(r[5], LIMITS.voltageMinV, LIMITS.voltageMaxV) ||
        (rssi !== null && !(isInt_(rssi) && rssi >= -127 && rssi <= 20))) {
      out.invalid++;
      continue;
    }
    out.valid.push({ t: r[0], mac: mac, temp: r[2], hum: r[3], pres: r[4], volt: r[5], rssi: rssi });
  }
  return out;
}

function csvLine_(r) {
  return [formatLocal_(r.t), r.mac, r.temp.toFixed(2), r.hum.toFixed(2), r.pres.toFixed(2), r.volt.toFixed(2),
    r.rssi === null ? '' : String(r.rssi)].join(';');
}

/**
 * Adds rows to a day file's content, skipping rows whose time and sensor are already there.
 * Returns {content, added, duplicates}; lines stay sorted by time and sensor.
 */
function mergeCsv_(content, rows) {
  var seen = {};
  var entries = [];
  (content || '').split(/\r?\n/).forEach(function (line) {
    if (!line || line === CSV_HEADER) return;
    var p = line.split(';');
    var t = Date.parse(p[0]) / 1000;
    if (isNaN(t)) {
      entries.push({ t: -Infinity, mac: '', line: line });  // kept as is, never dropped
      return;
    }
    var k = t + ';' + p[1];
    if (seen[k]) return;
    seen[k] = true;
    entries.push({ t: t, mac: p[1], line: line });
  });
  var added = 0;
  var duplicates = 0;
  rows.forEach(function (r) {
    var k = r.t + ';' + r.mac;
    if (seen[k]) { duplicates++; return; }
    seen[k] = true;
    entries.push({ t: r.t, mac: r.mac, line: csvLine_(r) });
    added++;
  });
  entries.sort(function (a, b) { return a.t - b.t || (a.mac < b.mac ? -1 : a.mac > b.mac ? 1 : 0); });
  var lines = entries.map(function (e) { return e.line; });
  return { content: CSV_HEADER + '\n' + lines.join('\n') + (lines.length ? '\n' : ''), added: added, duplicates: duplicates };
}

function groupByDay_(rows) {
  var byDay = {};
  rows.forEach(function (r) {
    var day = localDay_(r.t);
    (byDay[day] = byDay[day] || []).push(r);
  });
  return byDay;
}

/** Latest reading per sensor: {MAC: {t, temp, hum, pres, volt, rssi}}. */
function mergeLatest_(latest, rows) {
  latest = latest || {};
  rows.forEach(function (r) {
    var old = latest[r.mac];
    if (!old || old.t < r.t) latest[r.mac] = { t: r.t, temp: r.temp, hum: r.hum, pres: r.pres, volt: r.volt, rssi: r.rssi };
  });
  return latest;
}

/** Forecast {fetched, hours: [[t, temp, symbol, mm], ...]}; invalid hours are dropped, null if unusable. */
function checkForecast_(fc) {
  if (!fc || typeof fc !== 'object' || !isInt_(fc.fetched) || !Array.isArray(fc.hours)) return null;
  var hours = [];
  for (var i = 0; i < fc.hours.length && hours.length < 72; i++) {
    var h = fc.hours[i];
    if (!Array.isArray(h) || h.length < 4 || !isInt_(h[0]) || !inRange_(h[1], -80, 60) ||
        typeof h[2] !== 'string' || !SYMBOL_RE.test(h[2]) || !inRange_(h[3], 0, 500)) continue;
    hours.push([h[0], h[1], h[2], h[3]]);
  }
  if (!hours.length) return null;
  hours.sort(function (a, b) { return a[0] - b[0]; });
  return { fetched: fc.fetched, hours: hours };
}

/** Keeps at most 20 short fields of the recorder's status: numbers and strings only. */
function sanitizeStatus_(st) {
  var out = {};
  if (!st || typeof st !== 'object' || Array.isArray(st)) return out;
  Object.keys(st).slice(0, 20).forEach(function (k) {
    var v = st[k];
    if (!/^[A-Za-z]{1,20}$/.test(k)) return;
    if (typeof v === 'number' && isFinite(v)) out[k] = v;
    else if (typeof v === 'string') out[k] = v.slice(0, 60);
  });
  return out;
}

// ---------- page data ----------

function pageDataFor_(props, now, days) {
  var from = now - days * 86400;
  var step = days > 1 ? 1800 : 300;
  var rows = readRows_(props, from, now);
  var fc = parseJson_(props.getProperty('FORECAST'));
  return {
    version: VERSION,
    now: now,
    days: days,
    step: step,
    names: parseJson_(props.getProperty('TAGS')) || {},
    latest: parseJson_(props.getProperty('LATEST')) || {},
    status: parseJson_(props.getProperty('RECORDER_STATUS')),
    forecast: fc ? {
      fetched: fc.fetched,
      received: fc.received,
      hours: fc.hours.filter(function (h) { return h[0] >= now - 3600 && h[0] < now + 48 * 3600; })
    } : null,
    series: downsample_(rows, from, step),
    extremes: extremes_(rows)
  };
}

/** Temperature rows {t, mac, temp} between from and to from the recorder's day files. */
function readRows_(props, from, to) {
  var folder;
  try {
    var root = DriveApp.getFolderById(props.getProperty('FOLDER_ID'));
    var found = root.getFoldersByName(RECORDER_FOLDER);
    if (!found.hasNext()) return [];
    folder = found.next();
  } catch (err) {
    return [];
  }
  var rows = [];
  var day = localDay_(from);
  var last = localDay_(to);
  for (var guard = 0; guard < 40 && day <= last; guard++) {
    var files = folder.getFilesByName('mittaukset-' + day + '.csv');
    if (files.hasNext()) {
      files.next().getBlob().getDataAsString('UTF-8').split(/\r?\n/).forEach(function (line) {
        var p = line.split(';');
        if (p.length < 3) return;
        var t = Date.parse(p[0]) / 1000;
        var temp = parseFloat(p[2]);
        if (isNaN(t) || isNaN(temp) || t < from || t > to) return;
        rows.push({ t: t, mac: p[1], temp: temp });
      });
    }
    day = localDay_(dayStart_(day) + 30 * 3600);
  }
  return rows;
}

/** Averages per sensor in buckets of step seconds: {MAC: [[bucket middle, mean], ...]}. */
function downsample_(rows, from, step) {
  var acc = {};
  rows.forEach(function (r) {
    var b = Math.floor((r.t - from) / step);
    var m = acc[r.mac] = acc[r.mac] || {};
    var s = m[b] = m[b] || [0, 0];
    s[0] += r.temp;
    s[1]++;
  });
  var out = {};
  Object.keys(acc).forEach(function (mac) {
    out[mac] = Object.keys(acc[mac]).map(Number).sort(function (a, b) { return a - b; }).map(function (b) {
      var s = acc[mac][b];
      return [from + b * step + step / 2, Math.round(s[0] / s[1] * 100) / 100];
    });
  });
  return out;
}

/** Lowest and highest measured value per sensor: {MAC: {min: [t, v], max: [t, v]}}. */
function extremes_(rows) {
  var out = {};
  rows.forEach(function (r) {
    var e = out[r.mac];
    if (!e) { out[r.mac] = { min: [r.t, r.temp], max: [r.t, r.temp] }; return; }
    if (r.temp < e.min[1]) e.min = [r.t, r.temp];
    if (r.temp > e.max[1]) e.max = [r.t, r.temp];
  });
  return out;
}

// ---------- Helsinki time ----------

/** UTC offset of Finnish time in minutes at unix second t (EU summer time rules). */
function helsinkiOffsetMin_(t) {
  var y = new Date(t * 1000).getUTCFullYear();
  var start = lastSundayUtc_(y, 2) + 3600;  // last Sunday of March, 01:00 UTC
  var end = lastSundayUtc_(y, 9) + 3600;    // last Sunday of October, 01:00 UTC
  return t >= start && t < end ? 180 : 120;
}

/** Unix second of 00:00 UTC on the last Sunday of month m (0-based) of year y. */
function lastSundayUtc_(y, m) {
  var lastDay = Date.UTC(y, m + 1, 0) / 1000;
  return lastDay - new Date(lastDay * 1000).getUTCDay() * 86400;
}

function pad2_(n) {
  return (n < 10 ? '0' : '') + n;
}

/** Finnish local time with its offset, e.g. 2026-12-10T21:53:00+02:00. */
function formatLocal_(t) {
  var off = helsinkiOffsetMin_(t);
  var d = new Date((t + off * 60) * 1000);
  return d.getUTCFullYear() + '-' + pad2_(d.getUTCMonth() + 1) + '-' + pad2_(d.getUTCDate()) + 'T' +
    pad2_(d.getUTCHours()) + ':' + pad2_(d.getUTCMinutes()) + ':' + pad2_(d.getUTCSeconds()) +
    '+' + pad2_(off / 60) + ':00';
}

/** Finnish local date VVVV-KK-PP of unix second t. */
function localDay_(t) {
  return formatLocal_(t).slice(0, 10);
}

/** Unix second of Finnish local midnight starting the day VVVV-KK-PP (summer time never changes at midnight). */
function dayStart_(day) {
  var p = day.split('-');
  var utcMidnight = Date.UTC(Number(p[0]), Number(p[1]) - 1, Number(p[2])) / 1000;
  return utcMidnight - helsinkiOffsetMin_(utcMidnight - 7200) * 60;
}

// ---------- helpers ----------

function nowS_() {
  return Math.floor(Date.now() / 1000);
}

function reply_(obj) {
  obj.version = VERSION;
  return ContentService.createTextOutput(JSON.stringify(obj)).setMimeType(ContentService.MimeType.JSON);
}

/** Compares a given key with the configured one in constant time; a missing or short key never matches. */
function keyMatches_(given, expected, minLength) {
  if (typeof given !== 'string' || typeof expected !== 'string' || expected.length < minLength) return false;
  if (given.length !== expected.length) return false;
  var diff = 0;
  for (var i = 0; i < expected.length; i++) diff |= given.charCodeAt(i) ^ expected.charCodeAt(i);
  return diff === 0;
}

function newKey_() {
  return Utilities.getUuid().replace(/-/g, '');
}

function subfolder_(root, name) {
  var found = root.getFoldersByName(name);
  return found.hasNext() ? found.next() : root.createFolder(name);
}

function recorderFolder_(props) {
  return subfolder_(DriveApp.getFolderById(props.getProperty('FOLDER_ID')), RECORDER_FOLDER);
}

function parseJson_(s) {
  if (!s) return null;
  try {
    return JSON.parse(s);
  } catch (err) {
    return null;
  }
}

/** JSON that is safe inside a <script> element. */
function safeJson_(obj) {
  return JSON.stringify(obj).replace(/</g, '\\u003c').replace(/\u2028/g, '\\u2028').replace(/\u2029/g, '\\u2029');
}

function isInt_(v) {
  return typeof v === 'number' && isFinite(v) && Math.floor(v) === v;
}

function inRange_(v, lo, hi) {
  return typeof v === 'number' && isFinite(v) && v >= lo && v <= hi;
}
