# Lounasdata

Sovellus hakee nämä tiedostot `main`-haarasta (raw.githubusercontent.com). Muutokset tulevat tabletille ilman sovelluspäivitystä.

## restaurants.json – ravintolat ja kiinteät tiedot

Kausi, viikonpäivät, kellonajat ja hinta. Sovelluksen mukana on varakopio `app/src/main/assets/restaurants.json`, jonka on oltava **täsmälleen sama** kuin tämä tiedosto (yksikkötesti tarkistaa).

- `seasons[].days`: `ma`, `ti`, `ke`, `to`, `pe`, `la`, `su`, väli `ma-pe` tai lista `ma,ke`
- `exceptions[]`: `{"date": "2026-12-31", "hours": "12–15"}` tai `{"date": "...", "closed": true}`
- `unverified: true` = tiedot tarkistamatta, piilossa oletuksena
- `publishesMenu: true` = ravintola julkaisee päiväkohtaisen listan omalla sivullaan (`menuUrl`); ajastettu tehtävä tarkistaa nämä uudelleen maanantaina klo 12, jos lista puuttuu
- `menu: {"type": "html", "url": ...}` = sovellus lukee päivän ruoan itse sivulta muotoa "Ti 2.12.2025 Kana & Riisi" (varalla, jos menus.json-tiedostossa ei ole päivää)
- uusi `id` ilmestyy käyttäjän asetuksiin piilotettuna ja merkittynä uudeksi
- `id`-arvoja ei muuteta, koska käyttäjän järjestys ja piilotukset on tallennettu niillä

## menus.json – päivien ruokalajit

```json
{
  "schema": 1,
  "updated": "2026-11-30T08:05:00+02:00",
  "menus": {
    "kalakauppa": {
      "source": "https://martinmaki.net/kahden-tunturin-kalakauppa/",
      "days": { "2026-11-30": "Kalakeitto · Lihapullat ja perunamuusi" }
    }
  }
}
```

- avain on ravintolan `id` restaurants.json-tiedostosta
- `days`: päivämäärä (YYYY-MM-DD) → päivän ruokalajit yhtenä lyhyenä rivinä, eri ruoat ` · `-merkillä erotettuna
- vain ravintolan omasta julkaisusta luettu lista, ei arvauksia
- menneet päivät poistetaan; sovellus ei näytä niitä muutenkaan
