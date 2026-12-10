# Kotitallentajan firmware

Seeed Studio XIAO ESP32C3 -kortin laiteohjelmisto: kuuntelee RuuviTageja, hakee sääennusteen ja lähettää
tiedot Apps Script -verkkosovellukselle (`web/`). Tulossa vaiheessa 3: PlatformIO-projekti, testit,
osiotaulu ja asennussivu.

Muutokset tähän kansioon eivät käynnistä Android-buildia. Firmwaren julkaisut ovat muotoa `fw-N`, eikä
niitä koskaan merkitä uusimmiksi, koska tabletin päivitystarkistus käyttää `releases/latest`-osoitetta.
