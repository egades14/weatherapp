/**
 * Lounassää – varmuuskopioiden vastaanotto Google Driveen.
 *
 * Verkkosovellus, joka ajetaan kansion omistajan (tai muokkausoikeuden haltijan) tunnuksilla ja
 * kirjoittaa tabletin lähettämät tiedostot kansioon. Tabletti tarvitsee vain sovelluksen osoitteen ja
 * salaisen avaimen. Ohjeet: backup/README.md.
 *
 * Skriptin ominaisuudet (Project Settings → Script properties):
 *   FOLDER_ID  Drive-kansion tunnus (kansion osoitteen loppuosa)
 *   KEY        salainen avain, sama kuin tabletin asetuksissa
 */

function doPost(e) {
  try {
    var props = PropertiesService.getScriptProperties();
    var req = JSON.parse(e.postData.contents);
    if (!req.key || req.key !== props.getProperty('KEY')) return reply({ ok: false, error: 'väärä avain' });
    var name = String(req.name || '');
    if (!/^[\w.\-äöåÄÖÅ]{1,80}$/.test(name)) return reply({ ok: false, error: 'kelvoton nimi' });
    var device = String(req.device || 'tabletti').replace(/[^\w\-äöåÄÖÅ ]/g, '').slice(0, 40) || 'tabletti';

    var root = DriveApp.getFolderById(props.getProperty('FOLDER_ID'));
    var folders = root.getFoldersByName(device);
    var folder = folders.hasNext() ? folders.next() : root.createFolder(device);

    var existing = folder.getFilesByName(name);
    if (existing.hasNext()) {
      var file = existing.next();
      // Only files meant to be replaced (status) are overwritten; daily files are never changed
      if (req.replace) {
        file.setContent(String(req.content || ''));
        return reply({ ok: true, replaced: true });
      }
      return reply({ ok: true, kept: true });
    }
    folder.createFile(name, String(req.content || ''), name.match(/\.json$/) ? 'application/json' : 'text/csv');
    return reply({ ok: true, created: true });
  } catch (err) {
    return reply({ ok: false, error: String(err) });
  }
}

function reply(obj) {
  return ContentService.createTextOutput(JSON.stringify(obj)).setMimeType(ContentService.MimeType.JSON);
}
