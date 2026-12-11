// The request body sent to the web app (data format 1, see web/Code.gs) and the reply check.
#pragma once
#include <stdint.h>

#include <string>
#include <vector>

#include "row.h"

namespace lq {

const int PAYLOAD_FORMAT = 1;

struct Status {
  uint64_t uptimeS = 0;
  std::string reset;
  int rssi = 0;
  uint32_t heap = 0;
  uint32_t minHeap = 0;
  uint32_t queue = 0;
  uint32_t dropped = 0;
  uint32_t rejected = 0;
  uint32_t tags = 0;
  std::string fc;   // forecast state
  std::string err;  // latest error, empty when all is well
};

struct ForecastHour {
  uint32_t t = 0;     // start of the hour, unix seconds
  float temp = 0;     // °C
  std::string symbol; // MET symbol code, e.g. "clearsky_night"
  float mm = 0;       // precipitation during the hour
};

struct Forecast {
  uint32_t fetched = 0;
  std::vector<ForecastHour> hours;
};

/** JSON for {"action": "readings"}; the forecast is included only when given. */
std::string buildPayload(const std::string& key, const std::string& fw, const Status& st,
                         const std::vector<Row>& rows, const Forecast* fc);

/** True if the web app answered {"ok": true}; otherwise `err` tells why. */
bool parseScriptReply(const std::string& body, std::string& err);

/** Changes when any hour of the forecast changes (the fetch time is not included). */
uint32_t forecastHash(const Forecast& fc);

}  // namespace lq
