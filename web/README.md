# Google Apps Script -verkkosovellus

Kansiossa on Sääaseman (aiemmin Lounassää) Apps Script -verkkosovellus. Sama sovellus

- vastaanottaa tabletin varmuuskopiot (alla),
- vastaanottaa kotitallentajan lukemat, tilan ja sääennusteen ja tallentaa lukemat Driveen,
- näyttää verkkosivun, jolta säätiedot näkee puhelimella. Tabletin jakaessa sivu toistaa tabletin
  päivänäkymän ulkoilmatiedot ja historian (alla).

| Tiedosto | Sisältö |
| --- | --- |
| `Code.gs` | palvelinkoodi; versio on muuttujassa `VERSION` |
| `Page.html` | verkkosivu |
| `appsscript.json` | projektin asetukset clasp-työkalua varten |
| `.claspignore` | rajaa clasp-viennin kolmeen yllä olevaan tiedostoon |
| `test/` | testit: `node --test web/test/*.test.js` (Node.js 22, ei paketteja) |
| `test/preview.js` | sivu esimerkkidatalla selaimeen ilman Googlea: `node web/test/preview.js esikatselu.html` |

Koodi oli aiemmin kansiossa `backup/` nimellä `apps-script.gs`.

### Skriptin ominaisuudet

| Ominaisuus | Asettaja | Sisältö |
| --- | --- | --- |
| `FOLDER_ID` | sinä | Drive-kansion tunnus |
| `KEY` | sinä | tabletin varmuuskopioavain |
| `RECORDER_KEY` | `luoAvaimet` | tallentajan avain, joka annetaan tallentajan asetussivulla |
| `VIEW_KEY` | `luoAvaimet` | sivun avain; sivun osoite on verkkosovelluksen osoite ja perään `?k=` ja avain |
| `TAGS` | sinä, valinnainen | anturien nimet JSONina, esimerkiksi `{"C2:3A:1B:00:11:22": "Ulkona"}` |
| `LATEST`, `RECORDER_STATUS`, `FORECAST` | skripti | uusimmat lukemat, tallentajan tila ja ennuste |
| `FEEDBACK_FILE_ID` | sinä | palautetiedoston tunnus (Driven tiedosto `Sääasema-palaute.txt`) |
| `FEEDBACK_COUNT` | skripti | päivän palautteiden määrä (enintään 30 päivässä) |

Editorin Suorita-valikossa on kaksi apufunktiota: `luoAvaimet` luo puuttuvat avaimet ja näyttää ne
suorituslokissa, ja `tarkistaAsetukset` tarkistaa asetukset ja luo tallentajan kansion.

### Päivitys

Kotitallentajan käyttöönotto ja skriptin päivitys: [esp32/README.md](../esp32/README.md#käyttöönotto),
kohta 3. Päivitä aina sekä `Code.gs` että `Page.html` ja tee käyttöönotosta uusi versio, jolloin osoite
pysyy samana. Sivun alareunassa näkyy käytössä oleva versio (`VERSION`).

### Palaute (web-9, build 144)

Sääaseman asetusten Palaute-osiosta ja sivun alalaidasta voi kirjoittaa palautetta (enintään 2000
merkkiä). Asema lähettää sen varmuuskopion avaimella (`action: "feedback"`, kirjoitusaika mukana; ilman
yhteyttä palaute odottaa asemalla ja lähtee myöhemmin), sivu kutsuu `palaute(sivun avain, teksti)`.
Skripti lisää palautteen tiedoston `FEEDBACK_FILE_ID` loppuun: aika ja lähde (`sääasema build N` tai
`nettisivu`) omalle rivilleen ja teksti sisennettynä sen alle. Tiedosto on luotu Clauden Google Drive
-yhteydellä, jotta Claude voi lukea sen; sen tunnus ei kuulu repoon.

### Kotitallentajan tiedostot

Lukemat menevät Drive-kansion alikansioon `tallentaja` päiväkohtaisiin tiedostoihin
`mittaukset-VVVV-KK-PP.csv`. Sarakkeet ovat samat kuin tabletin varmuuskopiossa; aika on Suomen aikaa
UTC-poikkeamineen (esimerkiksi `2026-12-10T21:53:00+02:00`), jotta kesäajan päättymisen kahdesti
toistuva tunti pysyy yksiselitteisenä. Rivejä vain lisätään, ja sama aika ja anturi tallentuu vain kerran.

### Tabletin jako sivulle (web-4, build 137)

Tabletti lähettää samalla osoitteella ja avaimella kuin varmuuskopion (`KEY`) 5 minuutin välein uudet
ulkolukemat (ilman tabletin merkitsemiä virhehyppyjä; sisälukemia ei buildista 138 alkaen lähetetä
lainkaan, eikä buildista 140 alkaen anturin pariston jännitettä ja signaalin voimakkuutta) ja kerran vuorokaudessa
ulkolämpötilan yhteenvedon jokaisesta päättyneestä päivästä. Tauon jälkeen ja lisäksi kerran
vuorokaudessa tabletti lähettää viimeiset 10 päivää uudelleen (build 139; RuuviTagin muistin pituus),
jotta muistista jälkikäteen paikatut lukemat tulevat sivulle; skripti ohittaa rivit, jotka sillä jo on. Ne menevät alikansioon `sivu-tabletti`:
päivätiedostot `mittaukset-VVVV-KK-PP.csv` kuten tallentajalla ja `yhteenveto.csv`
(`paiva;alin;ylin;keskiarvo`, korvataan joka kerta). Ulkoanturin osoitteen sijaan rivit käyttävät kiinteää
tunnusta `00:00:00:00:00:01`, joten sarja jatkuu anturin vaihtuessa.
Web-6 ja build 141: jokaisessa lähetyksessä on myös ulkoilmapaneeli, joka tallentuu tiedostoon
`paneeli.json`: päivänäkymän ulkoilmagraafin yläpuolen arvot (viime yön alin, ensi yön ennuste, päivän
ylin, ennuste nyt sateineen, sadeteksti) ja graafin 24 + 24 tuntia (mittaukset 5 minuutin keskiarvoina,
ennuste silloin ja nyt, ennustettu sade lajeittain, havaittu sade) sekä paikan voimassa olevat
säävaroitukset (nimi, taso, alku ja loppu; ei alueita eikä tekstejä, koska ne kertoisivat paikan).
Lisäksi tabletti lähettää ulkolämpötilan (keskiarvo, alin, ylin) ja havaitun sateen tunneittain
kuukausitiedostoihin `tunnit-VVVV-KK.csv` (`tunti;keskiarvo;alin;ylin;sade`; uusi arvo korvaa saman tunnin
vanhan): ensin koko historian kuukausi kerrallaan, sitten uudet tunnit ja kerran vuorokaudessa viimeiset
10 päivää uudelleen. `SHARE_HOURS_FIRST` on tuntihistorian ensimmäinen päivä.

Sivu näyttää tabletin tiedot, kun jako on päällä (muuten tallentajan): Ulkona (uusin lukema ja paneelin
arvot), Säävaroitukset (jos on), Lämpötila (paneelin graafi) ja Historia, jossa voi valita 7, 30 tai 365
vuorokautta tai minkä tahansa päivämäärävälin (`pageData(avain, 1, alku, loppu)`; sivun osoitteessa
`&a=VVVV-KK-PP&b=VVVV-KK-PP`). Kuten sovelluksessa, yli kahden viikon väli näytetään vuorokausittain
(keskiarvo ja alin–ylin, sademäärä vuorokaudessa), lyhyempi noin 420 pisteenä päivätiedostojen
lukemista ja muuten tuntitiedoista. Sivulle ei tule mitään paikasta johdettua: ei paikan nimeä,
auringon aikoja, yövarjostusta eikä pimeään sidottuja revontulia. Jos `VIEW_KEY` puuttuu, ensimmäinen jako luo sen. Vastauksessa on sivun
avain, ja tabletti näyttää sivun linkin asetuksissa (Nettisivu). Tabletin "Lopeta jako" asettaa
`SHARE_OFF`, jolloin sivu ei näytä tabletin tietoja; "Poista tiedot nettisivulta" siirtää kansion
roskakoriin, poistaa `SHARE_*`-ominaisuudet ja lopettaa jaon. Päiväkirja ei koskaan lähde tabletista.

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
Tabletin sääarviot (ikävä, ookoo, hyvä; build 129) lähetetään päivittäin tiedostona `arviot-VVVV-KK-PP.csv`
(aika;jakson_paiva;jakso;arvio;sanana), jos päivänä annettiin arvioita.
Jos tabletti paikkaa jo lähetetyn päivän aukon anturin omasta muistista, päivän paikatut rivit lähetetään
tiedostona `mittaukset-VVVV-KK-PP-paikkaus.csv` (samat sarakkeet, jännite ja signaali tyhjinä). Se korvataan,
jos samaan päivään tulee myöhemmin lisää, joten siinä ovat aina kaikki päivän paikatut rivit.
Ensimmäisellä kerralla lähetetään enintään 30 edellistä päivää, 14 päivää kerrallaan.
Tiedostot menevät kansion alikansioon, jonka nimi on tabletin asetuksissa (oletus "sääasema"; ennen buildia 142 "tabletti").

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
