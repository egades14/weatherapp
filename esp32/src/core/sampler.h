// From advertisements to minute rows: Sampler keeps the latest packet of each sensor and gives one
// sample per sensor per minute; Pipeline stamps samples with the wall clock (holding them until the
// clock is known, at most six hours) and keeps rows until they are written to the flash queue.
#pragma once
#include <stddef.h>
#include <stdint.h>

#include <vector>

#include "row.h"
#include "ruuvi.h"
#include "text.h"

namespace lq {

struct Sample {
  uint64_t monoMs = 0;  // monotonic time of the packet
  Mac mac = {{0, 0, 0, 0, 0, 0}};
  Reading reading;
  int rssi = 0;
};

struct TagInfo {
  Mac mac = {{0, 0, 0, 0, 0, 0}};
  Reading last;
  int rssi = 0;
  uint64_t lastMs = 0;
  uint32_t packets = 0;
};

class Sampler {
 public:
  static const size_t MAX_TAGS = 8;

  /** Only these sensors are recorded; an empty list records every Ruuvi heard (up to MAX_TAGS). */
  void setAllowed(const std::vector<Mac>& macs) { allowed_ = macs; }

  /** One decoded, plausible advertisement. False if the sensor is not recorded. */
  bool onPacket(const Mac& mac, const Reading& r, int rssi, uint64_t monoMs);

  /**
   * Call often. When the minute changes (wall clock minutes once offsetMs is known, uptime minutes
   * before that), the latest packet of each sensor heard during the minute is appended to `out`.
   */
  void tick(uint64_t monoMs, bool wallKnown, int64_t offsetMs, std::vector<Sample>& out);

  size_t tagCount() const { return count_; }
  const TagInfo& tag(size_t i) const { return slots_[i].info; }
  uint32_t ignored() const { return ignored_; }

 private:
  struct Slot {
    TagInfo info;
    bool pending = false;
    Sample sample;
  };
  Slot slots_[MAX_TAGS];
  size_t count_ = 0;
  std::vector<Mac> allowed_;
  bool started_ = false;
  bool wallMinute_ = false;
  int64_t minute_ = 0;
  uint32_t ignored_ = 0;
};

class Pipeline {
 public:
  static const size_t MAX_UNSYNCED = 720;               // six hours of two sensors
  static const uint64_t MAX_WAIT_MS = 6ULL * 3600 * 1000;
  static const size_t MAX_ROWS = 2000;                  // rows waiting for the flash queue

  /** offsetMs: wall clock minus monotonic time, used when wallKnown. */
  void add(const std::vector<Sample>& samples, uint64_t monoMs, bool wallKnown, int64_t offsetMs);

  /** Moves the rows waiting for the queue to `out`, oldest first. */
  void take(std::vector<Row>& out);

  /** Gives back rows[from..] that the queue could not store; they stay ahead of newer rows. */
  void putBack(const std::vector<Row>& rows, size_t from);

  size_t unsynced() const { return unsynced_.size(); }
  size_t pending() const { return rows_.size(); }
  uint32_t dropped() const { return dropped_; }

  static Row toRow(const Sample& s, int64_t offsetMs);

 private:
  void append(const Row& r);
  std::vector<Sample> unsynced_;
  std::vector<Row> rows_;
  uint32_t dropped_ = 0;
};

}  // namespace lq
