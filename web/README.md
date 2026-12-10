# Google Apps Script -verkkosovellus

Kansiossa on Lounassään Apps Script -verkkosovellus (`Code.gs`). Nyt se vastaanottaa tabletin
varmuuskopiot; kotitallentajan lukemien vastaanotto ja verkkosivu lisätään myöhemmin samaan
sovellukseen. Koodi oli aiemmin kansiossa `backup/` nimellä `apps-script.gs`. Jos skripti on jo
käytössä, siirto ei vaadi toimia, koska koodi on sama.

## Varmuuskopiointi Google Driveen

Tabletti lähettää varmuuskopiot pienelle Google Apps Script -verkkosovellukselle, joka kirjoittaa ne
Drive-kansioon. Sovellus ajetaan kansioon kirjoitusoikeudet omaavan Google-tilin tunnuksilla, joten
tabletin ei tarvitse kirjautua Driveen.

### Mitä lähetetään

Joka yö kello 3 jälkeen (epäonnistuessa uusi yritys tunnin välein):

- `mittaukset-VVVV-KK-PP.csv`: päättyneen vuorokauden kaikki anturilukemat
- `loki-VVVV-KK-PP.csv`: saman vuorokauden tapahtumat ja virheet
- `tila.json`: versio, anturit, laitteen ilmoitukset, viimeisimmät virheet ja asetukset (korvataan joka kerta)

Päiväkohtaisia tiedostoja ei koskaan korvata, joten virheellinen data ei voi pilata vanhoja varmuuskopioita.
Ensimmäisellä kerralla lähetetään enintään 30 edellistä päivää, 14 päivää kerrallaan.
Tiedostot menevät kansion alikansioon, jonka nimi on tabletin asetuksissa (oletus "tabletti").

### Käyttöönotto

1. Luo Driveen kansio (tai käytä jaettua kansiota, johon sinulla on muokkausoikeus). Kopioi kansion
   osoitteesta tunnus: `https://drive.google.com/drive/folders/TÄMÄ_OSA`.
2. Avaa https://script.google.com ja luo uusi projekti. Liitä tiedoston `Code.gs` sisältö
   editoriin ja tallenna.
3. Project Settings → Script properties → lisää
   - `FOLDER_ID` = kansion tunnus
   - `KEY` = pitkä satunnainen salasana (keksi itse; sama tulee tablettiin)
4. Deploy → New deployment → tyyppi Web app
   - Execute as: **Me**
   - Who has access: **Anyone**
   - Hyväksy käyttöoikeudet (Drive). Kopioi Web app URL (`https://script.google.com/macros/s/…/exec`).
5. Tabletilla: Asetukset → Varmuuskopio → Varmuuskopion asetukset: osoite, avain ja laitteen kansion
   nimi. Paina Varmuuskopioi nyt ja tarkista, että tiedostot ilmestyvät kansioon.

Osoite ja avain tallentuvat vain tablettiin; niitä ei ole tässä julkisessa repossa. "Anyone"-pääsy
tarkoittaa, että osoitteen tietävä voi lähettää pyyntöjä, mutta ilman avainta skripti hylkää ne.

### Kansion vaihto ennen luovutusta

Vaihda skriptin `FOLDER_ID` jaetun kansion tunnukseksi (tai tee uusi skripti saajan kanssa jaettuun
kansioon) ja päivitä tabletin asetukset, jos osoite tai avain muuttuu. Laitteen kansion nimen voi
vaihtaa, jolloin uudet tiedostot menevät uuteen alikansioon.
