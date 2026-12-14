// Wi-Fi, clock and HTTPS: sending to the web app and fetching the MET Norway forecast.
#pragma once
#include <Arduino.h>

#include <string>

#include "config.h"
#include "core/payload.h"

namespace net {

/** Station mode and the network clock (NTP). */
void begin(const Config& cfg, uint64_t monoMs);

/** Reconnects with growing delays when the connection is lost. */
void loop(uint64_t monoMs);

bool connected();
bool timeKnown();

/** Wall clock in milliseconds minus the monotonic time. */
int64_t offsetMs(uint64_t monoMs);

uint32_t reconnects();

/** Sends the body to the web app and reads its reply behind Google's redirect. */
bool postToScript(const String& url, const std::string& body, std::string& err);

enum FetchResult { FETCH_NEW, FETCH_SAME, FETCH_ERROR };

/**
 * Fetches the forecast for the configured place. `lastModified` is sent as If-Modified-Since when a
 * forecast is already held; `expiresS` gets the Expires header (unix seconds, -1 if none).
 */
FetchResult fetchForecast(const Config& cfg, uint32_t nowS, lq::Forecast& forecast, std::string& lastModified,
                          int64_t& expiresS, std::string& err);

}  // namespace net
