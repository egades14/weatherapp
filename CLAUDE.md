# Ohjeet Claudelle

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
3. **Ajastetut tehtävät eivät pushaa main-haaraan**, vaan tekevät PR:n, jonka käyttäjä hyväksyy.

## Ennen jokaista committia

- Aja `tools/privacy-check.sh` tai ota koukku käyttöön: `git config core.hooksPath tools/hooks`.
  Tarkistus etsii koordinaatin näköisiä lukuja sekä yksityisiä sanoja, jotka ovat repon
  ulkopuolella (GitHub-salaisuus `PRIVATE_PATTERNS`, paikallisesti `~/.config/lounassaa/private-patterns`).
- Älä ohita tarkistusta (`--no-verify`). Jos se hälyttää, poista tieto. Julkinen vertailutieto
  merkitään rivikommentilla `privacy:allow`.
- Sama tarkistus ajetaan CI:ssä jokaisessa pushissa ja PR:ssä (`privacy.yml`) sekä ennen
  Android-buildia, jolloin hälytys pysäyttää myös APK:n julkaisun.
- Jos tietoa on jo päätynyt julkiseksi, kerro käyttäjälle heti.

Tarkempi kuvaus: määrittelyn luku "Pysyvät säännöt".
