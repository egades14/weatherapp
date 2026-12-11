// Lounassää home recorder: listens to RuuviTags, keeps one reading per sensor per minute in a flash
// queue and sends the queue every five minutes to the Apps Script web app, together with its status
// and the MET Norway forecast for the place set on the settings page. Specification: the
// "Kotitallentaja ja verkkosivu" chapter; settings page: hold BOOT for five seconds.
#include <Arduino.h>
#include <LittleFS.h>
#include <NimBLEDevice.h>
#include <WiFi.h>
#include <esp_system.h>
#include <esp_task_wdt.h>
#include <esp_timer.h>
#include <freertos/FreeRTOS.h>
#include <freertos/semphr.h>
#include <time.h>

#include "config.h"
#include "core/payload.h"
#include "core/queue.h"
#include "core/ruuvi.h"
#include "core/sampler.h"
#include "core/text.h"
#include "fs_storage.h"
#include "log.h"
#include "net.h"
#include "portal.h"

#ifndef FW_VERSION
#define FW_VERSION "dev"
#endif

static const int BOOT_PIN = 9;  // the BOOT button of the XIAO ESP32C3
static const uint64_t BUTTON_HOLD_MS = 5000;
static const uint64_t FIRST_CYCLE_MS = 60 * 1000ULL;
static const uint64_t CYCLE_MS = 5 * 60 * 1000ULL;
static const uint64_t BACKLOG_CYCLE_MS = 30 * 1000ULL;
static const uint64_t FORECAST_MS = 60 * 60 * 1000ULL;
static const uint64_t FORECAST_MAX_MS = 3 * 60 * 60 * 1000ULL;
static const uint64_t FORECAST_RETRY_MS = 15 * 60 * 1000ULL;
static const uint64_t NO_SUCCESS_RESTART_MS = 6 * 60 * 60 * 1000ULL;
static const uint32_t PORTAL_TIMEOUT_MS = 5 * 60 * 1000;
static const uint32_t QUEUE_MAX_ROWS = 48000;  // over two weeks of two sensors
static const int MAX_BATCHES = 10;
static const uint32_t WATCHDOG_S = 120;

static Config gCfg;
static LittleFsStorage gStorage("/littlefs");
static lq::Queue gQueue(gStorage, "/q", QUEUE_MAX_ROWS);
static lq::Sampler gSampler;
static lq::Pipeline gPipeline;
static SemaphoreHandle_t gLock;
static uint32_t gRejected = 0;
static bool gFsOk = false;

static lq::Forecast gForecast;
static bool gForecastDirty = false;
static uint32_t gForecastSentHash = 0;
static std::string gLastModified;
static uint64_t gNextForecast = 0;
static std::string gForecastState = "ei paikkaa";

static uint64_t gNextCycle = 0;
static uint64_t gLastSuccess = 0;
static uint64_t gButtonDown = 0;
static bool gButtonDone = false;

static uint64_t monoMs() {
  return (uint64_t)(esp_timer_get_time() / 1000);
}

/** The sampler is shared with the Bluetooth task. */
struct Locked {
  Locked() { xSemaphoreTake(gLock, portMAX_DELAY); }
  ~Locked() { xSemaphoreGive(gLock); }
};

class ScanCallbacks : public NimBLEAdvertisedDeviceCallbacks {
  void onResult(NimBLEAdvertisedDevice* dev) override {
    std::string data = dev->getManufacturerData();
    lq::Reading r;
    if (!lq::decodeRuuviManufacturerData((const uint8_t*)data.data(), data.size(), r)) return;
    lq::Mac mac;
    if (!lq::parseMac(dev->getAddress().toString(), mac)) return;
    int rssi = dev->getRSSI();
    Locked lock;
    if (lq::implausible(r)) {
      gRejected++;
      return;
    }
    gSampler.onPacket(mac, r, rssi, monoMs());
  }
};

static ScanCallbacks gScanCallbacks;

static const char* resetReason() {
  switch (esp_reset_reason()) {
    case ESP_RST_POWERON: return "poweron";
    case ESP_RST_EXT: return "ext";
    case ESP_RST_SW: return "sw";
    case ESP_RST_PANIC: return "panic";
    case ESP_RST_INT_WDT: return "int_wdt";
    case ESP_RST_TASK_WDT: return "task_wdt";
    case ESP_RST_WDT: return "wdt";
    case ESP_RST_DEEPSLEEP: return "deepsleep";
    case ESP_RST_BROWNOUT: return "brownout";
    case ESP_RST_SDIO: return "sdio";
    default: return "unknown";
  }
}

static void startScanning() {
  NimBLEDevice::init("");
  NimBLEScan* scan = NimBLEDevice::getScan();
  scan->setAdvertisedDeviceCallbacks(&gScanCallbacks, true);
  scan->setActiveScan(false);  // RuuviTags put everything in the advertisement
  scan->setInterval(320);      // listen 60 ms of every 320 ms, leaving air time to Wi-Fi
  scan->setWindow(60);
  scan->setDuplicateFilter(false);
  scan->setMaxResults(0);  // nothing is stored, every advertisement goes to the callback
  scan->start(0, nullptr, false);
}

static void flushToQueue() {
  std::vector<lq::Row> rows;
  gPipeline.take(rows);
  if (rows.empty()) return;
  size_t stored = gFsOk ? gQueue.push(rows) : 0;
  if (stored < rows.size()) {
    gPipeline.putBack(rows, stored);
    setError("jonoon kirjoitus epäonnistui");
  }
}

static void restartNow(const char* why) {
  flushToQueue();
  logLine("Käynnistetään uudelleen: %s", why);
  delay(300);
  ESP.restart();
}

static lq::Status makeStatus(uint64_t now) {
  lq::Status st;
  st.uptimeS = now / 1000;
  st.reset = resetReason();
  st.rssi = net::connected() ? WiFi.RSSI() : 0;
  st.heap = ESP.getFreeHeap();
  st.minHeap = ESP.getMinFreeHeap();
  st.queue = gQueue.size() + (uint32_t)gPipeline.pending() + (uint32_t)gPipeline.unsynced();
  st.dropped = gQueue.dropped() + gPipeline.dropped();
  {
    Locked lock;
    st.rejected = gRejected;
    st.tags = (uint32_t)gSampler.tagCount();
  }
  st.fc = gForecastState;
  st.err = lastError();
  return st;
}

static void updateForecast(uint64_t now) {
  if (!gCfg.hasPlace || now < gNextForecast) return;
  uint32_t nowS = (uint32_t)time(nullptr);
  std::string err;
  int64_t expires = -1;
  net::FetchResult r = net::fetchForecast(gCfg, nowS, gForecast, gLastModified, expires, err);
  uint64_t next = FORECAST_MS;
  if (r == net::FETCH_ERROR) {
    gForecastState = "virhe: " + err;
    setError("ennuste: " + err);
    next = FORECAST_RETRY_MS;
  } else {
    gForecastState = "ok";
    if (r == net::FETCH_NEW) {
      logLine("Ennuste haettu: %u tuntia", (unsigned)gForecast.hours.size());
      if (lq::forecastHash(gForecast) != gForecastSentHash) gForecastDirty = true;
    }
    // Never before the Expires time that MET gives, at most three hours
    if (expires > (int64_t)nowS) {
      uint64_t untilExpiry = (uint64_t)(expires - (int64_t)nowS) * 1000;
      if (untilExpiry > next) next = untilExpiry < FORECAST_MAX_MS ? untilExpiry : FORECAST_MAX_MS;
    }
  }
  gNextForecast = monoMs() + next;
}

static void networkCycle(uint64_t now) {
  if (!net::connected()) {
    setError("ei Wi-Fi-yhteyttä");
    return;
  }
  if (!net::timeKnown()) {
    setError("kellonaika puuttuu (NTP)");
    return;
  }
  updateForecast(now);
  if (!gCfg.canPost()) {
    setError("verkkosovelluksen osoite tai avain puuttuu");
    return;
  }
  for (int batch = 0; batch < MAX_BATCHES; batch++) {
    esp_task_wdt_reset();
    std::vector<lq::Row> rows;
    uint32_t segment = 0;
    bool haveRows = gFsOk && gQueue.oldest(rows, segment);
    bool withForecast = gForecastDirty && !gForecast.hours.empty();
    std::string body = lq::buildPayload(gCfg.key.c_str(), FW_VERSION, makeStatus(monoMs()), rows,
                                        withForecast ? &gForecast : nullptr);
    std::string err;
    if (!net::postToScript(gCfg.url, body, err)) {
      setError("lähetys: " + err);
      return;
    }
    if (haveRows) gQueue.remove(segment);
    if (withForecast) {
      gForecastDirty = false;
      gForecastSentHash = lq::forecastHash(gForecast);
    }
    gLastSuccess = monoMs();
    clearError();
    logLine("Lähetetty: %u riviä%s, jonossa %lu", (unsigned)rows.size(), withForecast ? " ja ennuste" : "",
            (unsigned long)gQueue.size());
    if (!haveRows || gQueue.size() == 0) return;
  }
  gNextCycle = monoMs() + BACKLOG_CYCLE_MS;  // a backlog after an outage: continue soon
}

static std::string statusHtml() {
  uint64_t now = monoMs();
  std::vector<lq::TagInfo> tags;
  {
    Locked lock;
    for (size_t i = 0; i < gSampler.tagCount(); i++) tags.push_back(gSampler.tag(i));
  }
  std::string s = "<table><tr><th>Anturi</th><th>Lämpötila</th><th>Signaali</th><th>Kuultu</th></tr>";
  for (size_t i = 0; i < tags.size(); i++) {
    char row[160];
    snprintf(row, sizeof row, "<tr><td>%s</td><td>%.2f °C</td><td>%d dBm</td><td>%lu s sitten</td></tr>",
             lq::macToString(tags[i].mac).c_str(), tags[i].last.tempC, tags[i].rssi,
             (unsigned long)((now - tags[i].lastMs) / 1000));
    s += row;
  }
  if (tags.empty()) s += "<tr><td colspan=\"4\">Ei vielä kuultu yhtään RuuviTagia.</td></tr>";
  s += "</table>";
  char info[200];
  snprintf(info, sizeof info, "<p>Jonossa %lu riviä. Tallentajan MAC %s. Käynnissä %lu min.</p>",
           (unsigned long)(gQueue.size() + gPipeline.pending()), WiFi.macAddress().c_str(),
           (unsigned long)(now / 60000));
  s += info;
  std::string err = lastError();
  if (!err.empty()) s += "<p>Viimeisin virhe: " + lq::htmlEscape(err) + "</p>";
  return s;
}

static void handleButton(uint64_t now) {
  if (digitalRead(BOOT_PIN) != LOW) {
    gButtonDown = 0;
    gButtonDone = false;
    return;
  }
  if (gButtonDown == 0) gButtonDown = now;
  if (!gButtonDone && now - gButtonDown >= BUTTON_HOLD_MS) {
    gButtonDone = true;
    if (!portal::active()) portal::start(gCfg, now, PORTAL_TIMEOUT_MS, statusHtml);
  }
}

void setup() {
  Serial.begin(115200);
#if ARDUINO_USB_MODE && ARDUINO_USB_CDC_ON_BOOT
  Serial.setTxTimeoutMs(0);  // never wait for a computer that is not there
#endif
  delay(300);
  gLock = xSemaphoreCreateMutex();
  logLine("Lounassää-tallentaja %s, käynnistyksen syy: %s", FW_VERSION, resetReason());

  esp_task_wdt_init(WATCHDOG_S, true);
  esp_task_wdt_add(nullptr);
  pinMode(BOOT_PIN, INPUT_PULLUP);

  gCfg.load();
  gSampler.setAllowed(gCfg.macs);
  gFsOk = LittleFS.begin(true) && gQueue.begin();
  if (gFsOk) {
    logLine("Jonossa %lu riviä", (unsigned long)gQueue.size());
  } else {
    setError("tiedostojärjestelmä ei toimi");
  }

  startScanning();
  uint64_t now = monoMs();
  gNextCycle = now + FIRST_CYCLE_MS;
  gLastSuccess = now;
  if (gCfg.hasWifi()) {
    net::begin(gCfg, now);
  } else {
    portal::start(gCfg, now, 0, statusHtml);
  }
}

void loop() {
  esp_task_wdt_reset();
  uint64_t now = monoMs();
  handleButton(now);

  bool synced = net::timeKnown();
  int64_t offset = synced ? net::offsetMs(now) : 0;
  std::vector<lq::Sample> fresh;
  {
    Locked lock;
    gSampler.tick(now, synced, offset, fresh);
  }
  if (!fresh.empty() || (synced && gPipeline.unsynced() > 0)) gPipeline.add(fresh, now, synced, offset);

  if (portal::active()) {
    if (portal::loop(now)) restartNow("asetussivu suljettu");
  } else {
    net::loop(now);
  }

  if (now >= gNextCycle) {
    gNextCycle = now + CYCLE_MS;
    flushToQueue();
    if (!portal::active()) networkCycle(now);
  }

  if (gCfg.hasWifi() && gCfg.canPost() && !portal::active() && now - gLastSuccess > NO_SUCCESS_RESTART_MS) {
    restartNow("ei onnistunutta lähetystä kuuteen tuntiin");
  }
  delay(20);
}
