// A small test harness for the native tests (make test).
#pragma once
#include <math.h>
#include <stdint.h>
#include <stdio.h>

#include <sstream>
#include <string>
#include <vector>

namespace check {

struct Case {
  const char* name;
  void (*fn)();
};

std::vector<Case>& cases();
void fail(const char* file, int line, const std::string& what);

struct Register {
  Register(const char* name, void (*fn)()) { cases().push_back(Case{name, fn}); }
};

template <typename T>
std::string show(const T& v) {
  std::ostringstream s;
  s << v;
  return s.str();
}
inline std::string show(const std::string& v) { return "\"" + v + "\""; }
inline std::string show(const char* v) { return v ? "\"" + std::string(v) + "\"" : "null"; }
inline std::string show(uint8_t v) { return std::to_string((int)v); }
inline std::string show(int8_t v) { return std::to_string((int)v); }
inline std::string show(bool v) { return v ? "true" : "false"; }

}  // namespace check

#define TEST(name)                                          \
  static void name();                                       \
  static check::Register register_##name(#name, name);      \
  static void name()

#define CHECK(cond)                                                  \
  do {                                                               \
    if (!(cond)) check::fail(__FILE__, __LINE__, "CHECK(" #cond ")"); \
  } while (0)

#define CHECK_EQ(a, b)                                                                                  \
  do {                                                                                                  \
    const auto& check_a = (a);                                                                          \
    const auto& check_b = (b);                                                                          \
    if (!(check_a == check_b))                                                                          \
      check::fail(__FILE__, __LINE__,                                                                   \
                  std::string(#a " == " #b ": ") + check::show(check_a) + " vs " + check::show(check_b)); \
  } while (0)

#define CHECK_NEAR(a, b, eps)                                                                          \
  do {                                                                                                 \
    double check_a = (a);                                                                              \
    double check_b = (b);                                                                              \
    if (!(fabs(check_a - check_b) <= (eps)))                                                           \
      check::fail(__FILE__, __LINE__,                                                                  \
                  std::string(#a " ~ " #b ": ") + check::show(check_a) + " vs " + check::show(check_b)); \
  } while (0)
