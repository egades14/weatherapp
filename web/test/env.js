'use strict';
// Runs web/Code.gs in a Node sandbox with in-memory stand-ins for the Apps Script services it uses.

const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const crypto = require('node:crypto');

const WEB = path.join(__dirname, '..');
const ROOT = path.join(WEB, '..');

function iterator(list) {
  let i = 0;
  return { hasNext: () => i < list.length, next: () => list[i++] };
}

class FakeFile {
  constructor(name, content, mime) {
    this.name = name;
    this.content = String(content);
    this.mime = mime;
    this.writes = 0;
  }
  getName() { return this.name; }
  setContent(c) { this.content = String(c); this.writes++; return this; }
  getBlob() { return { getDataAsString: () => this.content }; }
}

class FakeFolder {
  constructor(name) {
    this.name = name;
    this.folders = [];
    this.files = [];
  }
  getName() { return this.name; }
  getFoldersByName(n) { return iterator(this.folders.filter((f) => f.name === n && !f.trashed)); }
  createFolder(n) { const f = new FakeFolder(n); this.folders.push(f); return f; }
  getFilesByName(n) { return iterator(this.files.filter((f) => f.name === n)); }
  createFile(n, c, mime) { const f = new FakeFile(n, c, mime); this.files.push(f); return f; }
  folder(n) { return this.folders.find((f) => f.name === n && !f.trashed); }
  setTrashed(v) { this.trashed = !!v; return this; }
  file(n) { return this.files.find((f) => f.name === n); }
}

/** A fresh sandbox: {gs, props, root, logs}. gs holds Code.gs's globals; nowS_ returns `now` if given. */
function load({ props = {}, now = null, lockFree = true } = {}) {
  const store = Object.assign({}, props);
  const root = new FakeFolder('Lounassää');
  const logs = [];
  const files = {};
  const sandbox = {
    console: { log: (...a) => logs.push(a.join(' ')) },
    PropertiesService: {
      getScriptProperties: () => ({
        getProperty: (k) => (Object.prototype.hasOwnProperty.call(store, k) ? store[k] : null),
        setProperty: (k, v) => { store[k] = String(v); },
        deleteProperty: (k) => { delete store[k]; },
      }),
    },
    DriveApp: {
      getFolderById: (id) => {
        if (id !== 'root-id') throw new Error('Kansiota ei löydy');
        return root;
      },
      getFileById: (id) => {
        if (!files[id]) throw new Error('Tiedostoa ei löydy');
        return files[id];
      },
    },
    LockService: { getScriptLock: () => ({ tryLock: () => lockFree, releaseLock: () => {} }) },
    ContentService: {
      MimeType: { JSON: 'application/json', TEXT: 'text/plain' },
      createTextOutput: (s) => ({
        content: s,
        mime: 'text/plain',
        setMimeType(m) { this.mime = m; return this; },
        getContent() { return this.content; },
      }),
    },
    HtmlService: {
      createHtmlOutputFromFile: (n) => ({ getContent: () => fs.readFileSync(path.join(WEB, n + '.html'), 'utf8') }),
      // A template with the one scriptlet the page uses: <?!= boot ?>
      createTemplateFromFile: (n) => ({
        evaluate() {
          const h = fs.readFileSync(path.join(WEB, n + '.html'), 'utf8').split('<?!= boot ?>').join(String(this.boot));
          return sandbox.HtmlService.createHtmlOutput(h);
        },
      }),
      createHtmlOutput: (h) => ({
        html: h,
        title: '',
        meta: {},
        setTitle(t) { this.title = t; return this; },
        addMetaTag(n, c) { this.meta[n] = c; return this; },
        getContent() { return this.html; },
      }),
    },
    Utilities: { getUuid: () => crypto.randomUUID() },
  };
  vm.createContext(sandbox);
  vm.runInContext(fs.readFileSync(path.join(WEB, 'Code.gs'), 'utf8'), sandbox, { filename: 'Code.gs' });
  if (now !== null) sandbox.nowS_ = () => now;
  return { gs: sandbox, props: store, root, logs, files, FakeFile };
}

/** Objects from the sandbox as plain objects of this realm, for deepStrictEqual. */
function plain(x) {
  return JSON.parse(JSON.stringify(x));
}

function post(gs, body) {
  const out = gs.doPost({ postData: { contents: JSON.stringify(body) } });
  return JSON.parse(out.getContent());
}

module.exports = { load, plain, post, ROOT, WEB };
