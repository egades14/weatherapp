// Log lines to the USB serial port and the latest error, which is also sent to the web app.
#pragma once
#include <string>

void logLine(const char* fmt, ...) __attribute__((format(printf, 1, 2)));

/** Remembers and logs an error; it is reported in the status until clearError(). */
void setError(const std::string& error);
void clearError();
std::string lastError();
