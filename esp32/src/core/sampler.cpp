#include "sampler.h"

#include "timeutil.h"

namespace lq {

bool Sampler::onPacket(const Mac& mac, const Reading& r, int rssi, uint64_t monoMs) {
  if (!allowed_.empty()) {
    bool ok = false;
    for (size_t i = 0; i < allowed_.size(); i++) ok = ok || allowed_[i] == mac;
    if (!ok) {
      ignored_++;
      return false;
    }
  }
  Slot* slot = nullptr;
  for (size_t i = 0; i < count_; i++) {
    if (slots_[i].info.mac == mac) slot = &slots_[i];
  }
  if (slot == nullptr) {
    if (count_ >= MAX_TAGS) {
      ignored_++;
      return false;
    }
    slot = &slots_[count_++];
    slot->info = TagInfo();
    slot->info.mac = mac;
  }
  slot->info.last = r;
  slot->info.rssi = rssi;
  slot->info.lastMs = monoMs;
  slot->info.packets++;
  slot->pending = true;
  slot->sample.monoMs = monoMs;
  slot->sample.mac = mac;
  slot->sample.reading = r;
  slot->sample.rssi = rssi;
  return true;
}

void Sampler::tick(uint64_t monoMs, bool wallKnown, int64_t offsetMs, std::vector<Sample>& out) {
  int64_t m = wallKnown ? floorDiv((int64_t)monoMs + offsetMs, 60000) : (int64_t)(monoMs / 60000);
  if (!started_) {
    started_ = true;
    minute_ = m;
    wallMinute_ = wallKnown;
    return;
  }
  if (m == minute_ && wallKnown == wallMinute_) return;
  for (size_t i = 0; i < count_; i++) {
    if (slots_[i].pending) {
      out.push_back(slots_[i].sample);
      slots_[i].pending = false;
    }
  }
  minute_ = m;
  wallMinute_ = wallKnown;
}

Row Pipeline::toRow(const Sample& s, int64_t offsetMs) {
  int64_t t = floorDiv((int64_t)s.monoMs + offsetMs, 60000) * 60;
  return makeRow((uint32_t)t, s.mac.data(), s.reading, s.rssi);
}

void Pipeline::append(const Row& r) {
  // The same sensor and minute twice (around the moment the clock was set): keep the later one
  size_t look = rows_.size() < 2 * Sampler::MAX_TAGS ? rows_.size() : 2 * Sampler::MAX_TAGS;
  for (size_t i = 0; i < look; i++) {
    Row& old = rows_[rows_.size() - 1 - i];
    if (old.t == r.t && sameMac(old.mac, r.mac)) {
      old = r;
      return;
    }
  }
  rows_.push_back(r);
  if (rows_.size() > MAX_ROWS) {
    rows_.erase(rows_.begin());
    dropped_++;
  }
}

void Pipeline::add(const std::vector<Sample>& samples, uint64_t monoMs, bool wallKnown, int64_t offsetMs) {
  if (!wallKnown) {
    unsynced_.insert(unsynced_.end(), samples.begin(), samples.end());
    size_t drop = 0;
    while (drop < unsynced_.size() && monoMs > MAX_WAIT_MS && unsynced_[drop].monoMs < monoMs - MAX_WAIT_MS) drop++;
    if (unsynced_.size() - drop > MAX_UNSYNCED) drop = unsynced_.size() - MAX_UNSYNCED;
    if (drop) {
      unsynced_.erase(unsynced_.begin(), unsynced_.begin() + (long)drop);
      dropped_ += (uint32_t)drop;
    }
    return;
  }
  for (size_t i = 0; i < unsynced_.size(); i++) append(toRow(unsynced_[i], offsetMs));
  unsynced_.clear();
  for (size_t i = 0; i < samples.size(); i++) append(toRow(samples[i], offsetMs));
}

void Pipeline::take(std::vector<Row>& out) {
  out.insert(out.end(), rows_.begin(), rows_.end());
  rows_.clear();
}

void Pipeline::putBack(const std::vector<Row>& rows, size_t from) {
  if (from >= rows.size()) return;
  rows_.insert(rows_.begin(), rows.begin() + (long)from, rows.end());
  while (rows_.size() > MAX_ROWS) {
    rows_.erase(rows_.begin());
    dropped_++;
  }
}

}  // namespace lq
