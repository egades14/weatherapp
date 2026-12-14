#include "text.h"

#include <math.h>
#include <stdio.h>
#include <stdlib.h>

namespace lq {

static int hexValue(char c) {
  if (c >= '0' && c <= '9') return c - '0';
  if (c >= 'a' && c <= 'f') return c - 'a' + 10;
  if (c >= 'A' && c <= 'F') return c - 'A' + 10;
  return -1;
}

static bool isSpace(char c) {
  return c == ' ' || c == '\t' || c == '\n' || c == '\r';
}

bool parseMac(const std::string& s, Mac& out) {
  std::string hex;
  char sep = 0;
  for (size_t i = 0; i < s.size(); i++) {
    char c = s[i];
    if (c == ':' || c == '-') {
      if (sep && c != sep) return false;
      sep = c;
      // a separator only after every second hex digit
      if (hex.size() % 2 != 0 || hex.empty()) return false;
      continue;
    }
    if (hexValue(c) < 0) return false;
    hex += c;
  }
  if (hex.size() != 12) return false;
  if (sep) {
    // exactly five separators: "AA:BB:CC:DD:EE:FF"
    size_t n = 0;
    for (size_t i = 0; i < s.size(); i++) n += s[i] == sep;
    if (n != 5 || s.size() != 17) return false;
  }
  for (size_t i = 0; i < 6; i++) out[i] = (uint8_t)(hexValue(hex[2 * i]) * 16 + hexValue(hex[2 * i + 1]));
  return true;
}

std::string macToString(const uint8_t mac[6]) {
  char buf[18];
  snprintf(buf, sizeof buf, "%02X:%02X:%02X:%02X:%02X:%02X", mac[0], mac[1], mac[2], mac[3], mac[4], mac[5]);
  return buf;
}

std::string macToString(const Mac& mac) {
  return macToString(mac.data());
}

bool parseMacList(const std::string& text, std::vector<Mac>& out, std::string& bad) {
  out.clear();
  std::string item;
  for (size_t i = 0; i <= text.size(); i++) {
    char c = i < text.size() ? text[i] : ',';
    if (c == ',' || c == ';' || isSpace(c)) {
      if (!item.empty()) {
        Mac m;
        if (!parseMac(item, m)) {
          bad = item;
          return false;
        }
        bool dup = false;
        for (size_t j = 0; j < out.size(); j++) dup = dup || out[j] == m;
        if (!dup) out.push_back(m);
        item.clear();
      }
    } else {
      item += c;
    }
  }
  return true;
}

std::string formatMacList(const std::vector<Mac>& macs) {
  std::string s;
  for (size_t i = 0; i < macs.size(); i++) {
    if (i) s += ", ";
    s += macToString(macs[i]);
  }
  return s;
}

static bool parseDegrees(std::string s, double& out) {
  while (!s.empty() && s[s.size() - 1] == ',') s.erase(s.size() - 1);
  bool dot = s.find('.') != std::string::npos;
  size_t comma = s.find(',');
  if (comma != std::string::npos) {
    if (dot || s.find(',', comma + 1) != std::string::npos) return false;
    s[comma] = '.';
  }
  // digits with an optional sign and one decimal point
  size_t i = 0;
  if (i < s.size() && (s[i] == '-' || s[i] == '+')) i++;
  size_t digits = 0;
  bool point = false;
  for (; i < s.size(); i++) {
    if (s[i] >= '0' && s[i] <= '9') {
      digits++;
    } else if (s[i] == '.' && !point) {
      point = true;
    } else {
      return false;
    }
  }
  if (digits == 0) return false;
  out = strtod(s.c_str(), nullptr);
  return true;
}

CoordResult parseCoords(const std::string& text, int32_t& lat100, int32_t& lon100) {
  std::string s = trim(text);
  if (s.empty()) return COORD_EMPTY;
  std::vector<std::string> parts;
  std::string cur;
  bool semicolon = s.find(';') != std::string::npos;
  bool space = false;
  for (size_t i = 0; i < s.size(); i++) space = space || isSpace(s[i]);
  size_t commas = 0;
  for (size_t i = 0; i < s.size(); i++) commas += s[i] == ',';
  char splitOn = 0;
  if (semicolon) {
    splitOn = ';';
  } else if (space) {
    splitOn = ' ';
  } else if (commas == 1 && s.find('.') != std::string::npos) {
    splitOn = ',';
  } else {
    return COORD_ERROR;
  }
  for (size_t i = 0; i <= s.size(); i++) {
    char c = i < s.size() ? s[i] : splitOn;
    bool cut = splitOn == ' ' ? isSpace(c) || i == s.size() : c == splitOn;
    if (cut) {
      std::string t = trim(cur);
      if (!t.empty() && t != ",") parts.push_back(t);
      cur.clear();
    } else {
      cur += c;
    }
  }
  double lat, lon;
  if (parts.size() != 2 || !parseDegrees(parts[0], lat) || !parseDegrees(parts[1], lon)) return COORD_ERROR;
  if (lat < -90 || lat > 90 || lon < -180 || lon > 180) return COORD_ERROR;
  lat100 = (int32_t)lround(lat * 100);
  lon100 = (int32_t)lround(lon * 100);
  return COORD_OK;
}

std::string formatHundredths(int32_t v) {
  char buf[16];
  long a = v < 0 ? -(long)v : (long)v;
  snprintf(buf, sizeof buf, "%s%ld.%02ld", v < 0 ? "-" : "", a / 100, a % 100);
  return buf;
}

bool validScriptUrl(const std::string& url) {
  const std::string prefix = "https://script.google.com/";
  const std::string suffix = "/exec";
  if (url.size() > 200 || url.size() < prefix.size() + suffix.size() + 10) return false;
  if (url.compare(0, prefix.size(), prefix) != 0) return false;
  if (url.compare(url.size() - suffix.size(), suffix.size(), suffix) != 0) return false;
  if (url.find("/macros/") == std::string::npos) return false;
  for (size_t i = 0; i < url.size(); i++) {
    char c = url[i];
    bool ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '/' ||
              c == ':' || c == '.' || c == '_' || c == '-';
    if (!ok) return false;
  }
  return true;
}

std::string trim(const std::string& s) {
  size_t a = 0;
  size_t b = s.size();
  while (a < b && isSpace(s[a])) a++;
  while (b > a && isSpace(s[b - 1])) b--;
  return s.substr(a, b - a);
}

std::string jsonEscape(const std::string& s) {
  std::string out;
  out.reserve(s.size() + 2);
  for (size_t i = 0; i < s.size(); i++) {
    unsigned char c = (unsigned char)s[i];
    if (c == '"' || c == '\\') {
      out += '\\';
      out += (char)c;
    } else if (c < 0x20) {
      char buf[8];
      snprintf(buf, sizeof buf, "\\u%04x", c);
      out += buf;
    } else {
      out += (char)c;
    }
  }
  return out;
}

std::string htmlEscape(const std::string& s) {
  std::string out;
  out.reserve(s.size());
  for (size_t i = 0; i < s.size(); i++) {
    switch (s[i]) {
      case '&': out += "&amp;"; break;
      case '<': out += "&lt;"; break;
      case '>': out += "&gt;"; break;
      case '"': out += "&quot;"; break;
      case '\'': out += "&#39;"; break;
      default: out += s[i];
    }
  }
  return out;
}

}  // namespace lq
