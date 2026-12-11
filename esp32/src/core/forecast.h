// MET Norway Locationforecast 2.0 (compact): the hourly part, from one hour ago to 48 hours ahead.
// The response is read as a stream through a filter, so only the needed fields use memory.
#pragma once
#include <ArduinoJson.h>
#include <stdint.h>

#include <string>

#include "payload.h"

namespace lq {

const uint32_t FORECAST_HOURS = 48;

/** Picks the hours from an already filtered document. */
bool extractMetForecast(JsonVariantConst root, uint32_t nowS, Forecast& out, std::string& err);

/** Fields kept from the response. */
void metFilter(JsonDocument& filter);

/** TInput: an Arduino Stream on the device, a std::string or std::istream in the tests. */
template <typename TInput>
bool parseMetForecast(TInput&& input, uint32_t nowS, Forecast& out, std::string& err) {
  JsonDocument filter;
  metFilter(filter);
  JsonDocument doc;
  DeserializationError e = deserializeJson(doc, input, DeserializationOption::Filter(filter));
  if (e) {
    err = std::string("JSON: ") + e.c_str();
    return false;
  }
  return extractMetForecast(doc.as<JsonVariantConst>(), nowS, out, err);
}

}  // namespace lq
