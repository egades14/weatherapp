// The request sent to the web app, its reply, the MET forecast parsing and pinned versions.
#include <ArduinoJson.h>
#include <time.h>

#include <fstream>
#include <regex>
#include <sstream>

#include "check.h"
#include "core/forecast.h"
#include "core/payload.h"

using namespace lq;

static const uint32_t NOW = 1796932800;  // 10.12.2026 20.00 UTC

TEST(payloadRoundTrip) {
  Status st;
  st.uptimeS = 86400;
  st.reset = "poweron";
  st.rssi = -62;
  st.heap = 151000;
  st.queue = 2;
  st.tags = 2;
  st.fc = "ok";
  st.err = "HTTP \"500\"\n";
  const uint8_t a[6] = {0xC2, 0x3A, 0x1B, 0x00, 0x11, 0x22};
  Reading r;
  r.tempC = -12.35;
  r.humidity = 85.2;
  r.pressureHpa = 1003.12;
  r.voltage = 2.977;
  std::vector<Row> rows = {makeRow(NOW - 60, a, r, -78), makeRow(NOW, a, r, 1000)};
  Forecast fc;
  fc.fetched = NOW - 600;
  ForecastHour h;
  h.t = NOW;
  h.temp = -13.14f;
  h.symbol = "clearsky_night";
  h.mm = 0.25f;
  fc.hours.push_back(h);

  std::string body = buildPayload("key\"x", "fw-3", st, rows, &fc);
  JsonDocument doc;
  CHECK(!deserializeJson(doc, body));
  CHECK_EQ(doc["key"].as<std::string>(), std::string("key\"x"));
  CHECK_EQ(doc["action"].as<std::string>(), std::string("readings"));
  CHECK_EQ(doc["format"].as<int>(), 1);
  CHECK_EQ(doc["fw"].as<std::string>(), std::string("fw-3"));
  CHECK_EQ(doc["status"]["uptime"].as<long>(), 86400L);
  CHECK_EQ(doc["status"]["rssi"].as<int>(), -62);
  CHECK_EQ(doc["status"]["err"].as<std::string>(), std::string("HTTP \"500\"\n"));
  CHECK_EQ(doc["rows"].size(), (size_t)2);
  CHECK_EQ(doc["rows"][0][0].as<long>(), (long)NOW - 60);
  CHECK_EQ(doc["rows"][0][1].as<std::string>(), std::string("C2:3A:1B:00:11:22"));
  CHECK(body.find("[1796932740,\"C2:3A:1B:00:11:22\",-12.35,85.20,1003.12,2.977,-78]") != std::string::npos);
  CHECK_EQ(doc["rows"][0][6].as<int>(), -78);
  CHECK(doc["rows"][1][6].isNull());  // signal strength unknown
  CHECK_EQ(doc["forecast"]["fetched"].as<long>(), (long)NOW - 600);
  CHECK(body.find("\"hours\":[[1796932800,-13.1,\"clearsky_night\",0.2]]") != std::string::npos);
  CHECK_EQ(doc["forecast"]["hours"][0][2].as<std::string>(), std::string("clearsky_night"));

  // A heartbeat without rows and without a forecast
  JsonDocument empty;
  CHECK(!deserializeJson(empty, buildPayload("k", "dev", st, std::vector<Row>(), nullptr)));
  CHECK_EQ(empty["rows"].size(), (size_t)0);
  CHECK(empty["forecast"].isNull());
}

TEST(scriptReplies) {
  std::string err;
  CHECK(parseScriptReply("{\"ok\":true,\"stored\":3,\"skipped\":0,\"version\":\"web-2\"}", err));
  CHECK(err.empty());
  CHECK(!parseScriptReply("{\"ok\":false,\"error\":\"väärä avain\",\"version\":\"web-2\"}", err));
  CHECK_EQ(err, std::string("väärä avain"));
  CHECK(!parseScriptReply("<!DOCTYPE html><html>", err));
  CHECK(err.find("outo vastaus") == 0);
  CHECK(!parseScriptReply("{\"stored\":1}", err));
}

TEST(forecastHashFollowsContent) {
  Forecast a;
  ForecastHour h;
  h.t = NOW;
  h.temp = -5;
  h.symbol = "cloudy";
  a.hours.push_back(h);
  Forecast b = a;
  b.fetched = 123;
  CHECK_EQ(forecastHash(a), forecastHash(b));
  b.hours[0].temp = -5.04f;  // the same after rounding to one decimal
  CHECK_EQ(forecastHash(a), forecastHash(b));
  b.hours[0].temp = -5.2f;
  CHECK(forecastHash(a) != forecastHash(b));
}

static std::string iso(uint32_t t) {
  time_t tt = t;
  struct tm tm;
  gmtime_r(&tt, &tm);
  char buf[32];
  strftime(buf, sizeof buf, "%Y-%m-%dT%H:%M:%SZ", &tm);
  return buf;
}

/** A Locationforecast 2.0 compact response: 60 hourly steps from 18.00 UTC, then 6-hour steps. */
static std::string metResponse() {
  std::string s =
      "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[0,0,0]},"
      "\"properties\":{\"meta\":{\"updated_at\":\"2026-12-10T19:30:00Z\",\"units\":{\"air_temperature\":\"celsius\","
      "\"precipitation_amount\":\"mm\"}},\"timeseries\":[";
  uint32_t start = NOW - 2 * 3600;
  for (int i = 0; i < 80; i++) {
    bool hourly = i < 60;
    uint32_t t = hourly ? start + (uint32_t)i * 3600 : start + 60 * 3600 + (uint32_t)(i - 60) * 6 * 3600;
    if (i) s += ',';
    s += "{\"time\":\"" + iso(t) + "\",\"data\":{\"instant\":{\"details\":{\"air_pressure_at_sea_level\":1012.3,";
    if (i != 5) s += "\"air_temperature\":" + std::to_string(-10 - i * 0.25) + ",";  // 23.00 UTC: no temperature
    s += "\"relative_humidity\":88.1,\"wind_speed\":2.4}},";
    s += "\"next_12_hours\":{\"summary\":{\"symbol_code\":\"cloudy\"},\"details\":{}},";
    if (hourly) {
      std::string symbol = i == 6 ? "Pilvi-1" : (i % 2 ? "lightsnow" : "partlycloudy_night");
      s += "\"next_1_hours\":{\"summary\":{\"symbol_code\":\"" + symbol + "\"},\"details\":{\"precipitation_amount\":" +
           std::to_string(i % 2 ? 0.4 : 0.0) + "}},";
    }
    s += "\"next_6_hours\":{\"summary\":{\"symbol_code\":\"snow\"},\"details\":{\"precipitation_amount\":2.1}}}}";
  }
  s += "]}}";
  return s;
}

TEST(metForecastHourlyPartFromOneHourAgo) {
  std::string json = metResponse();
  Forecast fc;
  std::string err;
  CHECK(parseMetForecast(json, NOW, fc, err));
  CHECK(err.empty());
  // 19.00 UTC (an hour ago) .. 12.12. 19.00 UTC is 49 hours, minus the one without a temperature
  CHECK_EQ(fc.hours.size(), (size_t)48);
  CHECK_EQ(fc.hours.front().t, NOW - 3600);
  CHECK_EQ(fc.hours.back().t, NOW + 47 * 3600);
  CHECK_NEAR(fc.hours.front().temp, -10.25, 1e-4);
  CHECK_EQ(fc.hours.front().symbol, std::string("lightsnow"));
  CHECK_NEAR(fc.hours.front().mm, 0.4, 1e-6);
  bool sawEmptySymbol = false;
  for (size_t i = 0; i < fc.hours.size(); i++) {
    CHECK(fc.hours[i].t != NOW + 3 * 3600);  // the hour without a temperature is skipped
    sawEmptySymbol = sawEmptySymbol || fc.hours[i].symbol.empty();
  }
  CHECK(sawEmptySymbol);  // "Pilvi-1" is not a MET symbol code

  // Through a stream, as on the device
  std::istringstream in(json);
  Forecast streamed;
  CHECK(parseMetForecast(in, NOW, streamed, err));
  CHECK_EQ(streamed.hours.size(), fc.hours.size());

  // Far in the future of the forecast: only the hourly part counts, so nothing is left
  CHECK(!parseMetForecast(json, NOW + 100 * 3600, fc, err));
  CHECK_EQ(err, std::string("ei tunteja"));
  std::string broken = json.substr(0, json.size() / 2);
  CHECK(!parseMetForecast(broken, NOW, fc, err));
  CHECK(err.find("JSON") == 0);
  CHECK(!parseMetForecast(std::string("{\"type\":\"Feature\"}"), NOW, fc, err));
}

static std::string readFile(const char* path) {
  std::ifstream f(path);
  std::stringstream s;
  s << f.rdbuf();
  return s.str();
}

TEST(pinnedVersionsMatch) {
  std::string ini = readFile("platformio.ini");
  CHECK(!ini.empty());
  std::smatch m;
  CHECK(std::regex_search(ini, m, std::regex("bblanchon/ArduinoJson@(\\d+)\\.(\\d+)\\.(\\d+)")));
  CHECK_EQ(std::stoi(m[1]), ARDUINOJSON_VERSION_MAJOR);
  CHECK_EQ(std::stoi(m[2]), ARDUINOJSON_VERSION_MINOR);
  CHECK_EQ(std::stoi(m[3]), ARDUINOJSON_VERSION_REVISION);
  CHECK(std::regex_search(ini, std::regex("h2zero/NimBLE-Arduino@\\d+\\.\\d+\\.\\d+")));
  CHECK(std::regex_search(ini, std::regex("platform = platformio/espressif32@\\d+\\.\\d+\\.\\d+")));
}
