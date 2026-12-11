// Ruuvi decoding against the vectors shared with the app and the web app, and the queue row format.
#include <ArduinoJson.h>

#include <fstream>
#include <sstream>

#include "check.h"
#include "core/row.h"
#include "core/ruuvi.h"

using namespace lq;

static JsonDocument sharedVectors() {
  std::ifstream f("../shared/ruuvi-vectors.json");
  std::stringstream s;
  s << f.rdbuf();
  JsonDocument doc;
  DeserializationError e = deserializeJson(doc, s.str());
  if (e) check::fail(__FILE__, __LINE__, "shared/ruuvi-vectors.json: " + std::string(e.c_str()));
  return doc;
}

static std::vector<uint8_t> hex(const char* s) {
  std::vector<uint8_t> out;
  for (size_t i = 0; s[i] && s[i + 1]; i += 2) {
    unsigned v;
    sscanf(s + i, "%2x", &v);
    out.push_back((uint8_t)v);
  }
  return out;
}

TEST(ruuviValidVectors) {
  JsonDocument doc = sharedVectors();
  int n = 0;
  for (JsonObjectConst v : doc["valid"].as<JsonArrayConst>()) {
    std::vector<uint8_t> d = hex(v["hex"]);
    Reading r;
    CHECK(decodeRawV2(d.data(), d.size(), r));
    CHECK_NEAR(r.tempC, v["tempC"].as<double>(), 1e-4);
    CHECK_NEAR(r.humidity, v["humidity"].as<double>(), 1e-4);
    CHECK_NEAR(r.pressureHpa, v["pressureHpa"].as<double>(), 1e-4);
    CHECK_NEAR(r.voltage, v["voltage"].as<double>(), 1e-4);
    CHECK_EQ(r.txPowerDbm, v["txPowerDbm"].as<int>());
    CHECK_EQ(r.movement, v["movement"].as<int>());
    CHECK_EQ(r.seq, v["seq"].as<int>());
    n++;
  }
  CHECK(n >= 3);
}

TEST(ruuviInvalidVectors) {
  JsonDocument doc = sharedVectors();
  int n = 0;
  for (JsonObjectConst v : doc["invalid"].as<JsonArrayConst>()) {
    std::vector<uint8_t> d = hex(v["hex"]);
    Reading r;
    if (decodeRawV2(d.data(), d.size(), r)) check::fail(__FILE__, __LINE__, v["name"].as<std::string>());
    n++;
  }
  CHECK(n >= 5);
  Reading r;
  CHECK(!decodeRawV2(nullptr, 0, r));
}

TEST(ruuviManufacturerDataHasCompanyIdFirst) {
  std::vector<uint8_t> d = hex("99040512FC5394C37C0004FFFC040CAC364200CDCBB8334C884F");
  Reading r;
  CHECK(decodeRuuviManufacturerData(d.data(), d.size(), r));
  CHECK_NEAR(r.tempC, 24.3, 1e-9);
  d[0] = 0x4C;  // another company
  CHECK(!decodeRuuviManufacturerData(d.data(), d.size(), r));
  CHECK(!decodeRuuviManufacturerData(d.data(), 1, r));
}

TEST(plausibilityLimitsMatchSharedFile) {
  JsonDocument doc = sharedVectors();
  JsonObjectConst lim = doc["limits"];
  // ArduinoJson may keep short decimals as float, hence the tolerance
  CHECK_NEAR(limits::TEMP_MIN_C, lim["tempMinC"].as<double>(), 1e-5);
  CHECK_NEAR(limits::TEMP_MAX_C, lim["tempMaxC"].as<double>(), 1e-5);
  CHECK_NEAR(limits::HUMIDITY_MIN, lim["humidityMin"].as<double>(), 1e-5);
  CHECK_NEAR(limits::HUMIDITY_MAX, lim["humidityMax"].as<double>(), 1e-5);
  CHECK_NEAR(limits::PRESSURE_MIN_HPA, lim["pressureMinHpa"].as<double>(), 1e-5);
  CHECK_NEAR(limits::PRESSURE_MAX_HPA, lim["pressureMaxHpa"].as<double>(), 1e-5);
  CHECK_NEAR(limits::VOLTAGE_MIN_V, lim["voltageMinV"].as<double>(), 1e-5);
  CHECK_NEAR(limits::VOLTAGE_MAX_V, lim["voltageMaxV"].as<double>(), 1e-5);
  CHECK_EQ(lim.size(), (size_t)9);  // the eight limits and a description

  Reading ok;
  ok.tempC = 20;
  ok.humidity = 50;
  ok.pressureHpa = 1000;
  ok.voltage = 3;
  CHECK(implausible(ok) == nullptr);
  struct Field {
    double Reading::*member;
    double lo;
    double hi;
  } fields[] = {
      {&Reading::tempC, limits::TEMP_MIN_C, limits::TEMP_MAX_C},
      {&Reading::humidity, limits::HUMIDITY_MIN, limits::HUMIDITY_MAX},
      {&Reading::pressureHpa, limits::PRESSURE_MIN_HPA, limits::PRESSURE_MAX_HPA},
      {&Reading::voltage, limits::VOLTAGE_MIN_V, limits::VOLTAGE_MAX_V},
  };
  for (const Field& f : fields) {
    Reading r = ok;
    r.*f.member = f.lo;
    CHECK(implausible(r) == nullptr);
    r.*f.member = f.lo - 0.01;
    CHECK(implausible(r) != nullptr);
    r.*f.member = f.hi;
    CHECK(implausible(r) == nullptr);
    r.*f.member = f.hi + 0.01;
    CHECK(implausible(r) != nullptr);
  }
  // The lowest possible battery reading of the format is exactly the lower limit
  Reading low;
  const uint8_t d[] = {5, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
  CHECK(decodeRawV2(d, sizeof d, low));
  CHECK_EQ(low.voltage, limits::VOLTAGE_MIN_V);
  Reading nan = ok;
  nan.tempC = NAN;
  CHECK(implausible(nan) != nullptr);
}

TEST(rowRoundTripAndRounding) {
  Reading rd;
  rd.tempC = -12.345;
  rd.humidity = 85.2025;
  rd.pressureHpa = 1003.12;
  rd.voltage = 2.977;
  const uint8_t mac[6] = {0xC2, 0x3A, 0x1B, 0x00, 0x11, 0x22};
  Row r = makeRow(1765390380u, mac, rd, -78);
  uint8_t buf[ROW_BYTES];
  encodeRow(r, buf);
  Row back;
  decodeRow(buf, back);
  CHECK_EQ(back.t, 1765390380u);
  CHECK(sameMac(back.mac, mac));
  CHECK_NEAR(rowTempC(back), -12.35, 1e-9);  // half away from zero
  CHECK_NEAR(rowHumidity(back), 85.20, 1e-9);
  CHECK_NEAR(rowPressureHpa(back), 1003.12, 1e-9);
  CHECK_NEAR(rowVoltage(back), 2.977, 1e-9);
  CHECK_EQ((int)back.rssi, -78);
  CHECK_EQ((int)buf[0], 0x2C);  // little-endian time first
  CHECK_EQ((int)buf[19], 0);

  rd.tempC = 400;  // beyond the field: clamped, never wrapped
  rd.pressureHpa = 400;
  Row c = makeRow(1, mac, rd, 500);
  CHECK_EQ((int)c.temp, 32767);
  CHECK_EQ((int)c.pres, 0);
  CHECK_EQ((int)c.rssi, (int)RSSI_NONE);
}
