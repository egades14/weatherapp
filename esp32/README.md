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
  `Lounassaa-tallentaja/fw-N github.com/egades14/weatherapp`. Paikka on vain kortissa, kahden desimaalin
  tarkkuudella.
- **Toipuminen:** Wi-Fi yhdistetään uudelleen kasvavin viivein, vahtikoira käynnistää jumiutuneen kortin
  uudelleen kahdessa minuutissa, ja jos onnistunutta lähetystä ei ole kuuteen tuntiin, kortti käynnistyy
  uudelleen. Jono säilyy.
- **Ei** langatonta päivitystä eikä avoimia verkkopalveluita asetussivun ulkopuolella.

## Käyttöönotto

Ohjeet lisätään vaiheessa 5.
