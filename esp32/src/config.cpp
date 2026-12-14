#include "config.h"

#include <Preferences.h>

static const char* NAMESPACE = "lq";

void Config::load() {
  Preferences p;
  p.begin(NAMESPACE, false);
  ssid = p.getString("ssid", "");
  pass = p.getString("pass", "");
  url = p.getString("url", "");
  key = p.getString("key", "");
  std::string bad;
  std::vector<lq::Mac> list;
  if (lq::parseMacList(p.getString("macs", "").c_str(), list, bad)) macs = list;
  hasPlace = p.getBool("place", false);
  lat100 = p.getInt("lat", 0);
  lon100 = p.getInt("lon", 0);
  p.end();
}

void Config::save() const {
  Preferences p;
  p.begin(NAMESPACE, false);
  p.putString("ssid", ssid);
  p.putString("pass", pass);
  p.putString("url", url);
  p.putString("key", key);
  p.putString("macs", lq::formatMacList(macs).c_str());
  p.putBool("place", hasPlace);
  p.putInt("lat", lat100);
  p.putInt("lon", lon100);
  p.end();
}
