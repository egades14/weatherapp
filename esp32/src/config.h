// Settings kept in the board's own memory (NVS), set on the settings page. Nothing here is in the repository.
#pragma once
#include <Arduino.h>

#include <vector>

#include "core/text.h"

struct Config {
  String ssid;
  String pass;
  String url;   // web app address, https://script.google.com/macros/s/…/exec
  String key;   // RECORDER_KEY
  std::vector<lq::Mac> macs;  // sensors to record; empty: every Ruuvi heard
  bool hasPlace = false;      // forecast place, hundredths of a degree
  int32_t lat100 = 0;
  int32_t lon100 = 0;

  void load();
  void save() const;
  bool hasWifi() const { return ssid.length() > 0; }
  bool canPost() const { return url.length() > 0 && key.length() > 0; }
};
