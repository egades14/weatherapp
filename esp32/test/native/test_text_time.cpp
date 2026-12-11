// Settings parsing, escaping and calendar arithmetic.
#include "check.h"
#include "core/text.h"
#include "core/timeutil.h"

using namespace lq;

TEST(macParsing) {
  Mac m;
  CHECK(parseMac("C2:3A:1B:00:11:22", m));
  CHECK_EQ(macToString(m), std::string("C2:3A:1B:00:11:22"));
  CHECK(parseMac("c2-3a-1b-00-11-22", m));
  CHECK_EQ(macToString(m), std::string("C2:3A:1B:00:11:22"));
  CHECK(parseMac("C23A1B001122", m));
  CHECK(!parseMac("C2:3A:1B:00:11", m));
  CHECK(!parseMac("C2:3A:1B:00:11:2G", m));
  CHECK(!parseMac("C2:3A-1B:00:11:22", m));
  CHECK(!parseMac("C23:A1B:001:122", m));
  CHECK(!parseMac("", m));
}

TEST(macLists) {
  std::vector<Mac> list;
  std::string bad;
  CHECK(parseMacList("", list, bad));
  CHECK(list.empty());
  CHECK(parseMacList("C2:3A:1B:00:11:22, d1:00:00:00:00:02\nC2:3A:1B:00:11:22;", list, bad));
  CHECK_EQ(list.size(), (size_t)2);
  CHECK_EQ(formatMacList(list), std::string("C2:3A:1B:00:11:22, D1:00:00:00:00:02"));
  CHECK(!parseMacList("C2:3A:1B:00:11:22 xyz", list, bad));
  CHECK_EQ(bad, std::string("xyz"));
}

TEST(coordinates) {
  int32_t lat = 0, lon = 0;
  CHECK_EQ(parseCoords("", lat, lon), COORD_EMPTY);
  CHECK_EQ(parseCoords("   ", lat, lon), COORD_EMPTY);
  CHECK_EQ(parseCoords("67.367, 26.629", lat, lon), COORD_OK);  // as copied from a map
  CHECK_EQ(lat, 6737);
  CHECK_EQ(lon, 2663);
  CHECK_EQ(parseCoords("69,908 27,028", lat, lon), COORD_OK);  // decimal commas
  CHECK_EQ(lat, 6991);
  CHECK_EQ(lon, 2703);
  CHECK_EQ(parseCoords("60.17;24.94", lat, lon), COORD_OK);
  CHECK_EQ(parseCoords("60.17,24.94", lat, lon), COORD_OK);
  CHECK_EQ(lon, 2494);
  CHECK_EQ(parseCoords(" -33.875 , 151.21 ", lat, lon), COORD_OK);
  CHECK_EQ(lat, -3388);
  CHECK_EQ(parseCoords("60,17,24,94", lat, lon), COORD_ERROR);  // ambiguous
  CHECK_EQ(parseCoords("95, 10", lat, lon), COORD_ERROR);
  CHECK_EQ(parseCoords("60.1 24.9 3", lat, lon), COORD_ERROR);
  CHECK_EQ(parseCoords("Oulu", lat, lon), COORD_ERROR);
  CHECK_EQ(parseCoords("60.1.2, 24", lat, lon), COORD_ERROR);
  CHECK_EQ(formatHundredths(6737), std::string("67.37"));
  CHECK_EQ(formatHundredths(-105), std::string("-1.05"));
  CHECK_EQ(formatHundredths(-5), std::string("-0.05"));
  CHECK_EQ(formatHundredths(0), std::string("0.00"));
}

TEST(scriptUrl) {
  CHECK(validScriptUrl("https://script.google.com/macros/s/AKfycbx-ABC_123def/exec"));
  CHECK(validScriptUrl("https://script.google.com/a/macros/example.com/s/AKfycbx123/exec"));
  CHECK(!validScriptUrl("http://script.google.com/macros/s/AKfycbx123/exec"));
  CHECK(!validScriptUrl("https://script.google.com.evil.example/macros/s/x/exec"));
  CHECK(!validScriptUrl("https://script.google.com/macros/s/AKfycbx123/dev"));
  CHECK(!validScriptUrl("https://script.google.com/macros/s/AKfy cbx/exec"));
  CHECK(!validScriptUrl(""));
}

TEST(escaping) {
  CHECK_EQ(jsonEscape("a\"b\\c\nd"), std::string("a\\\"b\\\\c\\u000ad"));
  CHECK_EQ(jsonEscape("äö"), std::string("äö"));
  CHECK_EQ(htmlEscape("<a href=\"x\">'&'</a>"), std::string("&lt;a href=&quot;x&quot;&gt;&#39;&amp;&#39;&lt;/a&gt;"));
  CHECK_EQ(trim("  x y \n"), std::string("x y"));
}

TEST(calendar) {
  CHECK_EQ(daysFromCivil(1970, 1, 1), (int64_t)0);
  CHECK_EQ(daysFromCivil(2026, 12, 10), (int64_t)20797);
  CHECK_EQ(parseIsoUtc("2026-12-10T20:00:00Z"), (int64_t)1796932800);
  CHECK_EQ(parseIsoUtc("2026-12-10T20:00:00+00:00"), (int64_t)1796932800);
  CHECK_EQ(parseIsoUtc("2024-02-29T00:00:00Z"), (int64_t)1709164800);
  CHECK_EQ(parseIsoUtc("2026-02-29T00:00:00Z"), (int64_t)-1);
  CHECK_EQ(parseIsoUtc("2026-12-10T20:00:00+02:00"), (int64_t)-1);
  CHECK_EQ(parseIsoUtc("2026-12-10 20:00:00Z"), (int64_t)-1);
  CHECK_EQ(parseIsoUtc(""), (int64_t)-1);
  CHECK_EQ(parseIsoUtc(nullptr), (int64_t)-1);
  CHECK_EQ(parseHttpDate("Thu, 10 Dec 2026 20:00:00 GMT"), (int64_t)1796932800);
  CHECK_EQ(parseHttpDate("Thu, 10 Dex 2026 20:00:00 GMT"), (int64_t)-1);
  CHECK_EQ(parseHttpDate("Thursday, 10-Dec-26 20:00:00 GMT"), (int64_t)-1);
  CHECK_EQ(floorDiv(-1, 60000), (int64_t)-1);
  CHECK_EQ(floorDiv(59999, 60000), (int64_t)0);
  CHECK_EQ(floorDiv(-60000, 60000), (int64_t)-1);
  CHECK_EQ(floorDiv(-60001, 60000), (int64_t)-2);
}
