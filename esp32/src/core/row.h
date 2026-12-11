// One stored sample (one sensor, one minute) and its 20-byte form in the flash queue.
#pragma once
#include <stddef.h>
#include <stdint.h>

#include "ruuvi.h"

namespace lq {

const int8_t RSSI_NONE = -128;

struct Row {
  uint32_t t = 0;        // unix seconds UTC, start of the minute
  uint8_t mac[6] = {0, 0, 0, 0, 0, 0};
  int16_t temp = 0;      // 0.01 °C
  uint16_t hum = 0;      // 0.01 %
  uint16_t pres = 0;     // pressure in Pa minus 50 000 (as in the Ruuvi format)
  uint16_t mv = 0;       // battery voltage, mV
  int8_t rssi = RSSI_NONE;
};

const size_t ROW_BYTES = 20;

/** Little-endian layout: t(4) mac(6) temp(2) hum(2) pres(2) mv(2) rssi(1) reserved(1). */
void encodeRow(const Row& r, uint8_t* out);
void decodeRow(const uint8_t* in, Row& r);

Row makeRow(uint32_t t, const uint8_t mac[6], const Reading& rd, int rssi);

double rowTempC(const Row& r);
double rowHumidity(const Row& r);
double rowPressureHpa(const Row& r);
double rowVoltage(const Row& r);

bool sameMac(const uint8_t a[6], const uint8_t b[6]);

}  // namespace lq
