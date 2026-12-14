// Settings page: the board's own open access point with a captive portal.
#pragma once
#include <Arduino.h>

#include <functional>
#include <string>

#include "config.h"

namespace portal {

/**
 * Opens the access point "Lounassaa-tallentaja" and the settings page. timeoutMs 0: open until the
 * settings are saved. statusHtml gives the status part of the page.
 */
void start(Config& cfg, uint64_t monoMs, uint32_t timeoutMs, std::function<std::string()> statusHtml);

bool active();

/** Serves the page; true when the board should restart (settings saved or time out). */
bool loop(uint64_t monoMs);

}  // namespace portal
