#include "ruuvi.h"

namespace lq {

static int s16(const uint8_t* d, size_t i) {
  return (int16_t)(uint16_t)((d[i] << 8) | d[i + 1]);
}

static unsigned u16(const uint8_t* d, size_t i) {
  return (unsigned)((d[i] << 8) | d[i + 1]);
}

bool decodeRawV2(const uint8_t* d, size_t len, Reading& out) {
  if (d == nullptr || len < 18 || d[0] != 5) return false;
  int t = s16(d, 1);
  unsigned h = u16(d, 3);
  unsigned p = u16(d, 5);
  unsigned power = u16(d, 13);
  if (t == -32768 || h == 0xFFFF || p == 0xFFFF || power == 0xFFFF) return false;
  out.tempC = t * 0.005;
  out.humidity = h * 0.0025;
  out.pressureHpa = (p + 50000) / 100.0;
  out.voltage = ((power >> 5) + 1600) / 1000.0;
  out.txPowerDbm = (int)(power & 0x1F) * 2 - 40;
  out.movement = d[15];
  out.seq = (int)u16(d, 16);
  return true;
}

bool decodeRuuviManufacturerData(const uint8_t* d, size_t len, Reading& out) {
  if (d == nullptr || len < 2) return false;
  if (d[0] != (RUUVI_COMPANY_ID & 0xFF) || d[1] != (RUUVI_COMPANY_ID >> 8)) return false;
  return decodeRawV2(d + 2, len - 2, out);
}

const char* implausible(const Reading& r) {
  if (!(r.tempC >= limits::TEMP_MIN_C && r.tempC <= limits::TEMP_MAX_C)) return "lampotila";
  if (!(r.humidity >= limits::HUMIDITY_MIN && r.humidity <= limits::HUMIDITY_MAX)) return "kosteus";
  if (!(r.pressureHpa >= limits::PRESSURE_MIN_HPA && r.pressureHpa <= limits::PRESSURE_MAX_HPA)) return "paine";
  if (!(r.voltage >= limits::VOLTAGE_MIN_V && r.voltage <= limits::VOLTAGE_MAX_V)) return "jannite";
  return nullptr;
}

}  // namespace lq
