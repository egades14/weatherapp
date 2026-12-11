// Minute samples, stamping with the clock and the flash queue (on an in-memory file system).
#include <map>

#include "check.h"
#include "core/queue.h"
#include "core/sampler.h"

using namespace lq;

static const int64_t OFFSET = 1796932800000LL;  // wall clock at monotonic 0: 10.12.2026 20.00 UTC

static Mac mac(uint8_t last) {
  Mac m = {{0xC2, 0x3A, 0x1B, 0x00, 0x11, last}};
  return m;
}

static Reading reading(double t) {
  Reading r;
  r.tempC = t;
  r.humidity = 50;
  r.pressureHpa = 1000;
  r.voltage = 3;
  return r;
}

TEST(samplerGivesLatestPacketOfEachMinute) {
  Sampler s;
  std::vector<Sample> out;
  s.tick(0, true, OFFSET, out);
  s.onPacket(mac(1), reading(1), -70, 1000);
  s.onPacket(mac(1), reading(2), -71, 30000);
  s.onPacket(mac(2), reading(10), -80, 40000);
  s.tick(59999, true, OFFSET, out);
  CHECK(out.empty());
  s.tick(60000, true, OFFSET, out);
  CHECK_EQ(out.size(), (size_t)2);
  CHECK_NEAR(out[0].reading.tempC, 2, 1e-9);
  CHECK_EQ(out[0].monoMs, (uint64_t)30000);
  CHECK_EQ(out[1].rssi, -80);
  out.clear();
  s.tick(120000, true, OFFSET, out);  // nothing heard during the minute: no sample
  CHECK(out.empty());
  CHECK_EQ(s.tagCount(), (size_t)2);
  CHECK_EQ(s.tag(0).packets, (uint32_t)2);
}

TEST(samplerAllowListAndTableSize) {
  Sampler s;
  std::vector<Mac> allowed = {mac(1)};
  s.setAllowed(allowed);
  CHECK(s.onPacket(mac(1), reading(1), -70, 0));
  CHECK(!s.onPacket(mac(2), reading(1), -70, 0));
  CHECK_EQ(s.ignored(), (uint32_t)1);
  Sampler all;
  for (uint8_t i = 0; i < Sampler::MAX_TAGS; i++) CHECK(all.onPacket(mac(i), reading(1), -70, 0));
  CHECK(!all.onPacket(mac(200), reading(1), -70, 0));
  CHECK(all.onPacket(mac(0), reading(2), -70, 0));  // known sensors still update
}

TEST(pipelineHoldsSamplesUntilTheClockIsKnown) {
  Sampler s;
  Pipeline p;
  std::vector<Sample> out;
  s.tick(0, false, 0, out);
  s.onPacket(mac(1), reading(1), -70, 5000);
  s.tick(60000, false, 0, out);  // uptime minute changes
  p.add(out, 60000, false, 0);
  out.clear();
  CHECK_EQ(p.unsynced(), (size_t)1);
  std::vector<Row> rows;
  p.take(rows);
  CHECK(rows.empty());

  // The clock becomes known: the waiting sample gets its wall minute
  s.onPacket(mac(1), reading(2), -70, 70000);
  s.tick(80000, true, OFFSET, out);  // the time base changes: pending packets are given out
  p.add(out, 80000, true, OFFSET);
  out.clear();
  p.take(rows);
  CHECK_EQ(rows.size(), (size_t)2);
  CHECK_EQ(rows[0].t, (uint32_t)1796932800);
  CHECK_EQ(rows[1].t, (uint32_t)1796932860);
  CHECK_EQ(p.unsynced(), (size_t)0);
}

TEST(pipelineKeepsOneRowPerSensorAndMinute) {
  Pipeline p;
  std::vector<Sample> in(2);
  in[0].mac = mac(1);
  in[0].monoMs = 1000;
  in[0].reading = reading(1);
  in[1] = in[0];
  in[1].monoMs = 50000;
  in[1].reading = reading(2);
  p.add(in, 60000, true, OFFSET);
  std::vector<Row> rows;
  p.take(rows);
  CHECK_EQ(rows.size(), (size_t)1);
  CHECK_NEAR(rowTempC(rows[0]), 2, 1e-9);
}

TEST(pipelineDropsSamplesWaitingOverSixHours) {
  Pipeline p;
  std::vector<Sample> in(1);
  in[0].mac = mac(1);
  for (uint64_t m = 0; m < 400; m++) {
    in[0].monoMs = m * 60000;
    p.add(in, m * 60000, false, 0);
  }
  CHECK_EQ(p.unsynced(), (size_t)361);  // samples from the last six hours
  CHECK_EQ(p.dropped(), (uint32_t)39);
  std::vector<Sample> two(2, in[0]);
  two[1].mac = mac(2);
  for (uint64_t m = 400; m < 800; m++) {
    two[0].monoMs = two[1].monoMs = m * 60000;
    p.add(two, m * 60000, false, 0);
  }
  CHECK_EQ(p.unsynced(), (size_t)Pipeline::MAX_UNSYNCED);
}

// In-memory Storage; `budget` limits the bytes that can still be written.
class MemStorage : public Storage {
 public:
  std::map<std::string, std::vector<uint8_t>> files;
  long budget = -1;
  bool makeDir(const std::string&) override { return true; }
  bool list(const std::string& dir, std::vector<std::string>& names) override {
    names.clear();
    for (auto& f : files) {
      if (f.first.compare(0, dir.size() + 1, dir + "/") == 0) names.push_back(f.first.substr(dir.size() + 1));
    }
    return true;
  }
  long size(const std::string& path) override {
    auto it = files.find(path);
    return it == files.end() ? -1 : (long)it->second.size();
  }
  bool read(const std::string& path, size_t offset, uint8_t* buf, size_t len) override {
    auto it = files.find(path);
    if (it == files.end() || offset + len > it->second.size()) return false;
    std::copy(it->second.begin() + (long)offset, it->second.begin() + (long)(offset + len), buf);
    return true;
  }
  bool append(const std::string& path, const uint8_t* data, size_t len) override {
    std::vector<uint8_t>& f = files[path];
    size_t n = len;
    if (budget >= 0 && (long)len > budget) n = (size_t)budget;
    f.insert(f.end(), data, data + n);
    if (budget >= 0) budget -= (long)n;
    return n == len;
  }
  bool remove(const std::string& path) override { return files.erase(path) > 0; }
};

static std::vector<Row> rowsFrom(uint32_t first, size_t n) {
  std::vector<Row> rows;
  const uint8_t m[6] = {1, 2, 3, 4, 5, 6};
  for (size_t i = 0; i < n; i++) rows.push_back(makeRow(first + (uint32_t)i * 60, m, reading(i % 50), -70));
  return rows;
}

TEST(queueSegmentsSendAndRemove) {
  MemStorage fs;
  Queue q(fs, "/q", 100000);
  CHECK(q.begin());
  CHECK_EQ(q.push(rowsFrom(1000, 650)), (size_t)650);
  CHECK_EQ(q.size(), (uint32_t)650);
  CHECK_EQ(q.segments(), (size_t)3);
  std::vector<Row> rows;
  uint32_t id = 0;
  CHECK(q.oldest(rows, id));
  CHECK_EQ(rows.size(), (size_t)300);
  CHECK_EQ(rows[0].t, (uint32_t)1000);
  CHECK_EQ(rows[299].t, (uint32_t)1000 + 299 * 60);
  CHECK(q.remove(id));
  CHECK_EQ(q.size(), (uint32_t)350);
  CHECK_EQ(fs.files.size(), (size_t)2);

  // After a restart the queue continues where it was, appending to the last segment
  Queue again(fs, "/q", 100000);
  CHECK(again.begin());
  CHECK_EQ(again.size(), (uint32_t)350);
  CHECK_EQ(again.push(rowsFrom(900000, 10)), (size_t)10);
  CHECK_EQ(again.segments(), (size_t)2);
  CHECK(again.oldest(rows, id));
  CHECK_EQ(rows[0].t, (uint32_t)1000 + 300 * 60);
  CHECK(again.remove(id));
  CHECK(again.oldest(rows, id));
  CHECK_EQ(rows.size(), (size_t)60);
  CHECK_EQ(rows[59].t, (uint32_t)900000 + 9 * 60);
  CHECK(again.remove(id));
  CHECK(!again.oldest(rows, id));
  CHECK_EQ(again.size(), (uint32_t)0);
  CHECK_EQ(again.push(rowsFrom(5, 1)), (size_t)1);
  CHECK_EQ(again.segments(), (size_t)1);
}

TEST(queueDropsOldestWhenFull) {
  MemStorage fs;
  Queue q(fs, "/q", 900);
  q.begin();
  q.push(rowsFrom(0, 1000));
  CHECK_EQ(q.size(), (uint32_t)700);  // 300 + 300 + 100 after the oldest 300 went
  CHECK_EQ(q.dropped(), (uint32_t)300);
  std::vector<Row> rows;
  uint32_t id;
  CHECK(q.oldest(rows, id));
  CHECK_EQ(rows[0].t, (uint32_t)300 * 60);
}

TEST(queueSurvivesPartialWritesAndJunk) {
  MemStorage fs;
  Queue q(fs, "/q", 100000);
  q.begin();
  q.push(rowsFrom(0, 10));
  // Room to fill the first segment, start a second one and write five rows and part of the sixth
  fs.budget = 290 * (long)ROW_BYTES + 8 + 5 * (long)ROW_BYTES + 7;
  CHECK_EQ(q.push(rowsFrom(100000, 400)), (size_t)295);
  CHECK_EQ(q.size(), (uint32_t)305);
  fs.budget = -1;
  CHECK_EQ(q.push(rowsFrom(200000, 2)), (size_t)2);  // the torn segment is never appended to
  CHECK_EQ(q.segments(), (size_t)3);
  fs.files["/q/junk.txt"] = std::vector<uint8_t>(3, 1);
  fs.files["/q/00000099.q"] = std::vector<uint8_t>(30, 0);  // bad header

  Queue again(fs, "/q", 100000);
  CHECK(again.begin());
  CHECK_EQ(again.size(), (uint32_t)307);
  CHECK(fs.files.find("/q/00000099.q") == fs.files.end());
  std::vector<Row> rows;
  uint32_t id;
  CHECK(again.oldest(rows, id));
  CHECK_EQ(rows.size(), (size_t)300);
  CHECK(again.remove(id));
  CHECK(again.oldest(rows, id));
  CHECK_EQ(rows.size(), (size_t)5);
  CHECK_EQ(rows[4].t, (uint32_t)100000 + 294 * 60);
  CHECK(again.remove(id));
  CHECK(again.oldest(rows, id));
  CHECK_EQ(rows.size(), (size_t)2);
  CHECK_EQ(rows[0].t, (uint32_t)200000);
}

TEST(queueWithTornLastSegmentStartsANewOne) {
  MemStorage fs;
  Queue q(fs, "/q", 100000);
  q.begin();
  q.push(rowsFrom(0, 5));
  std::string p = q.path(1);
  fs.files[p].resize(fs.files[p].size() - 3);  // power cut in the middle of the last row
  Queue again(fs, "/q", 100000);
  again.begin();
  CHECK_EQ(again.size(), (uint32_t)4);
  again.push(rowsFrom(1000, 2));
  CHECK_EQ(again.segments(), (size_t)2);
  std::vector<Row> rows;
  uint32_t id;
  CHECK(again.oldest(rows, id));
  CHECK_EQ(rows.size(), (size_t)4);
  CHECK_EQ(rows[3].t, (uint32_t)180);
}
