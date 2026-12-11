#include <stdio.h>

#include "check.h"

namespace check {

static int failures = 0;

std::vector<Case>& cases() {
  static std::vector<Case> all;
  return all;
}

void fail(const char* file, int line, const std::string& what) {
  failures++;
  fprintf(stderr, "  FAIL %s:%d: %s\n", file, line, what.c_str());
}

}  // namespace check

int main() {
  int failedCases = 0;
  for (const check::Case& c : check::cases()) {
    int before = check::failures;
    c.fn();
    bool ok = check::failures == before;
    printf("%s %s\n", ok ? "ok  " : "FAIL", c.name);
    failedCases += !ok;
  }
  printf("%zu tests, %d failed\n", check::cases().size(), failedCases);
  return failedCases ? 1 : 0;
}
