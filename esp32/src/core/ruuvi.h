// RuuviTag data format 5 (RAWv2) and the plausibility check shared with the app and the web app.
#pragma once
#include <stddef.h>
#include <stdint.h>

namespace lq {

/** One RuuviTag measurement. */
struct Reading {
  double tempC = 0;
  double humidity = 0;
  double pressureHpa = 0;
  double voltage = 0;
  int txPowerDbm = 0;
  int movement = 0;
  int seq = 0;
};

const uint16_t RUUVI_COMPANY_ID = 0x0499;

/** Plausibility limits, the same as shared/ruuvi-vectors.json (checked by the native tests). */
namespace limits {
const double TEMP_MIN_C = -60;
const double TEMP_MAX_C = 60;
const double HUMIDITY_MIN = 0;
const double HUMIDITY_MAX = 100;
const double PRESSURE_MIN_HPA = 850;
const double PRESSURE_MAX_HPA = 1090;
const double VOLTAGE_MIN_V = 1.6;
const double VOLTAGE_MAX_V = 3.7;
}  // namespace limits

/** Format 5 from manufacturer data without the company id; false if another format or a value is missing. */
bool decodeRawV2(const uint8_t* d, size_t len, Reading& out);

/** Manufacturer data as BLE stacks give it: the company id (little-endian) first. */
bool decodeRuuviManufacturerData(const uint8_t* d, size_t len, Reading& out);

/** nullptr when the reading is possible, otherwise the name of the first impossible value. */
const char* implausible(const Reading& r);

}  // namespace lq
