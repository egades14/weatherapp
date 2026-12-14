// Parsing and formatting of settings and texts: MAC addresses, coordinates, the script address.
#pragma once
#include <stdint.h>

#include <array>
#include <string>
#include <vector>

namespace lq {

typedef std::array<uint8_t, 6> Mac;

/** "C2:3A:1B:00:11:22", "c2-3a-1b-00-11-22" or "C23A1B001122". */
bool parseMac(const std::string& s, Mac& out);
std::string macToString(const uint8_t mac[6]);
std::string macToString(const Mac& mac);

/** MACs separated by commas, semicolons, spaces or new lines. On error `bad` holds the bad item. */
bool parseMacList(const std::string& text, std::vector<Mac>& out, std::string& bad);
std::string formatMacList(const std::vector<Mac>& macs);

enum CoordResult { COORD_EMPTY, COORD_OK, COORD_ERROR };

/**
 * Latitude and longitude as copied from a map ("12.345, 23.456"), with decimal commas
 * ("12,345 23,456") or separated by a semicolon. Rounded to hundredths of a degree (about 1 km).
 */
CoordResult parseCoords(const std::string& text, int32_t& lat100, int32_t& lon100);

/** Hundredths as a decimal number: -105 -> "-1.05". */
std::string formatHundredths(int32_t v);

/** An Apps Script web app address: https://script.google.com/.../exec */
bool validScriptUrl(const std::string& url);

std::string trim(const std::string& s);
std::string jsonEscape(const std::string& s);
std::string htmlEscape(const std::string& s);

}  // namespace lq
