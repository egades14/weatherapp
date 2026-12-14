#include "log.h"

#include <Arduino.h>
#include <esp_timer.h>
#include <stdarg.h>

static std::string gError;

void logLine(const char* fmt, ...) {
  char buf[256];
  va_list ap;
  va_start(ap, fmt);
  vsnprintf(buf, sizeof buf, fmt, ap);
  va_end(ap);
  Serial.printf("[%9.1f] %s\n", esp_timer_get_time() / 1e6, buf);
}

void setError(const std::string& error) {
  if (error != gError) logLine("VIRHE: %s", error.c_str());
  gError = error.substr(0, 60);
}

void clearError() {
  gError.clear();
}

std::string lastError() {
  return gError;
}
