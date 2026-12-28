/**
 * Sääasema (aiemmin Lounassää) – Google Apps Script -verkkosovellus. Ohjeet: web/README.md.
 *
 * 1. Tabletin varmuuskopiot: POST ilman action-kenttää kirjoittaa tiedoston Drive-kansion alikansioon.
 * 2. Kotitallentajan lukemat: POST {"action": "readings", ...} lisää rivit päiväkohtaisiin
 *    CSV-tiedostoihin alikansiossa "tallentaja" ja tallentaa tallentajan tilan ja sääennusteen.
 * 3. Verkkosivu: GET ?k=<sivun avain> näyttää lukemat, graafin ja lähettäjän tilan.
 * 4. Tabletin jako (web-4): POST {"action": "share", ...} tabletin avaimella tuo tabletin tuoreet
 *    lukemat (roolin mukaan: Ulkona, Sisällä), ennusteen ja ulkolämpötilan päivittäiset yhteenvedot
 *    alikansioon "sivu-tabletti". {"enabled": false} lopettaa näyttämisen; {"action": "shareDelete"}
 *    poistaa kansion ja tiedot. Sivu näyttää tabletin tiedot, kun jako on päällä, muuten tallentajan.
 *    Web-6: tabletti lähettää myös ulkoilmapaneelin (päivänäkymän ulkoilmatiedot, 24 + 24 tunnin graafi
 *    ja paikan säävaroitukset ilman alueita) tiedostoon paneeli.json sekä ulkolämpötilan ja sateen
 *    tunneittain kuukausitiedostoihin tunnit-VVVV-KK.csv; sivun historia näyttää niistä minkä tahansa
 *    päivämäärävälin.
 *
 * Skriptin ominaisuudet (Project Settings → Script properties):
 *   FOLDER_ID     Drive-kansion tunnus (kansion osoitteen loppuosa)
 *   KEY           tabletin varmuuskopioavain, sama kuin tabletin asetuksissa
 *   RECORDER_KEY  tallentajan avain (luoAvaimet luo)
 *   VIEW_KEY      sivun linkkiavain (luoAvaimet luo)
 *   TAGS          valinnainen JSON, anturien nimet: {"C2:3A:1B:00:11:22": "Ulkona"}
 * Skripti kirjoittaa itse: LATEST (uusimmat lukemat), RECORDER_STATUS (tallentajan tila) ja
 * FORECAST (ennuste) sekä tabletin jaosta SHARE_LATEST, SHARE_STATUS, SHARE_FORECAST, SHARE_NAMES ja
 * SHARE_OFF, SHARE_HOURS_FIRST (tuntihistorian ensimmäinen päivä). Jos VIEW_KEY puuttuu, ensimmäinen jako luo sen. Paikkatietoja skripti ei saa eikä tallenna.
 *
 * Tietoturva: kaikki funktiot, joiden nimi ei pääty alaviivaan, ovat sivulta kutsuttavissa
 * (google.script.run). Uusi tällainen funktio tarkistaa aina avaimen; apufunktioiden nimet päättyvät
 * alaviivaan. Muuta VERSION-merkintää jokaisen muutoksen yhteydessä.
 */

var VERSION = 'web-10';
var RECORDER_FOLDER = 'tallentaja';
var SHARE_FOLDER = 'sivu-tabletti';
var SUMMARY_FILE = 'yhteenveto.csv';
var SUMMARY_HEADER = 'paiva;alin;ylin;keskiarvo';
var MAX_SUMMARY = 20000;
var DAY_RE = /^\d{4}-\d{2}-\d{2}$/;
var SHARE_PROPS = ['SHARE_LATEST', 'SHARE_STATUS', 'SHARE_FORECAST', 'SHARE_NAMES', 'SHARE_HOURS_FIRST'];
var PANEL_FILE = 'paneeli.json';
var HOURS_HEADER = 'tunti;keskiarvo;alin;ylin;sade';
var MAX_HOURS = 800;
/** The tablet's outdoor readings come under this id (WebShareMath.OUT_ID). */
var OUT_ID = '00:00:00:00:00:01';
/** History as in the app (History): over two weeks one point per day, otherwise about 420 points. */
var DAILY_FROM_S = 14 * 86400;
var HISTORY_POINTS = 420;
var MAX_HISTORY_DAYS = 3660;
var KINDS = ['rain', 'sleet', 'snow'];
var LEVELS = ['yellow', 'orange', 'red'];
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
var MAX_FEEDBACK_CHARS = 2000;
var MAX_FEEDBACK_PER_DAY = 30;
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
    if (req && req.action === 'share') return reply_(handleShare_(req, props, nowS_()));
    if (req && req.action === 'shareDelete') return reply_(handleShareDelete_(req, props));
    if (req && req.action === 'feedback') return reply_(handleFeedback_(req, props, nowS_()));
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
  var days = daysParam_(param.d);
  var range = { from: param.a, to: param.b };
  // A template scriptlet puts the data into the page (web-5; the earlier text replacement left the
  // page empty on Google). If it still comes up empty, the page fetches the data itself.
  var page = HtmlService.createTemplateFromFile('Page');
  page.boot = safeJson_({ key: param.k, data: pageDataFor_(props, nowS_(), days, range) });
  return page.evaluate()
    .setTitle('Sääasema')
    .addMetaTag('viewport', 'width=device-width, initial-scale=1');
}

/**
 * Called by the page every 5 minutes and when the period changes: days for the recorder's chart, the
 * history's first and last day (VVVV-KK-PP) for the tablet's.
 */
function pageData(key, days, fromDay, toDay) {
  var props = PropertiesService.getScriptProperties();
  if (!keyMatches_(key, props.getProperty('VIEW_KEY'), MIN_KEY_LENGTH)) throw new Error('väärä avain');
  return pageDataFor_(props, nowS_(), daysParam_(days), { from: fromDay, to: toDay });
}

/** Feedback from the page (its key): to the end of the feedback file, like the station's. */
function palaute(key, text) {
  var props = PropertiesService.getScriptProperties();
  if (!keyMatches_(key, props.getProperty('VIEW_KEY'), MIN_KEY_LENGTH)) throw new Error('väärä avain');
  return storeFeedback_(props, text, 'nettisivu', nowS_(), nowS_());
}

/** The recorder chart's period: 1 or 7 days. */
function daysParam_(d) {
  return Number(d) === 7 ? 7 : 1;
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
  out.push('KEY (sääasema): ' + (props.getProperty('KEY') ? 'asetettu' : 'puuttuu'));
  ['RECORDER_KEY', 'VIEW_KEY'].forEach(function (name) {
    var v = props.getProperty(name);
    out.push(name + ': ' + (v && v.length >= MIN_KEY_LENGTH ? 'asetettu' : 'puuttuu tai liian lyhyt: suorita luoAvaimet'));
  });
  var tags = props.getProperty('TAGS');
  if (tags) out.push('TAGS: ' + (parseJson_(tags) ? Object.keys(parseJson_(tags)).length + ' nimeä' : 'VIRHE: ei kelvollista JSONia'));
  var st = parseJson_(props.getProperty('RECORDER_STATUS'));
  out.push('Tallentajan viimeisin yhteys: ' + (st ? formatLocal_(st.received) + ', ' + st.fw : 'ei vielä'));
  var fb = props.getProperty('FEEDBACK_FILE_ID');
  try {
    out.push('Palautetiedosto: ' + (fb ? DriveApp.getFileById(fb).getName() : 'puuttuu (FEEDBACK_FILE_ID)'));
  } catch (err) {
    out.push('VIRHE: palautetiedostoa FEEDBACK_FILE_ID ei voi avata (' + err + ')');
  }
  var sh = parseJson_(props.getProperty('SHARE_STATUS'));
  out.push('Sääaseman jako: ' + (props.getProperty('SHARE_OFF') === '1' ? 'pois päältä' :
    sh ? 'viimeksi ' + formatLocal_(sh.received) + ', build ' + sh.build : 'ei vielä'));
  console.log(out.join('\n'));
}

// ---------- feedback ----------

/** Feedback from the station (the backup key); t is when it was written there. */
function handleFeedback_(req, props, now) {
  if (!keyMatches_(req.key, props.getProperty('KEY'), 1)) return { ok: false, error: 'väärä avain' };
  var written = isInt_(req.t) && req.t <= now + MAX_FUTURE_S && req.t >= now - MAX_AGE_S ? req.t : now;
  return storeFeedback_(props, req.text, 'sääasema' + (isInt_(req.build) ? ' build ' + req.build : ''), written, now);
}

/**
 * Adds the feedback to the end of the file FEEDBACK_FILE_ID: the time it was written and where from on
 * one line, the text indented below. At most MAX_FEEDBACK_PER_DAY a day, so a stuck sender cannot fill it.
 */
function storeFeedback_(props, text, from, written, now) {
  if (typeof text !== 'string') return { ok: false, error: 'tyhjä palaute' };
  text = text.replace(/\r\n?/g, '\n').trim().slice(0, MAX_FEEDBACK_CHARS);
  if (!text) return { ok: false, error: 'tyhjä palaute' };
  var id = props.getProperty('FEEDBACK_FILE_ID');
  if (!id) return { ok: false, error: 'palautetiedostoa ei ole asetettu' };
  var lock = LockService.getScriptLock();
  if (!lock.tryLock(20000)) return { ok: false, error: 'varattu, yritä uudelleen' };
  try {
    var today = localDay_(now);
    var count = (props.getProperty('FEEDBACK_COUNT') || '').split(' ');
    var n = count[0] === today ? Number(count[1]) || 0 : 0;
    if (n >= MAX_FEEDBACK_PER_DAY) return { ok: false, error: 'päivän palauteraja täynnä' };
    var file = DriveApp.getFileById(id);
    var old = file.getBlob().getDataAsString('UTF-8');
    var entry = '\n' + formatLocal_(written) + ' (' + from + ')\n' +
      text.split('\n').map(function (l) { return '  ' + l; }).join('\n') + '\n';
    file.setContent(old + entry);
    props.setProperty('FEEDBACK_COUNT', today + ' ' + (n + 1));
    return { ok: true };
  } finally {
    lock.releaseLock();
  }
}

// ---------- tablet backups ----------

function handleBackup_(req, props) {
  if (!keyMatches_(req.key, props.getProperty('KEY'), 1)) return { ok: false, error: 'väärä avain' };
  var name = String(req.name || '');
  if (!/^[\w.\-äöåÄÖÅ]{1,80}$/.test(name)) return { ok: false, error: 'kelvoton nimi' };
  var device = String(req.device || 'sääasema').replace(/[^\w\-äöåÄÖÅ ]/g, '').slice(0, 40) || 'sääasema';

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
      stored = storeRows_(recorderFolder_(props), checked.valid);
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

// ---------- tablet's share for the page ----------

/**
 * Tablet's data for the page, with the tablet's backup key. Rows as from the recorder, but the battery
 * voltage may be missing (rows filled in from a sensor's memory) and the "MAC" is the role's fixed id.
 * names {id: name}, forecast as from the recorder, summary [[day, min, max, mean], ...] (outdoor, the
 * whole history; replaces the file). Answers the page's key, so the tablet can show the link.
 */
function handleShare_(req, props, now) {
  if (!keyMatches_(req.key, props.getProperty('KEY'), 1)) return { ok: false, error: 'väärä avain' };
  if (req.format !== FORMAT) return { ok: false, error: 'tuntematon datamuoto: ' + req.format };
  if (req.enabled === false) {
    props.setProperty('SHARE_OFF', '1');
    return { ok: true, off: true };
  }
  var rows = req.rows == null ? [] : req.rows;
  if (!Array.isArray(rows) || rows.length > MAX_ROWS) return { ok: false, error: 'kelvoton rivilista' };
  var summary = req.summary == null ? null : checkSummary_(req.summary);
  if (req.summary != null && !summary) return { ok: false, error: 'kelvoton yhteenveto' };
  var checked = checkRows_(rows, now, true);
  if (req.hours != null && (!Array.isArray(req.hours) || req.hours.length > MAX_HOURS)) return { ok: false, error: 'kelvoton tuntilista' };
  var hours = req.hours == null ? [] : checkHours_(req.hours, now);
  var panel = req.panel == null ? null : checkPanel_(req.panel, now);

  var lock = LockService.getScriptLock();
  if (!lock.tryLock(30000)) return { ok: false, error: 'kiireinen, yritä myöhemmin' };
  try {
    var folder = subfolder_(DriveApp.getFolderById(props.getProperty('FOLDER_ID')), SHARE_FOLDER);
    var stored = storeRows_(folder, checked.valid);
    if (checked.valid.length) {
      props.setProperty('SHARE_LATEST', JSON.stringify(mergeLatest_(parseJson_(props.getProperty('SHARE_LATEST')), checked.valid)));
    }
    if (summary) {
      var content = SUMMARY_HEADER + '\n' + summary.map(function (d) {
        return [d[0], d[1].toFixed(2), d[2].toFixed(2), d[3].toFixed(2)].join(';');
      }).join('\n') + (summary.length ? '\n' : '');
      var found = folder.getFilesByName(SUMMARY_FILE);
      if (found.hasNext()) found.next().setContent(content);
      else folder.createFile(SUMMARY_FILE, content, 'text/csv');
    }
    var hoursStored = storeHours_(folder, hours, props);
    if (panel) {
      panel.received = now;
      writeFile_(folder, PANEL_FILE, JSON.stringify(panel), 'application/json');
    }
    var names = sanitizeNames_(req.names);
    if (names) props.setProperty('SHARE_NAMES', JSON.stringify(names));
    var forecast = req.forecast == null ? null : checkForecast_(req.forecast);
    if (forecast) {
      forecast.received = now;
      props.setProperty('SHARE_FORECAST', JSON.stringify(forecast));
    }
    props.setProperty('SHARE_STATUS', JSON.stringify({
      received: now,
      build: isInt_(req.build) ? req.build : 0,
      stored: stored,
      skipped: rows.length - stored,
      invalid: checked.invalid
    }));
    props.deleteProperty('SHARE_OFF');
    var view = props.getProperty('VIEW_KEY');
    if (!view || view.length < MIN_KEY_LENGTH) {
      view = newKey_();
      props.setProperty('VIEW_KEY', view);
    }
    return { ok: true, stored: stored, skipped: rows.length - stored, hours: hoursStored, panel: !!panel, view: view };
  } finally {
    lock.releaseLock();
  }
}

/** Removes the tablet's share: its folder to the bin, its properties gone, and the share off. */
function handleShareDelete_(req, props) {
  if (!keyMatches_(req.key, props.getProperty('KEY'), 1)) return { ok: false, error: 'väärä avain' };
  var lock = LockService.getScriptLock();
  if (!lock.tryLock(30000)) return { ok: false, error: 'kiireinen, yritä myöhemmin' };
  try {
    var root = DriveApp.getFolderById(props.getProperty('FOLDER_ID'));
    var found = root.getFoldersByName(SHARE_FOLDER);
    var removed = 0;
    while (found.hasNext()) {
      found.next().setTrashed(true);
      removed++;
    }
    SHARE_PROPS.forEach(function (k) { props.deleteProperty(k); });
    props.setProperty('SHARE_OFF', '1');
    return { ok: true, deleted: removed };
  } finally {
    lock.releaseLock();
  }
}

/** Writes a file of the folder whole. */
function writeFile_(folder, name, content, mime) {
  var found = folder.getFilesByName(name);
  if (found.hasNext()) found.next().setContent(content);
  else folder.createFile(name, content, mime);
}

/** A number rounded to two decimals, or null. */
function r2_(v) {
  return typeof v === 'number' && isFinite(v) ? Math.round(v * 100) / 100 : null;
}

/**
 * Hourly outdoor rows [hour start, mean, lowest, highest, rain mm] (temperatures all or none; rain may be
 * missing); invalid rows are dropped.
 */
function checkHours_(rows, now) {
  var out = [];
  rows.forEach(function (r) {
    if (!Array.isArray(r) || r.length < 5 || !isInt_(r[0]) || r[0] % 3600 !== 0 || r[0] > now) return;
    var t = [r[1], r[2], r[3]];
    var none = t.every(function (v) { return v == null; });
    var ok = t.every(function (v) { return inRange_(v, LIMITS.tempMinC, LIMITS.tempMaxC); }) &&
      r[2] <= r[1] + 1e-6 && r[1] <= r[3] + 1e-6;
    if (!none && !ok) return;
    var rain = r[4] == null ? null : r[4];
    if (rain !== null && !inRange_(rain, 0, 500)) return;
    if (none && rain === null) return;
    out.push({ t: r[0], avg: none ? null : r2_(r[1]), min: none ? null : r2_(r[2]), max: none ? null : r2_(r[3]), rain: r2_(rain) });
  });
  return out;
}

function hourLine_(h) {
  var f = function (v) { return v === null ? '' : v.toFixed(2); };
  return [formatLocal_(h.t), f(h.avg), f(h.min), f(h.max), f(h.rain)].join(';');
}

/**
 * Hours into the month files tunnit-VVVV-KK.csv (Finnish time); a new value replaces the old one of
 * the same hour, since a late reading or rain observation can change it. Returns the hours written.
 */
function storeHours_(folder, hours, props) {
  if (!hours.length) return 0;
  var byMonth = {};
  hours.forEach(function (h) {
    var m = localDay_(h.t).slice(0, 7);
    (byMonth[m] = byMonth[m] || []).push(h);
  });
  Object.keys(byMonth).sort().forEach(function (m) {
    var name = 'tunnit-' + m + '.csv';
    var found = folder.getFilesByName(name);
    var file = found.hasNext() ? found.next() : null;
    var lines = {};
    if (file) {
      file.getBlob().getDataAsString('UTF-8').split(/\r?\n/).forEach(function (line) {
        var t = Date.parse(line.split(';')[0]) / 1000;
        if (!isNaN(t)) lines[t] = line;
      });
    }
    byMonth[m].forEach(function (h) { lines[h.t] = hourLine_(h); });
    var keys = Object.keys(lines).map(Number).sort(function (a, b) { return a - b; });
    var content = HOURS_HEADER + '\n' + keys.map(function (k) { return lines[k]; }).join('\n') + '\n';
    if (file) file.setContent(content);
    else folder.createFile(name, content, 'text/csv');
  });
  var first = localDay_(hours.reduce(function (a, h) { return Math.min(a, h.t); }, Infinity));
  var old = props.getProperty('SHARE_HOURS_FIRST');
  if (!old || first < old) props.setProperty('SHARE_HOURS_FIRST', first);
  return hours.length;
}

/** A short text, or null. */
function text_(v, max) {
  return typeof v === 'string' && v.length ? v.slice(0, max) : null;
}

/** [t, temperature, ...] points of the panel's chart: at most [max], times as whole seconds. */
function points_(list, max, lo, hi, extra) {
  if (!Array.isArray(list)) return [];
  var out = [];
  for (var i = 0; i < list.length && out.length < max; i++) {
    var p = list[i];
    if (!Array.isArray(p) || !isInt_(p[0]) || !inRange_(p[1], lo, hi)) continue;
    var q = extra ? extra(p) : [p[0], r2_(p[1])];
    if (q) out.push(q);
  }
  return out;
}

/**
 * The tablet's outdoor panel (WebShare.panel): the values above the day view's outdoor chart, the chart's
 * series and the warnings, kept to known fields of known size. Null if unusable.
 */
function checkPanel_(p, now) {
  if (!p || typeof p !== 'object' || Array.isArray(p) || !isInt_(p.t) || Math.abs(p.t - now) > 86400) return null;
  var T = function (v) { return inRange_(v, LIMITS.tempMinC, LIMITS.tempMaxC); };
  var out = { t: p.t };
  // The night's hours as the tablet notes them (build 143: "yö 22–07")
  if (/^yö \d{1,2}–\d{1,2}$/.test(p.nightHours || '')) out.nightHours = p.nightHours;
  if (p.night && typeof p.night === 'object') {
    out.night = { label: text_(p.night.label, 30) };
    if (T(p.night.temp) && isInt_(p.night.t)) { out.night.temp = r2_(p.night.temp); out.night.t = p.night.t; }
  }
  if (p.nightFc && inRange_(p.nightFc.temp, -80, 60) && isInt_(p.nightFc.t)) out.nightFc = { temp: r2_(p.nightFc.temp), t: p.nightFc.t };
  if (p.dayMax && T(p.dayMax.temp) && isInt_(p.dayMax.t)) out.dayMax = { temp: r2_(p.dayMax.temp), t: p.dayMax.t };
  if (inRange_(p.fcNow, -80, 60)) out.fcNow = r2_(p.fcNow);
  if (p.precipNow && text_(p.precipNow.text, 40)) out.precipNow = { text: text_(p.precipNow.text, 40), wet: p.precipNow.wet === true };
  if (text_(p.precipText, 80)) out.precipText = text_(p.precipText, 80);
  var c = p.chart && typeof p.chart === 'object' ? p.chart : {};
  out.chart = {
    start: isInt_(c.start) ? c.start : p.t - 86400,
    end: isInt_(c.end) ? c.end : p.t + 86400,
    measured: points_(c.measured, 600, LIMITS.tempMinC, LIMITS.tempMaxC),
    past: points_(c.past, 100, -80, 60),
    forecast: points_(c.forecast, 100, -80, 60, function (q) {
      var mm = q[2] == null ? null : q[2];
      if (mm !== null && !inRange_(mm, 0, 500)) return null;
      return [q[0], r2_(q[1]), r2_(mm), KINDS.indexOf(q[3]) >= 0 ? q[3] : 'rain'];
    }),
    // Observed rain [end of the hour, mm, type] (build 145: the type from the hour's temperature)
    rain: points_(c.rain, 100, 0, 500, function (q) { return [q[0], r2_(q[1]), KINDS.indexOf(q[2]) >= 0 ? q[2] : 'rain']; })
  };
  out.warnings = [];
  (Array.isArray(p.warnings) ? p.warnings : []).slice(0, 20).forEach(function (w) {
    if (!w || !text_(w.event, 80) || LEVELS.indexOf(w.level) < 0 || !isInt_(w.onset) || !isInt_(w.expires)) return;
    out.warnings.push({ event: text_(w.event, 80), level: w.level, onset: w.onset, expires: w.expires });
  });
  return out;
}

/** Summary rows [day, min, max, mean]; null if any row is wrong (the file is replaced whole). */
function checkSummary_(rows) {
  if (!Array.isArray(rows) || rows.length > MAX_SUMMARY) return null;
  var out = [];
  for (var i = 0; i < rows.length; i++) {
    var r = rows[i];
    if (!Array.isArray(r) || r.length < 4 || typeof r[0] !== 'string' || !DAY_RE.test(r[0])) return null;
    if (!inRange_(r[1], LIMITS.tempMinC, LIMITS.tempMaxC) || !inRange_(r[2], LIMITS.tempMinC, LIMITS.tempMaxC) ||
        !inRange_(r[3], LIMITS.tempMinC, LIMITS.tempMaxC) || r[1] > r[3] + 1e-6 || r[3] > r[2] + 1e-6) return null;
    out.push([r[0], r[1], r[2], r[3]]);
  }
  out.sort(function (a, b) { return a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : 0; });
  return out;
}

/** At most 10 names {MAC-like id: name of at most 30 characters}; null if none. */
function sanitizeNames_(names) {
  if (!names || typeof names !== 'object' || Array.isArray(names)) return null;
  var out = {};
  var n = 0;
  Object.keys(names).slice(0, 10).forEach(function (k) {
    var id = String(k).toUpperCase();
    if (!MAC_RE.test(id) || typeof names[k] !== 'string') return;
    out[id] = names[k].slice(0, 30);
    n++;
  });
  return n ? out : null;
}

/** Adds rows to the day files of [folder]; returns the number added. */
function storeRows_(folder, rows) {
  var stored = 0;
  if (!rows.length) return 0;
  var byDay = groupByDay_(rows);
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
  return stored;
}

/**
 * Validates rows [t, mac, temp, hum, pres, volt, rssi]; returns {valid, invalid, outOfRange}. With
 * [voltOptional] (the tablet) a missing battery voltage is allowed.
 */
function checkRows_(rows, now, voltOptional) {
  var out = { valid: [], invalid: 0, outOfRange: 0 };
  for (var i = 0; i < rows.length; i++) {
    var r = rows[i];
    if (!Array.isArray(r) || r.length < 7 || !isInt_(r[0]) || typeof r[1] !== 'string') { out.invalid++; continue; }
    var mac = r[1].toUpperCase();
    if (!MAC_RE.test(mac)) { out.invalid++; continue; }
    if (r[0] < now - MAX_AGE_S || r[0] > now + MAX_FUTURE_S) { out.outOfRange++; continue; }
    var rssi = r[6] == null ? null : r[6];
    var volt = r[5] == null ? null : r[5];
    if (!inRange_(r[2], LIMITS.tempMinC, LIMITS.tempMaxC) ||
        !inRange_(r[3], LIMITS.humidityMin, LIMITS.humidityMax) ||
        !inRange_(r[4], LIMITS.pressureMinHpa, LIMITS.pressureMaxHpa) ||
        (volt === null ? !voltOptional : !inRange_(volt, LIMITS.voltageMinV, LIMITS.voltageMaxV)) ||
        (rssi !== null && !(isInt_(rssi) && rssi >= -127 && rssi <= 20))) {
      out.invalid++;
      continue;
    }
    out.valid.push({ t: r[0], mac: mac, temp: r[2], hum: r[3], pres: r[4], volt: volt, rssi: rssi });
  }
  return out;
}

function csvLine_(r) {
  return [formatLocal_(r.t), r.mac, r.temp.toFixed(2), r.hum.toFixed(2), r.pres.toFixed(2),
    r.volt === null ? '' : r.volt.toFixed(2),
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

/**
 * The page's data. Source: the tablet's share when it is on, otherwise the recorder. The recorder's
 * sensor charts (1 or 7 days) from its day files; the tablet's outdoor panel and the history of the
 * chosen days (historyFor_).
 */
function pageDataFor_(props, now, days, range) {
  var shareOff = props.getProperty('SHARE_OFF') === '1';
  var source = !shareOff && props.getProperty('SHARE_STATUS') ? 'tabletti'
    : props.getProperty('RECORDER_STATUS') ? 'tallentaja' : null;
  var tablet = source === 'tabletti';
  days = tablet ? 1 : Math.min(days, 7);
  var from = now - days * 86400;
  var step = days > 1 ? 1800 : 300;
  // The tablet's page has the panel and the history instead of the recorder's sensor charts
  var rows = tablet ? [] : readRows_(props, from, now, RECORDER_FOLDER);
  var folder = tablet ? shareFolder_(props) : null;
  return {
    version: VERSION,
    now: now,
    days: days,
    step: step,
    source: source,
    shareOff: shareOff,
    names: parseJson_(props.getProperty(tablet ? 'SHARE_NAMES' : 'TAGS')) || {},
    latest: parseJson_(props.getProperty(tablet ? 'SHARE_LATEST' : 'LATEST')) || {},
    status: parseJson_(props.getProperty(tablet ? 'SHARE_STATUS' : 'RECORDER_STATUS')),
    series: downsample_(rows, from, step),
    extremes: extremes_(rows),
    panel: folder ? readPanel_(folder) : null,
    history: folder ? historyFor_(props, folder, now, range || {}) : null
  };
}

/** The tablet's share folder, or null if there is none. */
function shareFolder_(props) {
  try {
    var found = DriveApp.getFolderById(props.getProperty('FOLDER_ID')).getFoldersByName(SHARE_FOLDER);
    return found.hasNext() ? found.next() : null;
  } catch (err) {
    return null;
  }
}

function readPanel_(folder) {
  var files = folder.getFilesByName(PANEL_FILE);
  return files.hasNext() ? parseJson_(files.next().getBlob().getDataAsString('UTF-8')) : null;
}

/** The day after VVVV-KK-PP. */
function nextDay_(day) {
  return localDay_(dayStart_(day) + 30 * 3600);
}

/** Hours {t, avg, min, max, rain} from the month files covering from…to (unix s, hour starts). */
function readHours_(folder, from, to, firstDay) {
  var out = [];
  var month = localDay_(from).slice(0, 7);
  var last = localDay_(to - 1).slice(0, 7);
  if (firstDay && firstDay.slice(0, 7) > month) month = firstDay.slice(0, 7);
  var num = function (s) { return s === '' || s == null ? null : parseFloat(s); };
  for (var guard = 0; guard < 130 && month <= last; guard++) {
    var files = folder.getFilesByName('tunnit-' + month + '.csv');
    if (files.hasNext()) {
      files.next().getBlob().getDataAsString('UTF-8').split(/\r?\n/).forEach(function (line) {
        var p = line.split(';');
        var t = Date.parse(p[0]) / 1000;
        if (p.length < 5 || isNaN(t) || t < from || t >= to) return;
        out.push({ t: t, avg: num(p[1]), min: num(p[2]), max: num(p[3]), rain: num(p[4]) });
      });
    }
    var y = Number(month.slice(0, 4)), m = Number(month.slice(5, 7));
    month = m === 12 ? (y + 1) + '-01' : y + '-' + pad2_(m + 1);
  }
  return out.sort(function (a, b) { return a.t - b.t; });
}

/**
 * History for the days range.from…range.to (VVVV-KK-PP; by default the last 7 days), as in the app:
 * over two weeks per day (mean, lowest, highest; the summary fills days without hours) with daily rain,
 * otherwise about 420 points from the readings where the day files have them and from the hours
 * elsewhere, with hourly rain. {from, to, start, end, daily, bucket, points: [[t, mean, min, max]],
 * rain: [[start, end, mm]], first}.
 */
function historyFor_(props, folder, now, range) {
  var today = localDay_(now);
  var to = DAY_RE.test(range.to || '') ? range.to : today;
  var fromDay = DAY_RE.test(range.from || '') ? range.from : localDay_(now - 6 * 86400);
  if (to > today) to = today;
  if (fromDay > to) { var x = fromDay; fromDay = to; to = x; }
  var start = dayStart_(fromDay);
  if (dayStart_(to) - start > MAX_HISTORY_DAYS * 86400) { start = dayStart_(to) - MAX_HISTORY_DAYS * 86400; fromDay = localDay_(start + 7200); start = dayStart_(fromDay); }
  var end = Math.min(dayStart_(nextDay_(to)), now);
  var first = props.getProperty('SHARE_HOURS_FIRST');
  var hours = readHours_(folder, start, end, first);
  var daily = end - start > DAILY_FROM_S;
  var points = [];
  var rain = [];
  var bucket;
  if (daily) {
    bucket = 86400;
    var days = {};
    hours.forEach(function (h) {
      var d = days[localDay_(h.t)] = days[localDay_(h.t)] || { sum: 0, n: 0, min: Infinity, max: -Infinity, rain: null };
      if (h.avg !== null) { d.sum += h.avg; d.n++; d.min = Math.min(d.min, h.min); d.max = Math.max(d.max, h.max); }
      if (h.rain !== null) d.rain = (d.rain || 0) + h.rain;
    });
    readSummary_(props, fromDay).forEach(function (s) {
      if (s[0] > to) return;
      var d = days[s[0]] = days[s[0]] || { sum: 0, n: 0, min: Infinity, max: -Infinity, rain: null };
      if (!d.n) { d.sum = s[3]; d.n = 1; d.min = s[1]; d.max = s[2]; }
    });
    Object.keys(days).sort().forEach(function (day) {
      var d = days[day], s = dayStart_(day);
      if (d.n) points.push([s + 12 * 3600, r2_(d.sum / d.n), d.min, d.max]);
      if (d.rain > 0) rain.push([s, dayStart_(nextDay_(day)), r2_(d.rain)]);
    });
  } else {
    bucket = Math.max(60, Math.floor((end - start) / HISTORY_POINTS / 60) * 60);
    var raw = readRows_(props, start, end, SHARE_FOLDER).filter(function (r) { return r.mac === OUT_ID; });
    var rawDays = {};
    var acc = {};
    raw.forEach(function (r) {
      rawDays[localDay_(r.t)] = true;
      var b = Math.floor(r.t / bucket);
      var a = acc[b] = acc[b] || [0, 0, Infinity, -Infinity];
      a[0] += r.temp; a[1]++; a[2] = Math.min(a[2], r.temp); a[3] = Math.max(a[3], r.temp);
    });
    Object.keys(acc).forEach(function (b) {
      var a = acc[b];
      points.push([Number(b) * bucket + bucket / 2, r2_(a[0] / a[1]), a[2], a[3]]);
    });
    hours.forEach(function (h) {
      if (h.avg !== null && !rawDays[localDay_(h.t)]) points.push([h.t + 1800, h.avg, h.min, h.max]);
      if (h.rain > 0) rain.push([h.t, h.t + 3600, h.rain]);
    });
    points.sort(function (a, b) { return a[0] - b[0]; });
  }
  return { from: fromDay, to: to, start: start, end: end, daily: daily, bucket: bucket, points: points, rain: rain, first: first };
}

/** Temperature rows {t, mac, temp} between from and to from the day files of the folder. */
function readRows_(props, from, to, folderName) {
  var folder;
  try {
    var root = DriveApp.getFolderById(props.getProperty('FOLDER_ID'));
    var found = root.getFoldersByName(folderName || RECORDER_FOLDER);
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

/** The tablet's outdoor summary from fromDay on: [[day, min, max, mean], ...]. */
function readSummary_(props, fromDay) {
  try {
    var root = DriveApp.getFolderById(props.getProperty('FOLDER_ID'));
    var folders = root.getFoldersByName(SHARE_FOLDER);
    if (!folders.hasNext()) return [];
    var files = folders.next().getFilesByName(SUMMARY_FILE);
    if (!files.hasNext()) return [];
    var out = [];
    files.next().getBlob().getDataAsString('UTF-8').split(/\r?\n/).forEach(function (line) {
      var p = line.split(';');
      if (p.length < 4 || !DAY_RE.test(p[0]) || p[0] < fromDay) return;
      var v = [parseFloat(p[1]), parseFloat(p[2]), parseFloat(p[3])];
      if (v.some(isNaN)) return;
      out.push([p[0], v[0], v[1], v[2]]);
    });
    return out;
  } catch (err) {
    return [];
  }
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
