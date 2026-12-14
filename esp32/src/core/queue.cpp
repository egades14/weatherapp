#include "queue.h"

#include <stdio.h>

#include <algorithm>

namespace lq {

std::string Queue::path(uint32_t id) const {
  char name[16];
  snprintf(name, sizeof name, "%08lu.q", (unsigned long)id);
  return dir_ + "/" + name;
}

void Queue::makeHeader(uint8_t* h) {
  h[0] = 'L';
  h[1] = 'Q';
  h[2] = 1;  // format version
  h[3] = (uint8_t)ROW_BYTES;
  h[4] = h[5] = h[6] = h[7] = 0;
}

bool Queue::validHeader(const uint8_t* h) {
  return h[0] == 'L' && h[1] == 'Q' && h[2] == 1 && h[3] == ROW_BYTES;
}

bool Queue::parseName(const std::string& name, uint32_t& id) {
  if (name.size() != 10 || name.compare(8, 2, ".q") != 0) return false;
  unsigned long v = 0;
  for (size_t i = 0; i < 8; i++) {
    if (name[i] < '0' || name[i] > '9') return false;
    v = v * 10 + (unsigned long)(name[i] - '0');
  }
  if (v == 0) return false;
  id = (uint32_t)v;
  return true;
}

bool Queue::begin() {
  segs_.clear();
  total_ = 0;
  fs_.makeDir(dir_);
  std::vector<std::string> names;
  if (!fs_.list(dir_, names)) return false;
  for (size_t i = 0; i < names.size(); i++) {
    uint32_t id;
    if (!parseName(names[i], id)) continue;
    std::string p = path(id);
    long size = fs_.size(p);
    uint8_t h[HEADER];
    if (size < (long)HEADER || !fs_.read(p, 0, h, HEADER) || !validHeader(h)) {
      fs_.remove(p);
      continue;
    }
    long body = size - (long)HEADER;
    Seg s;
    s.id = id;
    s.rows = (uint32_t)std::min<long>(body / (long)ROW_BYTES, SEG_ROWS);
    s.open = body % (long)ROW_BYTES == 0;
    if (s.rows == 0) {
      fs_.remove(p);
      continue;
    }
    segs_.push_back(s);
  }
  std::sort(segs_.begin(), segs_.end(), [](const Seg& a, const Seg& b) { return a.id < b.id; });
  for (size_t i = 0; i < segs_.size(); i++) {
    total_ += segs_[i].rows;
    if (i + 1 < segs_.size()) segs_[i].open = false;  // only the newest segment takes more rows
  }
  nextId_ = segs_.empty() ? 1 : segs_.back().id + 1;
  while (total_ > maxRows_ && segs_.size() > 1) dropOldest();
  return true;
}

size_t Queue::push(const std::vector<Row>& rows) {
  size_t done = 0;
  std::vector<uint8_t> buf;
  while (done < rows.size()) {
    if (segs_.empty() || !segs_.back().open || segs_.back().rows >= SEG_ROWS) {
      Seg s;
      s.id = nextId_++;
      s.rows = 0;
      s.open = true;
      uint8_t h[HEADER];
      makeHeader(h);
      if (!fs_.append(path(s.id), h, HEADER)) {
        fs_.remove(path(s.id));
        break;
      }
      segs_.push_back(s);
    }
    Seg& s = segs_.back();
    size_t n = std::min<size_t>(SEG_ROWS - s.rows, rows.size() - done);
    buf.resize(n * ROW_BYTES);
    for (size_t i = 0; i < n; i++) encodeRow(rows[done + i], &buf[i * ROW_BYTES]);
    if (!fs_.append(path(s.id), buf.data(), buf.size())) {
      // Part of the rows may have landed: count them and never append to this file again
      long size = fs_.size(path(s.id));
      long body = size - (long)HEADER;
      uint32_t now = body > 0 ? (uint32_t)std::min<long>(body / (long)ROW_BYTES, SEG_ROWS) : 0;
      uint32_t landed = now > s.rows ? now - s.rows : 0;
      if (landed > n) landed = (uint32_t)n;
      s.rows += landed;
      total_ += landed;
      done += landed;
      s.open = false;
      if (s.rows == 0) {
        fs_.remove(path(s.id));
        segs_.pop_back();
      }
      break;
    }
    s.rows += (uint32_t)n;
    total_ += (uint32_t)n;
    done += n;
  }
  while (total_ > maxRows_ && segs_.size() > 1) dropOldest();
  return done;
}

bool Queue::oldest(std::vector<Row>& out, uint32_t& id) {
  out.clear();
  while (!segs_.empty()) {
    const Seg& s = segs_.front();
    std::vector<uint8_t> buf(s.rows * ROW_BYTES);
    if (fs_.read(path(s.id), HEADER, buf.data(), buf.size())) {
      out.resize(s.rows);
      for (uint32_t i = 0; i < s.rows; i++) decodeRow(&buf[i * ROW_BYTES], out[i]);
      id = s.id;
      return true;
    }
    dropOldest();  // unreadable: give up on it rather than block the queue
  }
  return false;
}

bool Queue::remove(uint32_t id) {
  for (size_t i = 0; i < segs_.size(); i++) {
    if (segs_[i].id == id) {
      fs_.remove(path(id));
      total_ -= segs_[i].rows;
      segs_.erase(segs_.begin() + (long)i);
      return true;
    }
  }
  return false;
}

void Queue::dropOldest() {
  if (segs_.empty()) return;
  fs_.remove(path(segs_.front().id));
  total_ -= segs_.front().rows;
  dropped_ += segs_.front().rows;
  segs_.erase(segs_.begin());
}

}  // namespace lq
