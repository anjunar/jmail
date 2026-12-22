#include "frames.h"

#include <algorithm>

#ifndef _WIN32
#include <cerrno>
#include <unistd.h>
#endif

namespace jmail {

namespace {

// How many bytes came, 0 at the end of the stream or on an error.
uint32_t ReadSome(Pipe in, void* buffer, uint32_t length) {
#ifdef _WIN32
  DWORD got = 0;
  return ReadFile(in, buffer, length, &got, nullptr) ? got : 0;
#else
  ssize_t got;
  do got = read(in, buffer, length);
  while (got < 0 && errno == EINTR);
  return got > 0 ? uint32_t(got) : 0;
#endif
}

bool WriteAll(Pipe out, const uint8_t* bytes, size_t length) {
#ifdef _WIN32
  DWORD written = 0;
  return WriteFile(out, bytes, DWORD(length), &written, nullptr) && written == length;
#else
  while (length > 0) {
    const ssize_t written = write(out, bytes, length);
    if (written < 0 && errno == EINTR) continue;
    if (written <= 0) return false;
    bytes += written;
    length -= size_t(written);
  }
  return true;
#endif
}

}  // namespace

bool FrameReader::ReadExactly(void* buffer, uint32_t length) {
  auto* p = static_cast<uint8_t*>(buffer);
  while (length > 0) {
    const uint32_t got = ReadSome(in_, p, length);
    if (got == 0) return false;
    p += got;
    length -= got;
  }
  return true;
}

std::optional<Frame> FrameReader::Next() {
  uint8_t header[9];
  if (!ReadExactly(header, sizeof header)) return std::nullopt;
  const uint32_t length = header[0] | (header[1] << 8) | (header[2] << 16) | (uint32_t(header[3]) << 24);
  const uint8_t kind = header[4];
  const uint32_t id = header[5] | (header[6] << 8) | (header[7] << 16) | (uint32_t(header[8]) << 24);
  if (length < 5 || length > kMaxFrame || kind < 1 || kind > 5) return std::nullopt;
  Frame frame{static_cast<FrameKind>(kind), id, std::string(length - 5, '\0')};
  if (length > 5 && !ReadExactly(frame.payload.data(), length - 5)) return std::nullopt;
  return frame;
}

bool FrameWriter::Write(FrameKind kind, uint32_t id, const std::string& payload) {
  const uint32_t length = static_cast<uint32_t>(payload.size()) + 5;
  if (length > kMaxFrame) return false;
  std::vector<uint8_t> bytes(4 + length);
  for (int i = 0; i < 4; ++i) bytes[i] = uint8_t(length >> (8 * i));
  bytes[4] = uint8_t(kind);
  for (int i = 0; i < 4; ++i) bytes[5 + i] = uint8_t(id >> (8 * i));
  std::copy(payload.begin(), payload.end(), bytes.begin() + 9);
  std::lock_guard<std::mutex> lock(mutex_);
  return WriteAll(out_, bytes.data(), bytes.size());
}

}  // namespace jmail
