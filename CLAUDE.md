# Ohjeet Claudelle

Sovellus on Sääasema (aiemmin Lounassää). Paketin nimi `fi.lounassaa.app` ja repo pysyvät ennallaan, koska
paketin vaihto tekisi uuden sovelluksen ilman dataa ja päivityksiä.

Käyttöliittymässä ja nettisivulla laitteesta puhutaan sääasemana, ei tablettina, koska asema voi olla
muukin kuin tabletti. Sisäiset nimet (esim. Drive-kansio `sivu-tabletti`, tietojen `source: 'tabletti'`)
pysyvät, jotta tallennettu data löytyy.

Nämä säännöt koskevat jokaista muutosta tässä repossa, myös ajastettuja tehtäviä. Repo, sen
historia, julkaisut, APK, firmware ja GitHub Pages ovat julkisia.

## Ehdottomat säännöt

1. **Ei paikkatietoja.** Käyttäjien koordinaatteja, osoitteita tai kotia ja mökkiä paljastavia
   paikannimiä ei koskaan laiteta repoon, commit-viesteihin, PR- tai issue-teksteihin,
   julkaisumuistiinpanoihin, APK:hon, firmwareen tai GitHub Pagesiin. Paikka valitaan aina laitteella
   (tabletin paikkahaku, tallentajan asetussivu), eikä koodissa ole oletuspaikkaa. Testit käyttävät
   vain julkisia vertailupaikkoja (Helsinki, Oulu, Sodankylä, Utsjoki). Ravintolasääntöjen kylänimet
   ovat sallittuja.
2. **Ei yksityisiä tietoja.** Henkilökohtaiset korostusnimet, lisensoitu nimipäivälista,
   allekirjoitusavain sekä varmuuskopion ja tallentajan osoitteet ja avaimet eivät kuulu repoon.
   Päiväkirja (`diary`-taulu, `paivakirja.txt`) on lahjan saajan omaa tekstiä: se ei koskaan mene
   varmuuskopioon, Driveen, repoon eikä lokeihin.
3. **Ajastetut tehtävät eivät pushaa main-haaraan**, vaan tekevät PR:n, jonka käyttäjä hyväksyy.

## Ennen jokaista committia

- Aja `tools/privacy-check.sh` tai ota koukku käyttöön: `git config core.hooksPath tools/hooks`.
  Tarkistus etsii koordinaatin näköisiä lukuja sekä yksityisiä sanoja, jotka ovat repon
  ulkopuolella (GitHub-salaisuus `PRIVATE_PATTERNS`, paikallisesti `~/.config/lounassaa/private-patterns`).
- Älä ohita tarkistusta (`--no-verify`). Jos se hälyttää, poista tieto. Julkinen vertailutieto
  merkitään rivikommentilla `privacy:allow`.
- Sama tarkistus ajetaan CI:ssä jokaisessa pushissa ja PR:ssä (`privacy.yml`) sekä ennen
  Android-buildia, jolloin hälytys pysäyttää myös APK:n julkaisun. Testikansioiden lukuja se ei
  tutki, koska testit käyttävät vain julkisia vertailupaikkoja; yksityiset sanat se tutkii niistäkin.
- Jos tietoa on jo päätynyt julkiseksi, kerro käyttäjälle heti.

Tarkempi kuvaus: määrittelyn luku "Pysyvät säännöt".

## Ylläpito

- **Testit:** Android `gradle testDebugUnitTest`, verkkosovellus `node --test web/test/*.test.js`,
  firmwaren ydin `make -C esp32 test`. Firmware käännetään vain CI:ssä (`firmware.yml`).
- **`shared/ruuvi-vectors.json`** on Ruuvi-testivektorien ja arvorajojen ainoa lähde; kaikkien osien
  testit tarkistavat rajansa siitä.
- **`web/Code.gs`:** muuta `VERSION` jokaisessa muutoksessa. Funktio, jonka nimi ei pääty alaviivaan, on
  kutsuttavissa sivulta (`google.script.run`): sellaisen pitää tarkistaa avain, ja testi luettelee sallitut.
  Verkkosovellus päivitetään Googlelle käsin; kerro käyttäjälle aina, kun `Code.gs` tai `Page.html` muuttuu.
- **Sovellus ja nettisivu:** nettisivu toistaa sovelluksen toiminnot soveltuvin osin. Kun sovellusta
  muutetaan, tee sama muutos pyytämättä myös sivulle (tabletin `WebShare`, `web/Code.gs`, `web/Page.html`),
  ellei käyttäjä toisin sano. Sivulle ei viedä henkilötietoja (päiväkirja, arviot, korostusnimet,
  nimipäivät) eikä paikkatietoja, ei myöskään paikasta johdettuja (paikan nimi, auringon ajat,
  yövarjostus, pimeään sidotut revontulet, varoitusten alueet ja tekstit). Käyttäjän päätöksellä sivulle
  eivät tule myöskään sisälämpötila, anturin paristo ja signaali eivätkä tabletin laitevaroitukset.
- **Palaute:** sääaseman ja sivun palautteet tulevat Google Driven tiedostoon `Sääasema-palaute.txt`,
  jonka Claude lukee Google Drive -yhteydellä (hae nimellä). Palaute on kirjoittajan omaa tekstiä: sitä ei
  lainata repoon, commit-viesteihin, julkaisuihin eikä lokeihin, eikä tiedoston tunnusta laiteta repoon.
- **Tiedonsiirron muoto:** tallentajan lähetyksen `format` (nyt 1) kasvaa vain yhteensopimattomissa
  muutoksissa, ja skripti hyväksyy silloin vanhan ja uuden muodon, kunnes kortit on päivitetty.
  Jonotiedostojen otsakkeessa on oma versionsa.
- **Julkaisut:** APK on `build-N` ja julkaistaan testiversiona (prerelease). Vakaaksi (uusin, `releases/latest`)
  build merkitään vain käsin Promote-työnkululla, kun käyttäjä on testannut sen, eikä Claude tee sitä
  pyytämättä: lahjatabletti seuraa vain vakaita. Firmware on `fw-N` eikä koskaan uusin.
- **Kertaluonteinen koodi, poistettava:** anturien vaihtoajan päättely (`RoleFix.kt`, `RoleFixTest.kt` ja
  kutsu `Db.migrateRoles`issa) antaa tietokannan version 8 päivityksessä vanhoille riveille oikeat roolit.
  Sen voi poistaa 27.12.2026 tai milloin tahansa sen jälkeen, kun seuraava versio valmistuu. Poiston jälkeen
  `migrateRoles` antaa vanhoille riveille nykyiset roolit (sama kuin nyt, kun vaihtoa ei löydy).
- **Juurivarmenteet:** `esp32/tools/make_certs.py`; viikoittainen tarkistus kertoo, jos palvelin vaihtaa varmentajaa.
