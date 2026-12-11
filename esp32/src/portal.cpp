#include "portal.h"

#include <DNSServer.h>
#include <WebServer.h>
#include <WiFi.h>

#include <algorithm>
#include <vector>

#include "core/text.h"
#include "log.h"

#ifndef FW_VERSION
#define FW_VERSION "dev"
#endif

namespace portal {

static const char* AP_NAME = "Lounassaa-tallentaja";
static WebServer gServer(80);
static DNSServer gDns;
static Config* gCfg = nullptr;
static std::function<std::string()> gStatus;
static bool gActive = false;
static uint64_t gNow = 0;
static uint64_t gStarted = 0;
static uint64_t gLastRequest = 0;
static uint64_t gRestartAt = 0;
static uint32_t gTimeout = 0;

struct Form {
  std::string ssid;
  std::string url;
  std::string macs;
  std::string place;
};

static std::string esc(const std::string& s) {
  return lq::htmlEscape(s);
}

static std::string head() {
  return "<!DOCTYPE html><html lang=\"fi\"><head><meta charset=\"utf-8\">"
         "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
         "<title>Lounassää-tallentaja</title><style>"
         "body{font-family:system-ui,sans-serif;max-width:36rem;margin:0 auto;padding:1rem;line-height:1.45;"
         "color:#1d1d1f;background:#fff}h1{font-size:1.4rem}h2{font-size:1.1rem;margin-top:2rem}"
         "label{display:block;margin-top:1.1rem;font-weight:600}"
         "input,textarea{width:100%;box-sizing:border-box;font:inherit;padding:.55rem;border:1px solid #999;"
         "border-radius:6px}small{display:block;color:#555;margin-top:.2rem}"
         "button{margin-top:1.5rem;font:inherit;font-weight:600;padding:.7rem 1.2rem;border:0;border-radius:6px;"
         "background:#0b57d0;color:#fff}.err{color:#b3261e;font-weight:600}.ok{color:#146c2e;font-weight:600}"
         "table{border-collapse:collapse}td,th{padding:.25rem .8rem .25rem 0;text-align:left;font-size:.95rem}"
         "</style></head><body><h1>Lounassää-tallentaja</h1>";
}

static std::string networksHtml() {
  int n = WiFi.scanComplete();
  if (n == WIFI_SCAN_FAILED) WiFi.scanNetworks(true);
  if (n <= 0) return "";
  std::vector<std::pair<int, std::string>> nets;
  for (int i = 0; i < n; i++) {
    std::string ssid = WiFi.SSID(i).c_str();
    if (ssid.empty()) continue;
    bool seen = false;
    for (size_t j = 0; j < nets.size(); j++) seen = seen || nets[j].second == ssid;
    if (!seen) nets.push_back(std::make_pair((int)WiFi.RSSI(i), ssid));
  }
  std::sort(nets.begin(), nets.end(), [](const std::pair<int, std::string>& a, const std::pair<int, std::string>& b) {
    return a.first > b.first;
  });
  std::string s = "<datalist id=\"nets\">";
  for (size_t i = 0; i < nets.size(); i++) s += "<option value=\"" + esc(nets[i].second) + "\">";
  return s + "</datalist>";
}

static std::string formPage(const Form& f, const std::string& message, bool error) {
  bool hasPass = gCfg->pass.length() > 0;
  bool hasKey = gCfg->key.length() > 0;
  std::string s = head();
  if (!message.empty()) s += std::string("<p class=\"") + (error ? "err" : "ok") + "\">" + esc(message) + "</p>";
  s += "<form method=\"post\" action=\"/save\">";
  s += "<label for=\"ssid\">Wi-Fi-verkko</label><input id=\"ssid\" name=\"ssid\" list=\"nets\" required "
       "maxlength=\"32\" autocapitalize=\"none\" autocorrect=\"off\" value=\"" + esc(f.ssid) + "\">";
  s += networksHtml();
  s += "<small>Vain 2,4 GHz:n verkot toimivat.</small>";
  s += "<label for=\"pass\">Wi-Fi-salasana</label><input id=\"pass\" name=\"pass\" type=\"password\" maxlength=\"63\" "
       "autocomplete=\"off\"" + std::string(hasPass ? " placeholder=\"ennallaan\"" : "") + ">";
  s += "<small>Tyhjä kenttä säilyttää tallennetun salasanan, jos verkko pysyy samana.</small>";
  s += "<label for=\"url\">Verkkosovelluksen osoite</label><input id=\"url\" name=\"url\" type=\"url\" "
       "autocapitalize=\"none\" autocorrect=\"off\" placeholder=\"https://script.google.com/macros/s/…/exec\" value=\"" +
       esc(f.url) + "\">";
  s += "<label for=\"key\">Tallentajan avain</label><input id=\"key\" name=\"key\" type=\"password\" maxlength=\"64\" "
       "autocomplete=\"off\" autocapitalize=\"none\"" + std::string(hasKey ? " placeholder=\"ennallaan\"" : "") + ">";
  s += "<small>RECORDER_KEY skriptin ominaisuuksista. Tyhjä kenttä säilyttää tallennetun avaimen.</small>";
  s += "<label for=\"macs\">Anturit</label><textarea id=\"macs\" name=\"macs\" rows=\"3\" autocapitalize=\"characters\">" +
       esc(f.macs) + "</textarea>";
  s += "<small>MAC-osoitteet pilkulla eroteltuina. Tyhjä: kaikki kuullut Ruuvit, enintään 8. Kuullut anturit näkyvät "
       "alla.</small>";
  s += "<label for=\"place\">Ennusteen paikka</label><input id=\"place\" name=\"place\" inputmode=\"decimal\" "
       "placeholder=\"leveysaste, pituusaste\" value=\"" + esc(f.place) + "\">";
  s += "<small>Esimerkiksi karttasovelluksesta kopioituna. Tallentaja pyöristää paikan noin kilometrin tarkkuuteen, "
       "eikä se lähde Googlelle. Tyhjä: ei ennustetta.</small>";
  s += "<button type=\"submit\">Tallenna ja käynnistä uudelleen</button></form>";
  s += "<h2>Tila</h2>";
  if (gStatus) s += gStatus();
  s += "<p><small>Firmware " FW_VERSION ". Sivu sulkeutuu ";
  s += gTimeout ? "viiden minuutin kuluttua." : "vasta, kun asetukset on tallennettu.";
  s += "</small></p></body></html>";
  return s;
}

static Form currentForm() {
  Form f;
  f.ssid = gCfg->ssid.c_str();
  f.url = gCfg->url.c_str();
  f.macs = lq::formatMacList(gCfg->macs);
  if (gCfg->hasPlace) f.place = lq::formatHundredths(gCfg->lat100) + ", " + lq::formatHundredths(gCfg->lon100);
  return f;
}

static void send(const std::string& html) {
  gServer.sendHeader("Cache-Control", "no-store");
  gServer.send(200, "text/html; charset=utf-8", String(html.c_str()));
}

static void handleRoot() {
  gLastRequest = gNow;
  send(formPage(currentForm(), "", false));
}

static std::string arg(const char* name) {
  return gServer.arg(name).c_str();
}

static void handleSave() {
  gLastRequest = gNow;
  Form f;
  f.ssid = lq::trim(arg("ssid"));
  f.url = lq::trim(arg("url"));
  f.macs = lq::trim(arg("macs"));
  f.place = lq::trim(arg("place"));
  std::string pass = arg("pass");
  std::string key;
  for (char c : arg("key")) {
    if (c != ' ' && c != '\t' && c != '\r' && c != '\n') key += c;
  }

  std::vector<lq::Mac> macs;
  std::string bad;
  int32_t lat = 0, lon = 0;
  lq::CoordResult place = lq::parseCoords(f.place, lat, lon);
  std::string error;
  if (f.ssid.empty() || f.ssid.size() > 32) {
    error = "Anna Wi-Fi-verkon nimi.";
  } else if (pass.size() > 63) {
    error = "Wi-Fi-salasana on liian pitkä.";
  } else if (!f.url.empty() && !lq::validScriptUrl(f.url)) {
    error = "Verkkosovelluksen osoitteen pitää alkaa https://script.google.com/ ja päättyä /exec.";
  } else if (key.size() > 64) {
    error = "Avain on liian pitkä.";
  } else if (!lq::parseMacList(f.macs, macs, bad)) {
    error = "Tämä ei ole MAC-osoite: " + bad;
  } else if (macs.size() > 8) {
    error = "Enintään 8 anturia.";
  } else if (place == lq::COORD_ERROR) {
    error = "Paikka ei kelpaa. Anna leveys- ja pituusaste, esimerkiksi karttasovelluksesta kopioituna.";
  }
  if (!error.empty()) {
    send(formPage(f, error, true));
    return;
  }

  bool sameNetwork = f.ssid == gCfg->ssid.c_str();
  gCfg->ssid = f.ssid.c_str();
  if (!pass.empty() || !sameNetwork) gCfg->pass = pass.c_str();
  gCfg->url = f.url.c_str();
  if (!key.empty()) gCfg->key = key.c_str();
  gCfg->macs = macs;
  gCfg->hasPlace = place == lq::COORD_OK;
  gCfg->lat100 = gCfg->hasPlace ? lat : 0;
  gCfg->lon100 = gCfg->hasPlace ? lon : 0;
  gCfg->save();
  logLine("Asetukset tallennettu, käynnistetään uudelleen");
  std::string s = head();
  s += "<p class=\"ok\">Tallennettu. Tallentaja käynnistyy uudelleen ja yhdistää verkkoon " + esc(f.ssid) +
       ".</p><p>Voit sulkea sivun. Ensimmäiset lukemat näkyvät verkkosivulla noin kuuden minuutin kuluttua.</p>"
       "</body></html>";
  send(s);
  gRestartAt = gNow + 3000;
}

static void handleOther() {
  // Every other address leads to the settings page, which makes phones show it as a sign-in page
  gServer.sendHeader("Location", "http://" + WiFi.softAPIP().toString() + "/", true);
  gServer.send(302, "text/plain", "");
}

void start(Config& cfg, uint64_t monoMs, uint32_t timeoutMs, std::function<std::string()> statusHtml) {
  gCfg = &cfg;
  gStatus = statusHtml;
  gTimeout = timeoutMs;
  gNow = gStarted = gLastRequest = monoMs;
  gRestartAt = 0;
  WiFi.disconnect();
  WiFi.mode(WIFI_AP_STA);
  WiFi.softAP(AP_NAME);
  delay(200);
  WiFi.scanNetworks(true);
  gDns.setErrorReplyCode(DNSReplyCode::NoError);
  gDns.start(53, "*", WiFi.softAPIP());
  gServer.on("/", HTTP_GET, handleRoot);
  gServer.on("/save", HTTP_POST, handleSave);
  gServer.onNotFound(handleOther);
  gServer.begin();
  gActive = true;
  logLine("Asetussivu auki: tukiasema %s, osoite http://%s/", AP_NAME, WiFi.softAPIP().toString().c_str());
}

bool active() {
  return gActive;
}

bool loop(uint64_t monoMs) {
  gNow = monoMs;
  gDns.processNextRequest();
  gServer.handleClient();
  if (gRestartAt && monoMs >= gRestartAt) return true;
  if (gTimeout && monoMs - gStarted > gTimeout && monoMs - gLastRequest > gTimeout / 2) {
    logLine("Asetussivu suljetaan");
    return true;
  }
  return false;
}

}  // namespace portal
