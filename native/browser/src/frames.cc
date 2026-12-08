#include "frames.h"

namespace jmail {

bool FrameReader::ReadExactly(void* buffer, uint32_t length) {
  auto* p = static_cast<uint8_t*>(buffer);
  while (length > 0) {
    DWORD got = 0;
    if (!ReadFile(in_, p, length, &got, nullptr) || got == 0) return false;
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
  DWORD written = 0;
  return WriteFile(out_, bytes.data(), DWORD(bytes.size()), &written, nullptr) && written == bytes.size();
}

}  // namespace jmail
