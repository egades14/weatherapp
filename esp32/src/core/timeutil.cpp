#include "timeutil.h"

#include <string.h>

namespace lq {

int64_t daysFromCivil(int64_t y, unsigned m, unsigned d) {
  // Howard Hinnant's algorithm
  y -= m <= 2;
  const int64_t era = (y >= 0 ? y : y - 399) / 400;
  const unsigned yoe = (unsigned)(y - era * 400);
  const unsigned doy = (153 * (m > 2 ? m - 3 : m + 9) + 2) / 5 + d - 1;
  const unsigned doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
  return era * 146097 + (int64_t)doe - 719468;
}

static bool digits(const char* s, int n, int& out) {
  out = 0;
  for (int i = 0; i < n; i++) {
    if (s[i] < '0' || s[i] > '9') return false;
    out = out * 10 + (s[i] - '0');
  }
  return true;
}

static int daysInMonth(int y, int m) {
  static const int days[] = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
  bool leap = (y % 4 == 0 && y % 100 != 0) || y % 400 == 0;
  return m == 2 && leap ? 29 : days[m - 1];
}

static int64_t fromParts(int y, int mo, int d, int h, int mi, int s) {
  if (mo < 1 || mo > 12 || d < 1 || d > daysInMonth(y, mo) || h > 23 || mi > 59 || s > 60) return -1;
  return daysFromCivil(y, (unsigned)mo, (unsigned)d) * 86400 + h * 3600 + mi * 60 + s;
}

int64_t parseIsoUtc(const char* s) {
  if (s == nullptr || strlen(s) < 20) return -1;
  int y, mo, d, h, mi, sec;
  if (!digits(s, 4, y) || s[4] != '-' || !digits(s + 5, 2, mo) || s[7] != '-' || !digits(s + 8, 2, d) ||
      s[10] != 'T' || !digits(s + 11, 2, h) || s[13] != ':' || !digits(s + 14, 2, mi) || s[16] != ':' ||
      !digits(s + 17, 2, sec)) {
    return -1;
  }
  const char* z = s + 19;
  if (!(strcmp(z, "Z") == 0 || strcmp(z, "+00:00") == 0)) return -1;
  return fromParts(y, mo, d, h, mi, sec);
}

int64_t parseHttpDate(const char* s) {
  // IMF-fixdate: "Thu, 10 Dec 2026 21:00:00 GMT"
  static const char* months[] = {"Jan", "Feb", "Mar", "Apr", "May", "Jun",
                                 "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
  if (s == nullptr || strlen(s) != 29 || s[3] != ',' || s[4] != ' ' || s[7] != ' ' || s[11] != ' ' ||
      s[16] != ' ' || s[19] != ':' || s[22] != ':' || strcmp(s + 25, " GMT") != 0) {
    return -1;
  }
  int d, y, h, mi, sec;
  if (!digits(s + 5, 2, d) || !digits(s + 12, 4, y) || !digits(s + 17, 2, h) || !digits(s + 20, 2, mi) ||
      !digits(s + 23, 2, sec)) {
    return -1;
  }
  int mo = 0;
  for (int i = 0; i < 12; i++) {
    if (strncmp(s + 8, months[i], 3) == 0) mo = i + 1;
  }
  if (mo == 0) return -1;
  return fromParts(y, mo, d, h, mi, sec);
}

int64_t floorDiv(int64_t a, int64_t b) {
  int64_t q = a / b;
  if ((a % b != 0) && ((a < 0) != (b < 0))) q--;
  return q;
}

}  // namespace lq
