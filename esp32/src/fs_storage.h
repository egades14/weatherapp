// The queue's file operations on LittleFS, through the POSIX interface of ESP-IDF's VFS.
#pragma once
#include <dirent.h>
#include <stdio.h>
#include <sys/stat.h>
#include <unistd.h>

#include <string>
#include <vector>

#include "core/queue.h"

class LittleFsStorage : public lq::Storage {
 public:
  /** base: where LittleFS is mounted, "/littlefs" by default. */
  explicit LittleFsStorage(const char* base) : base_(base) {}

  bool makeDir(const std::string& dir) override {
    struct stat st;
    std::string p = full(dir);
    if (stat(p.c_str(), &st) == 0) return S_ISDIR(st.st_mode);
    return mkdir(p.c_str(), 0775) == 0;
  }

  bool list(const std::string& dir, std::vector<std::string>& names) override {
    names.clear();
    DIR* d = opendir(full(dir).c_str());
    if (d == nullptr) return false;
    while (struct dirent* e = readdir(d)) {
      std::string n = e->d_name;
      if (n != "." && n != "..") names.push_back(n);
    }
    closedir(d);
    return true;
  }

  long size(const std::string& path) override {
    struct stat st;
    if (stat(full(path).c_str(), &st) != 0) return -1;
    return (long)st.st_size;
  }

  bool read(const std::string& path, size_t offset, uint8_t* buf, size_t len) override {
    FILE* f = fopen(full(path).c_str(), "rb");
    if (f == nullptr) return false;
    bool ok = fseek(f, (long)offset, SEEK_SET) == 0 && fread(buf, 1, len, f) == len;
    fclose(f);
    return ok;
  }

  bool append(const std::string& path, const uint8_t* data, size_t len) override {
    FILE* f = fopen(full(path).c_str(), "ab");
    if (f == nullptr) return false;
    bool ok = fwrite(data, 1, len, f) == len;
    if (fclose(f) != 0) ok = false;
    return ok;
  }

  bool remove(const std::string& path) override { return unlink(full(path).c_str()) == 0; }

 private:
  std::string full(const std::string& p) const { return base_ + p; }
  std::string base_;
};
