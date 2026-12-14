# Native tests of the platform-independent core (src/core): `make test` in this directory.
# Needs g++ and git; ArduinoJson (header only) is cloned from GitHub at the version that
# platformio.ini pins (a test checks that they match).

ARDUINOJSON_VERSION := v7.4.3
AJ := .deps/ArduinoJson-$(ARDUINOJSON_VERSION)
CXX ?= g++
CXXFLAGS := -std=c++17 -O1 -g -Wall -Wextra -Werror -Wno-maybe-uninitialized -fsanitize=address,undefined -fno-omit-frame-pointer \
	-Isrc -isystem $(AJ)/src
SOURCES := $(wildcard src/core/*.cpp) $(wildcard test/native/*.cpp)
HEADERS := $(wildcard src/core/*.h) $(wildcard test/native/*.h)

test: .build/native-tests
	./.build/native-tests

.build/native-tests: $(SOURCES) $(HEADERS) $(AJ)/src/ArduinoJson.h
	mkdir -p .build
	$(CXX) $(CXXFLAGS) $(SOURCES) -o $@

$(AJ)/src/ArduinoJson.h:
	mkdir -p .deps
	git clone -q --depth 1 --branch $(ARDUINOJSON_VERSION) https://github.com/bblanchon/ArduinoJson.git $(AJ)

clean:
	rm -rf .build

.PHONY: test clean
