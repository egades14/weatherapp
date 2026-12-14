// Rows waiting to be sent, in segment files of at most SEG_ROWS rows. One segment is sent per
// request and removed only after the web app has answered ok. When the queue is full, the oldest
// segments are dropped.
#pragma once
#include <stddef.h>
#include <stdint.h>

#include <string>
#include <vector>

#include "row.h"

namespace lq {

/** The few file operations the queue needs (LittleFS on the device, memory in the tests). */
class Storage {
 public:
  virtual ~Storage() {}
  virtual bool makeDir(const std::string& dir) = 0;
  /** Names of the files in `dir` without the directory part. */
  virtual bool list(const std::string& dir, std::vector<std::string>& names) = 0;
  /** Size in bytes, -1 if the file does not exist. */
  virtual long size(const std::string& path) = 0;
  virtual bool read(const std::string& path, size_t offset, uint8_t* buf, size_t len) = 0;
  /** Appends, creating the file if needed. May write only part of the data when it fails. */
  virtual bool append(const std::string& path, const uint8_t* data, size_t len) = 0;
  virtual bool remove(const std::string& path) = 0;
};

class Queue {
 public:
  static const uint32_t SEG_ROWS = 300;
  static const size_t HEADER = 8;

  Queue(Storage& fs, const std::string& dir, uint32_t maxRows) : fs_(fs), dir_(dir), maxRows_(maxRows) {}

  /** Reads the segments left from earlier runs. */
  bool begin();

  /** Appends rows; returns how many were stored (the rest should be offered again later). */
  size_t push(const std::vector<Row>& rows);

  /** The oldest segment's rows and id; false if the queue is empty. */
  bool oldest(std::vector<Row>& out, uint32_t& id);

  /** Removes a segment after it has been sent. */
  bool remove(uint32_t id);

  uint32_t size() const { return total_; }
  size_t segments() const { return segs_.size(); }
  uint32_t dropped() const { return dropped_; }

  std::string path(uint32_t id) const;

 private:
  struct Seg {
    uint32_t id;
    uint32_t rows;
    bool open;  // whole rows only, so more can be appended
  };
  void dropOldest();
  static void makeHeader(uint8_t* h);
  static bool validHeader(const uint8_t* h);
  static bool parseName(const std::string& name, uint32_t& id);

  Storage& fs_;
  std::string dir_;
  uint32_t maxRows_;
  std::vector<Seg> segs_;
  uint32_t total_ = 0;
  uint32_t dropped_ = 0;
  uint32_t nextId_ = 1;
};

}  // namespace lq
