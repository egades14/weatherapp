#include "net.h"

#include <HTTPClient.h>
#include <WiFi.h>
#include <WiFiClientSecure.h>
#include <sys/time.h>
#include <time.h>

#include "certs.h"
#include "core/forecast.h"
#include "core/text.h"
#include "core/timeutil.h"
#include "log.h"

#ifndef FW_VERSION
#define FW_VERSION "dev"
#endif

namespace net {

static const char* USER_AGENT = "Lounassaa-tallentaja/" FW_VERSION " github.com/egades14/weatherapp";
static String gSsid;
static String gPass;
static bool gStarted = false;
static bool gWasConnected = false;
static uint64_t gLastAttempt = 0;
static uint64_t gBackoff = 15000;
static uint32_t gReconnects = 0;

static void connect() {
  WiFi.begin(gSsid.c_str(), gPass.length() ? gPass.c_str() : nullptr);
}

void begin(const Config& cfg, uint64_t monoMs) {
  gSsid = cfg.ssid;
  gPass = cfg.pass;
  WiFi.persistent(false);
  WiFi.setHostname("lounassaa-tallentaja");
  WiFi.mode(WIFI_STA);
  WiFi.setAutoReconnect(true);
  connect();
  gStarted = true;
  gLastAttempt = monoMs;
  configTime(0, 0, "pool.ntp.org", "time.google.com", "time.cloudflare.com");
  logLine("Wi-Fi: yhdistetään verkkoon %s", gSsid.c_str());
}

void loop(uint64_t monoMs) {
  if (!gStarted) return;
  if (WiFi.status() == WL_CONNECTED) {
    if (!gWasConnected) {
      logLine("Wi-Fi yhdistetty: %s, signaali %d dBm", WiFi.localIP().toString().c_str(), WiFi.RSSI());
      gBackoff = 15000;
      gWasConnected = true;
    }
    return;
  }
  if (gWasConnected) {
    logLine("Wi-Fi-yhteys katkesi");
    gWasConnected = false;
    gLastAttempt = monoMs;
  }
  if (monoMs - gLastAttempt < gBackoff) return;
  gLastAttempt = monoMs;
  gReconnects++;
  logLine("Wi-Fi: uusi yritys (%lu s välein)", (unsigned long)(gBackoff / 1000));
  WiFi.disconnect();
  connect();
  gBackoff = gBackoff * 2 > 600000 ? 600000 : gBackoff * 2;
}

bool connected() {
  return WiFi.status() == WL_CONNECTED;
}

bool timeKnown() {
  return time(nullptr) > 1700000000;
}

int64_t offsetMs(uint64_t monoMs) {
  struct timeval tv;
  gettimeofday(&tv, nullptr);
  int64_t wall = (int64_t)tv.tv_sec * 1000 + tv.tv_usec / 1000;
  return wall - (int64_t)monoMs;
}

uint32_t reconnects() {
  return gReconnects;
}

static std::string httpError(const char* what, int code) {
  if (code < 0) return std::string(what) + ": " + HTTPClient::errorToString(code).c_str();
  return std::string(what) + ": HTTP " + std::to_string(code);
}

bool postToScript(const String& url, const std::string& body, std::string& err) {
  String location;
  {
    WiFiClientSecure client;
    client.setCACert(GOOGLE_ROOTS);
    HTTPClient http;
    http.setConnectTimeout(15000);
    http.setTimeout(30000);
    if (!http.begin(client, url)) {
      err = "osoite ei kelpaa";
      return false;
    }
    http.setUserAgent(USER_AGENT);
    http.addHeader("Content-Type", "application/json");
    const char* keys[] = {"Location"};
    http.collectHeaders(keys, 1);
    int code = http.POST((uint8_t*)body.data(), body.size());
    if (code == 200) {  // answered without a redirect
      std::string text = http.getString().c_str();
      http.end();
      return lq::parseScriptReply(text, err);
    }
    if (code != 301 && code != 302 && code != 303 && code != 307) {
      err = httpError("POST", code);
      http.end();
      return false;
    }
    location = http.header("Location");
    http.end();
  }
  if (location.isEmpty()) {
    err = "uudelleenohjaus puuttuu";
    return false;
  }
  WiFiClientSecure client;
  client.setCACert(GOOGLE_ROOTS);
  HTTPClient http;
  http.setConnectTimeout(15000);
  http.setTimeout(30000);
  if (!http.begin(client, location)) {
    err = "uudelleenohjaus ei kelpaa";
    return false;
  }
  http.setUserAgent(USER_AGENT);
  int code = http.GET();
  if (code != 200) {
    err = httpError("GET", code);
    http.end();
    return false;
  }
  std::string text = http.getString().c_str();
  http.end();
  return lq::parseScriptReply(text, err);
}

FetchResult fetchForecast(const Config& cfg, uint32_t nowS, lq::Forecast& forecast, std::string& lastModified,
                          int64_t& expiresS, std::string& err) {
  expiresS = -1;
  // Two decimals (about 1 km) as stored; MET allows at most four
  std::string url = "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=" +
                    lq::formatHundredths(cfg.lat100) + "&lon=" + lq::formatHundredths(cfg.lon100);
  WiFiClientSecure client;
  client.setCACert(MET_ROOTS);
  HTTPClient http;
  http.setConnectTimeout(15000);
  http.setTimeout(20000);
  http.useHTTP10(true);  // no chunked encoding, so the JSON can be read straight from the stream
  if (!http.begin(client, url.c_str())) {
    err = "osoite ei kelpaa";
    return FETCH_ERROR;
  }
  http.setUserAgent(USER_AGENT);
  if (!lastModified.empty() && !forecast.hours.empty()) http.addHeader("If-Modified-Since", lastModified.c_str());
  const char* keys[] = {"Last-Modified", "Expires"};
  http.collectHeaders(keys, 2);
  int code = http.GET();
  expiresS = lq::parseHttpDate(http.header("Expires").c_str());
  if (code == 304) {
    http.end();
    return FETCH_SAME;
  }
  if (code != 200 && code != 203) {  // 203: the product is deprecated but still served
    err = httpError("MET", code);
    http.end();
    return FETCH_ERROR;
  }
  String modified = http.header("Last-Modified");
  lq::Forecast fresh;
  bool ok = lq::parseMetForecast(http.getStream(), nowS, fresh, err);
  http.end();
  if (!ok) return FETCH_ERROR;
  fresh.fetched = nowS;
  forecast = fresh;
  lastModified = modified.c_str();
  return FETCH_NEW;
}

}  // namespace net
