# Kotitallentajan firmware

Seeed Studio XIAO ESP32C3 -kortin laiteohjelmisto. Kortti kuuntelee RuuviTageja, tallentaa jokaisesta
anturista yhden lukeman minuutissa flash-muistin jonoon ja lähettää jonon viiden minuutin välein
Apps Script -verkkosovellukselle (`web/`). Jos asetussivulla on annettu paikka, kortti hakee myös
MET Norwayn sääennusteen ja lähettää sen samalla. Käyttöönotto: [alla](#käyttöönotto).

## Rakenne

| Polku | Sisältö |
| --- | --- |
| `src/core/` | alustasta riippumaton ydin: Ruuvi-purku, minuuttinäyte, jono, lähetettävä JSON, ennusteen poiminta, asetusten jäsennys |
| `src/main.cpp` | Bluetooth-kuuntelu, ajastus, lähetys ja vahtikoira |
| `src/net.cpp` | Wi-Fi, NTP-kello ja HTTPS (Google ja MET Norway) |
| `src/portal.cpp` | asetussivu kortin omassa tukiasemassa |
| `src/certs.h` | luotetut juurivarmenteet, tuotettu skriptillä `tools/make_certs.py` |
| `test/native/` | ytimen testit tietokoneella: `make test` |
| `site/index.html` | ESP Web Tools -asennussivu (GitHub Pages) |
| `partitions.csv` | 4 Mt:n flash: sovellus ja noin 2 Mt jonolle |

## Käännös ja julkaisu

- `make test` kääntää ytimen testit g++:lla osoite- ja määrittelemättömän käytöksen tarkistimin.
  ArduinoJson haetaan GitHubista samana versiona kuin `platformio.ini` lukitsee.
- `pio run -e xiao` kääntää firmwaren. Versio tulee ympäristömuuttujasta `FW_VERSION`, paikallisesti `dev`.
- CI (`.github/workflows/firmware.yml`) ajaa testit ja varmenneketjujen tarkistuksen, kääntää firmwaren,
  julkaisee sen nimellä `fw-N` ja päivittää asennussivun. Julkaisua `fw-N` ei koskaan merkitä uusimmaksi,
  koska tabletin päivitystarkistus ja APK:n pysyvä linkki käyttävät `releases/latest`-osoitetta.
- Asennussivun levykuvat eivät kirjoita asetusten (NVS) eivätkä jonon päälle, joten päivitys säilyttää ne.
- Varmenneketjut tarkistetaan myös joka maanantai. Jos tarkistus epäonnistuu, palvelin on vaihtanut
  varmentajaa: lisää uusi juuri `tools/make_certs.py`-tiedostoon, aja se ja käännä uusi firmware.

## Toiminta

- **Kuuntelu:** passiivinen Bluetooth-haku, 60 ms jokaisesta 320 ms:sta. Vain Ruuvin datamuoto 5 ja
  mahdolliset arvot (samat rajat kuin sovelluksessa, `shared/ruuvi-vectors.json`).
- **Minuuttinäyte:** jokaisen anturin minuutin viimeisin lähetys. Ennen kuin kello on saatu verkosta,
  näytteet odottavat muistissa enintään kuusi tuntia.
- **Jono:** 300 rivin segmenttitiedostoja LittleFS:ssä, enintään 48 000 riviä eli yli kaksi viikkoa kahdelta
  anturilta. Segmentti poistetaan vasta, kun verkkosovellus on vastannut ok.
- **Lähetys:** viiden minuutin välein, yksi segmentti pyyntöä kohden; katkon jälkeen jono puretaan
  30 sekunnin välein. Mukana tila: versio, käynnissäoloaika, käynnistyksen syy, Wi-Fi-signaali, muisti,
  jonon pituus, pudotetut ja hylätyt lukemat, ennusteen tila ja viimeisin virhe.
- **Ennuste:** tunnin välein (ei ennen MET:n Expires-aikaa), If-Modified-Since-otsakkeella, tunnisteella
  `Saaasema-tallentaja/fw-N github.com/egades14/weatherapp`. Paikka on vain kortissa, kahden desimaalin
  tarkkuudella.
- **Toipuminen:** Wi-Fi yhdistetään uudelleen kasvavin viivein, vahtikoira käynnistää jumiutuneen kortin
  uudelleen kahdessa minuutissa, ja jos onnistunutta lähetystä ei ole kuuteen tuntiin, kortti käynnistyy
  uudelleen. Jono säilyy.
- **Ei** langatonta päivitystä eikä avoimia verkkopalveluita asetussivun ulkopuolella.

## Käyttöönotto

Aikaa kuluu noin tunti. Tarvitset tietokoneen, jossa on Chrome tai Edge (Android-laitteen Chromekin
käy), ja pääsyn Apps Script -projektiin, joka nyt vastaanottaa tabletin varmuuskopiot.

### 1. Hankinnat

- [Seeed Studio XIAO ESP32C3](https://openelab.io/fi/products/seeed-studio-xiao-esp32c3); antenni on mukana.
- USB-C-kaapeli, joka siirtää dataa (pelkkä latauskaapeli ei käy), ja mikä tahansa USB-laturi.
- RuuviTagit asennuspaikkaan. Tallentaja ei kuule tabletin kodin antureita.
- Asennuspaikkaan 2,4 GHz:n Wi-Fi-verkko; suositus on reitittimen vieras- tai IoT-verkko.

### 2. GitHub Pages (kerran)

1. Repossa **Settings → Pages → Build and deployment → Source: GitHub Actions**.
2. **Actions → Firmware → Run workflow** (main). Ajo julkaisee asennussivun osoitteeseen
   <https://egades14.github.io/weatherapp/>.

### 3. Apps Script

1. Avaa <https://script.google.com> ja projekti, joka vastaanottaa tabletin varmuuskopiot.
2. Korvaa tiedoston `Code.gs` sisältö repon tiedostolla [`web/Code.gs`](../web/Code.gs).
3. Lisää HTML-tiedosto (**Tiedostot +** → **HTML**; englanniksi Files + → HTML), nimeä se `Page` ja liitä siihen
   [`web/Page.html`](../web/Page.html). Tallenna.
4. Valitse ylhäältä funktio **tarkistaAsetukset** ja paina **Suorita** (Run). Hyväksy pyydetyt käyttöoikeudet.
   Suoritusloki näyttää kansion ja luo alikansion `tallentaja`.
5. Suorita samoin **luoAvaimet**. Kopioi lokista talteen tallentajan avain (`RECORDER_KEY`) ja sivun avain
   (`VIEW_KEY`), esimerkiksi salasanojen hallintaan. Avaimet ovat vain skriptin ominaisuuksissa.
6. **Ota käyttöön → Hallinnoi käyttöönottoja →** kynä **→ Versio: Uusi versio → Ota käyttöön** (Deploy →
   Manage deployments → Edit → Version: New version → Deploy). Osoite
   (`…/exec`) pysyy samana, joten tabletin asetuksiin ei tarvitse koskea.
7. Avaa selaimessa verkkosovelluksen osoite ja perään `?k=` ja sivun avain. Sivulla pitäisi lukea
   ”Lukemia ei ole vielä lähetetty”, tai siinä näkyvät tabletin tiedot, jos tabletin jako on päällä
   (build 137, ks. [web/README.md](../web/README.md)).
8. Tarkista tabletilta, että varmuuskopio toimii edelleen (Asetukset → Varmuuskopioi nyt).

Vaihtoehto käsin liittämiselle on [clasp](https://github.com/google/clasp): kansioon `web` tiedosto
`.clasp.json`, jossa on `{"scriptId": "<projektin tunnus>", "rootDir": "."}`, ja sitten `clasp push`.
Vaihe 6 tehdään silti editorissa. `.clasp.json` ei mene repoon.

### 4. Firmware

1. Kiinnitä antenni kortin U.FL-liittimeen.
2. Kytke kortti tietokoneeseen ja avaa asennussivu <https://egades14.github.io/weatherapp/>.
3. **Asenna** → valitse kortin sarjaportti → valitse **Erase device** → **Install**.
4. Jos korttia ei löydy: irrota kaapeli, pidä B-painiketta (BOOT) pohjassa, kytke kaapeli ja päästä irti.

### 5. Asetukset

1. Uusi kortti avaa avoimen Wi-Fi-tukiaseman **Saaasema-tallentaja**. Yhdistä siihen samalla
   tietokoneella, niin avaimen voi liittää Apps Scriptin lokista. Jos asetussivu ei aukea, mene osoitteeseen
   <http://192.168.4.1/>.
2. Täytä kentät:
   - **Wi-Fi-verkko ja salasana.**
   - **Verkkosovelluksen osoite:** sama `…/exec`-osoite kuin tabletin varmuuskopiolla.
   - **Tallentajan avain:** `RECORDER_KEY`.
   - **Anturit:** jätä aluksi tyhjäksi. Sivun alaosassa näkyvät kortin kuulemat RuuviTagit; päivitä sivu
     hetken päästä. Kun omat anturit ovat tiedossa, rajaa naapurin Ruuvit pois kirjoittamalla omien MAC-osoitteet.
   - **Ennusteen paikka:** leveys- ja pituusaste, esimerkiksi karttasovelluksesta kopioituna. Kortti
     pyöristää ne noin kilometrin tarkkuuteen, eikä paikka lähde Googlelle eikä repoon.
3. **Tallenna ja käynnistä uudelleen.** Asetussivun saa myöhemmin auki pitämällä BOOT-painiketta
   pohjassa viisi sekuntia, kun kortti on käynnissä. Sivu sulkeutuu viiden minuutin kuluttua.

### 6. Tarkistus

1. Noin kuuden minuutin kuluttua sivulla näkyvät lukemat, ja Tallentaja-osiossa on viimeisin yhteys,
   firmwaren versio ja Wi-Fi-signaali. Driven kansioon `tallentaja` ilmestyy päivän tiedosto.
2. Nimeä anturit: skriptin ominaisuus `TAGS`, esimerkiksi `{"C2:3A:1B:00:11:22": "Ulkona", "D1:00:00:00:00:02": "Sisällä"}`.
   Sivu näyttää MAC-osoitteet niin kauan kuin nimiä ei ole.
3. Lisää sivu puhelimen kotinäytölle.
4. Koeajo: anna kortin olla viikko tabletin vieressä samoilla antureilla ja vertaa Driven kansioita
   `tallentaja` ja `tabletti`.

### 7. Siirto toiseen kotiin

1. Lisää uuden paikan nimi ja koordinaatit kahden desimaalin tarkkuudella GitHubin salaisuuteen
   `PRIVATE_PATTERNS`, jotta ne eivät koskaan päädy repoon.
2. Kytke kortti virtaan uudessa paikassa ja avaa asetussivu BOOT-painikkeella (5 s): Wi-Fi, anturit
   ja ennusteen paikka.
3. Päivitä `TAGS` uusien anturien MAC-osoitteilla ja anna sivun osoite toiselle käyttäjälle.

### Vianetsintä

| Oire | Syy ja korjaus |
| --- | --- |
| Sivu on tyhjä | Osoitteesta puuttuu `?k=` ja sivun avain, tai avain on väärä. |
| ”Tallentaja ei ole lähettänyt lukemia” | Katso Tallentaja-osion virhe. Jos yhteyttä ei ole lainkaan, avaa asetussivu (BOOT 5 s): sen alaosassa on viimeisin virhe. |
| Virhe ”lähetys: väärä avain” | Tallentajan avain ei vastaa ominaisuutta `RECORDER_KEY`. Kirjoita se uudelleen asetussivulla. |
| Virhe ”RECORDER_KEY puuttuu” | Suorita `luoAvaimet` editorissa. |
| Ennuste puuttuu | Paikka puuttuu asetuksista, tai Tallentaja-osiossa on ennusteen virhe. Yli kuusi tuntia vanha ennuste piilotetaan. |
| ”Lähettämättä” kasvaa | Verkko tai Google ei vastaa. Jono säilyy yli kaksi viikkoa ja purkautuu itsestään. |
| ”Edellinen käynnistys: task_wdt” tai ”brownout” | Ohjelma jumiutui ja vahtikoira käynnisti sen uudelleen, tai virta notkahti: kokeile toista laturia tai kaapelia. Toistuessa kerro kehittäjälle. |
| Asennussivu ei löydä korttia | Datakaapeli ja BOOT-painike kytkettäessä. iPhone ja iPad eivät käy. |

Lisätietoja saa USB-sarjalokista (115 200 baudia): kortti kirjoittaa sinne jokaisen lähetyksen ja virheen.

**Päivitys:** avaa asennussivu, **Asenna** ja jätä **Erase device** valitsematta. Asetukset ja lähettämättömät
lukemat säilyvät.
