# Sääasema

Seinälle kiinnitettävä säänäyttö (Galaxy Tab A11+), aiemmin nimeltään Lounassää. Lukee RuuviTag-anturit Bluetooth LE:llä.

Tämä on laitetestiversio: oikeudet, taustapalvelu, anturien tallennus, näytönsäästäjä ja yösammutus.
Pakettinimi: `fi.lounassaa.app`.

APK:t löytyvät Releases-sivulta (`build-N`). Uusi build syntyy jokaisesta `main`-haaran pushista, joka
koskee muutakin kuin kansioita `esp32/` ja `web/`.

## Rakenne

| Kansio | Sisältö |
| --- | --- |
| `app/` | Android-sovellus |
| `config/` | ravintolasäännöt ja viikon lounaslistat, joita tabletti hakee |
| `web/` | Google Apps Script -verkkosovellus: tabletin varmuuskopiot, myöhemmin kotitallentajan vastaanotto ja verkkosivu |
| `esp32/` | kotitallentajan firmware (tulossa) |
| `shared/` | kaikkien osien yhteiset testivektorit ja arvorajat |
| `tools/` | yksityisyystarkistus ja git-koukut |
| `design/` | sovelluksen kuvake |

Ennen committia: `tools/privacy-check.sh` (säännöt: `CLAUDE.md`).
