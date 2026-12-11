#include "row.h"

#include <math.h>
#include <string.h>

namespace lq {

static void put16(uint8_t* p, uint16_t v) {
  p[0] = (uint8_t)(v & 0xFF);
  p[1] = (uint8_t)(v >> 8);
}

static uint16_t get16(const uint8_t* p) {
  return (uint16_t)(p[0] | (p[1] << 8));
}

void encodeRow(const Row& r, uint8_t* out) {
  out[0] = (uint8_t)(r.t & 0xFF);
  out[1] = (uint8_t)((r.t >> 8) & 0xFF);
  out[2] = (uint8_t)((r.t >> 16) & 0xFF);
  out[3] = (uint8_t)((r.t >> 24) & 0xFF);
  memcpy(out + 4, r.mac, 6);
  put16(out + 10, (uint16_t)r.temp);
  put16(out + 12, r.hum);
  put16(out + 14, r.pres);
  put16(out + 16, r.mv);
  out[18] = (uint8_t)r.rssi;
  out[19] = 0;
}

void decodeRow(const uint8_t* in, Row& r) {
  r.t = (uint32_t)in[0] | ((uint32_t)in[1] << 8) | ((uint32_t)in[2] << 16) | ((uint32_t)in[3] << 24);
  memcpy(r.mac, in + 4, 6);
  r.temp = (int16_t)get16(in + 10);
  r.hum = get16(in + 12);
  r.pres = get16(in + 14);
  r.mv = get16(in + 16);
  r.rssi = (int8_t)in[18];
}

static long clampRound(double v, long lo, long hi) {
  long x = lround(v);
  return x < lo ? lo : (x > hi ? hi : x);
}

Row makeRow(uint32_t t, const uint8_t mac[6], const Reading& rd, int rssi) {
  Row r;
  r.t = t;
  memcpy(r.mac, mac, 6);
  r.temp = (int16_t)clampRound(rd.tempC * 100, -32767, 32767);
  r.hum = (uint16_t)clampRound(rd.humidity * 100, 0, 65535);
  r.pres = (uint16_t)clampRound(rd.pressureHpa * 100 - 50000, 0, 65535);
  r.mv = (uint16_t)clampRound(rd.voltage * 1000, 0, 65535);
  r.rssi = (int8_t)(rssi < -127 || rssi > 127 ? RSSI_NONE : rssi);
  return r;
}

double rowTempC(const Row& r) { return r.temp / 100.0; }
double rowHumidity(const Row& r) { return r.hum / 100.0; }
double rowPressureHpa(const Row& r) { return (r.pres + 50000) / 100.0; }
double rowVoltage(const Row& r) { return r.mv / 1000.0; }

bool sameMac(const uint8_t a[6], const uint8_t b[6]) {
  return memcmp(a, b, 6) == 0;
}

}  // namespace lq
