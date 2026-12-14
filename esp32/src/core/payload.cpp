#include "payload.h"

#include <ArduinoJson.h>
#include <stdio.h>
#include <string.h>

#include "text.h"

namespace lq {

static void addNumber(std::string& out, const char* fmt, double v) {
  char buf[32];
  snprintf(buf, sizeof buf, fmt, v);
  out += buf;
}

static void addUnsigned(std::string& out, unsigned long long v) {
  char buf[24];
  snprintf(buf, sizeof buf, "%llu", v);
  out += buf;
}

static void addInt(std::string& out, long v) {
  char buf[24];
  snprintf(buf, sizeof buf, "%ld", v);
  out += buf;
}

static void addField(std::string& out, const char* name, const std::string& value) {
  out += ",\"";
  out += name;
  out += "\":\"";
  out += jsonEscape(value);
  out += '"';
}

static void addField(std::string& out, const char* name, unsigned long long value) {
  out += ",\"";
  out += name;
  out += "\":";
  addUnsigned(out, value);
}

std::string buildPayload(const std::string& key, const std::string& fw, const Status& st,
                         const std::vector<Row>& rows, const Forecast* fc) {
  std::string out;
  out.reserve(300 + rows.size() * 60 + (fc ? fc->hours.size() * 44 : 0));
  out += "{\"key\":\"";
  out += jsonEscape(key);
  out += "\",\"action\":\"readings\",\"format\":";
  addInt(out, PAYLOAD_FORMAT);
  out += ",\"fw\":\"";
  out += jsonEscape(fw);
  out += "\",\"status\":{\"uptime\":";
  addUnsigned(out, st.uptimeS);
  addField(out, "reset", st.reset);
  out += ",\"rssi\":";
  addInt(out, st.rssi);
  addField(out, "heap", st.heap);
  addField(out, "minHeap", st.minHeap);
  addField(out, "queue", st.queue);
  addField(out, "dropped", st.dropped);
  addField(out, "rejected", st.rejected);
  addField(out, "tags", st.tags);
  addField(out, "fc", st.fc);
  addField(out, "err", st.err);
  out += "},\"rows\":[";
  for (size_t i = 0; i < rows.size(); i++) {
    const Row& r = rows[i];
    if (i) out += ',';
    out += '[';
    addUnsigned(out, r.t);
    out += ",\"";
    out += macToString(r.mac);
    out += "\",";
    addNumber(out, "%.2f", rowTempC(r));
    out += ',';
    addNumber(out, "%.2f", rowHumidity(r));
    out += ',';
    addNumber(out, "%.2f", rowPressureHpa(r));
    out += ',';
    addNumber(out, "%.3f", rowVoltage(r));
    out += ',';
    if (r.rssi == RSSI_NONE) {
      out += "null";
    } else {
      addInt(out, r.rssi);
    }
    out += ']';
  }
  out += ']';
  if (fc) {
    out += ",\"forecast\":{\"fetched\":";
    addUnsigned(out, fc->fetched);
    out += ",\"hours\":[";
    for (size_t i = 0; i < fc->hours.size(); i++) {
      const ForecastHour& h = fc->hours[i];
      if (i) out += ',';
      out += '[';
      addUnsigned(out, h.t);
      out += ',';
      addNumber(out, "%.1f", h.temp);
      out += ",\"";
      out += jsonEscape(h.symbol);
      out += "\",";
      addNumber(out, "%.1f", h.mm);
      out += ']';
    }
    out += "]}";
  }
  out += '}';
  return out;
}

bool parseScriptReply(const std::string& body, std::string& err) {
  JsonDocument doc;
  DeserializationError e = deserializeJson(doc, body);
  if (e) {
    err = "outo vastaus: " + body.substr(0, 40);
    return false;
  }
  if (doc["ok"] == true) {
    err.clear();
    return true;
  }
  const char* msg = doc["error"] | "tuntematon virhe";
  err = msg;
  return false;
}

uint32_t forecastHash(const Forecast& fc) {
  // FNV-1a over the hours as they would be sent
  uint32_t h = 2166136261u;
  char buf[96];
  for (size_t i = 0; i < fc.hours.size(); i++) {
    const ForecastHour& x = fc.hours[i];
    int n = snprintf(buf, sizeof buf, "%lu|%.1f|%s|%.1f;", (unsigned long)x.t, x.temp, x.symbol.c_str(), x.mm);
    for (int j = 0; j < n && j < (int)sizeof buf; j++) {
      h ^= (uint8_t)buf[j];
      h *= 16777619u;
    }
  }
  return h;
}

}  // namespace lq
