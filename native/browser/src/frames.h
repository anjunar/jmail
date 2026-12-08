// The wire format of the browser-host protocol (ARCHITECTURE.md appendix A):
//   u32 length | u8 kind | u32 id | payload   (little endian; length counts kind, id and payload; at most 1 MiB)
#pragma once

#include <windows.h>

#include <cstdint>
#include <mutex>
#include <optional>
#include <string>
#include <vector>

namespace jmail {

enum class FrameKind : uint8_t { Message = 1, Data = 2, End = 3, Abort = 4, Credit = 5 };

struct Frame {
  FrameKind kind;
  uint32_t id;
  std::string payload;
};

constexpr uint32_t kMaxFrame = 1u << 20;

// Blocking reader on a pipe handle. Returns nothing at the end of the stream or on a violation (the host then quits:
// an unknown kind or an over-long frame ends the connection).
class FrameReader {
 public:
  explicit FrameReader(HANDLE in) : in_(in) {}
  std::optional<Frame> Next();

 private:
  bool ReadExactly(void* buffer, uint32_t length);
  HANDLE in_;
};

// Thread-safe writer: frames from different threads do not interleave.
class FrameWriter {
 public:
  explicit FrameWriter(HANDLE out) : out_(out) {}
  bool Write(FrameKind kind, uint32_t id, const std::string& payload);

 private:
  HANDLE out_;
  std::mutex mutex_;
};

}  // namespace jmail
