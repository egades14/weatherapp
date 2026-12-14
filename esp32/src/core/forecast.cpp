#include "forecast.h"

#include "timeutil.h"

namespace lq {

void metFilter(JsonDocument& filter) {
  filter["properties"]["timeseries"][0]["time"] = true;
  filter["properties"]["timeseries"][0]["data"]["instant"]["details"]["air_temperature"] = true;
  filter["properties"]["timeseries"][0]["data"]["next_1_hours"]["summary"]["symbol_code"] = true;
  filter["properties"]["timeseries"][0]["data"]["next_1_hours"]["details"]["precipitation_amount"] = true;
}

static bool validSymbol(const char* s) {
  if (s == nullptr) return false;
  size_t n = 0;
  for (; s[n]; n++) {
    char c = s[n];
    if (!((c >= 'a' && c <= 'z') || c == '_') || n >= 47) return false;
  }
  return true;
}

bool extractMetForecast(JsonVariantConst root, uint32_t nowS, Forecast& out, std::string& err) {
  JsonArrayConst series = root["properties"]["timeseries"].as<JsonArrayConst>();
  if (series.isNull()) {
    err = "ei aikasarjaa";
    return false;
  }
  out.hours.clear();
  for (JsonVariantConst item : series) {
    JsonVariantConst next = item["data"]["next_1_hours"];
    if (next.isNull()) break;  // the rest of the forecast is in six-hour steps
    int64_t t = parseIsoUtc(item["time"] | "");
    if (t < 0 || t < (int64_t)nowS - 3600) continue;
    if (t >= (int64_t)nowS + (int64_t)FORECAST_HOURS * 3600) break;
    JsonVariantConst temp = item["data"]["instant"]["details"]["air_temperature"];
    if (!temp.is<float>()) continue;
    ForecastHour h;
    h.t = (uint32_t)t;
    h.temp = temp.as<float>();
    const char* symbol = next["summary"]["symbol_code"] | "";
    h.symbol = validSymbol(symbol) ? symbol : "";
    float mm = next["details"]["precipitation_amount"] | 0.0f;
    h.mm = mm < 0 ? 0 : mm;
    out.hours.push_back(h);
  }
  if (out.hours.empty()) {
    err = "ei tunteja";
    return false;
  }
  err.clear();
  return true;
}

}  // namespace lq
