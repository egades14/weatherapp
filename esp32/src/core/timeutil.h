// Calendar arithmetic without the C library's time zone handling.
#pragma once
#include <stdint.h>

namespace lq {

/** Days since 1970-01-01 of a proleptic Gregorian date. */
int64_t daysFromCivil(int64_t y, unsigned m, unsigned d);

/** "2026-12-10T21:00:00Z" (or +00:00) to unix seconds; -1 if not valid. */
int64_t parseIsoUtc(const char* s);

/** An HTTP date, "Thu, 10 Dec 2026 21:00:00 GMT", to unix seconds; -1 if not valid. */
int64_t parseHttpDate(const char* s);

/** Division rounding towards minus infinity. */
int64_t floorDiv(int64_t a, int64_t b);

}  // namespace lq
