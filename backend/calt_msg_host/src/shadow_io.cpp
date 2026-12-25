/**
 * Shadow-mode logger I/O for calt_msg_host.
 * Never writes shadow_context.json. Append-only classifications JSONL.
 */

#include "shadow_io.h"
#include "softland_decide.h"

#include <cstdio>
#include <string>
#include <vector>

#ifdef _WIN32
#include <windows.h>
#endif

namespace {

std::wstring BehaviorDirW() {
  std::wstring policy = SoftlandPolicyPathW();
  size_t slash = policy.find_last_of(L"\\/");
  return (slash == std::wstring::npos) ? L"." : policy.substr(0, slash);
}

bool EnsureDir(const std::wstring& dir) {
#ifdef _WIN32
  return CreateDirectoryW(dir.c_str(), nullptr) != 0 || GetLastError() == ERROR_ALREADY_EXISTS;
#else
  (void)dir;
  return true;
#endif
}

std::string ReadFileShareDelete(const std::wstring& path) {
#ifdef _WIN32
  for (int attempt = 0; attempt < 4; ++attempt) {
    HANDLE h = CreateFileW(path.c_str(), GENERIC_READ,
                           FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, nullptr,
                           OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, nullptr);
    if (h == INVALID_HANDLE_VALUE) {
      DWORD err = GetLastError();
      if (err == ERROR_FILE_NOT_FOUND) return {};
      Sleep(15 + attempt * 20);
      continue;
    }
    LARGE_INTEGER sz{};
    if (!GetFileSizeEx(h, &sz) || sz.QuadPart <= 0 || sz.QuadPart > 900 * 1024) {
      CloseHandle(h);
      if (sz.QuadPart > 900 * 1024) return std::string("\x01TOO_LARGE");
      return {};
    }
    std::string body(static_cast<size_t>(sz.QuadPart), '\0');
    DWORD got = 0;
    BOOL ok = ReadFile(h, body.data(), static_cast<DWORD>(body.size()), &got, nullptr);
    CloseHandle(h);
    if (ok && got == body.size()) return body;
    Sleep(15 + attempt * 20);
  }
  return {};
#else
  (void)path;
  return {};
#endif
}

/** Extract top-level JSON array value for key "rows". */
bool ExtractRowsArray(const std::string& msg, std::string& out_array) {
  const std::string needles[] = {"\"rows\":", "\"rows\" :"};
  size_t p = std::string::npos;
  for (const auto& n : needles) {
    p = msg.find(n);
    if (p != std::string::npos) {
      p += n.size();
      break;
    }
  }
  if (p == std::string::npos) return false;
  while (p < msg.size() && (msg[p] == ' ' || msg[p] == '\t' || msg[p] == '\n' || msg[p] == '\r'))
    ++p;
  if (p >= msg.size() || msg[p] != '[') return false;
  int depth = 0;
  bool in_str = false;
  bool esc = false;
  size_t start = p;
  for (size_t i = p; i < msg.size(); ++i) {
    char c = msg[i];
    if (in_str) {
      if (esc) esc = false;
      else if (c == '\\') esc = true;
      else if (c == '"') in_str = false;
      continue;
    }
    if (c == '"') {
      in_str = true;
      continue;
    }
    if (c == '[') ++depth;
    else if (c == ']') {
      --depth;
      if (depth == 0) {
        out_array = msg.substr(start, i - start + 1);
        return true;
      }
    }
  }
  return false;
}

/** Split a JSON array into top-level object substrings. */
std::vector<std::string> SplitJsonObjects(const std::string& array) {
  std::vector<std::string> rows;
  if (array.size() < 2 || array.front() != '[') return rows;
  size_t i = 1;
  while (i < array.size()) {
    while (i < array.size() && (array[i] == ' ' || array[i] == '\t' || array[i] == '\n' ||
                                array[i] == '\r' || array[i] == ','))
      ++i;
    if (i >= array.size() || array[i] == ']') break;
    if (array[i] != '{') break;
    int depth = 0;
    bool in_str = false;
    bool esc = false;
    size_t start = i;
    for (; i < array.size(); ++i) {
      char c = array[i];
      if (in_str) {
        if (esc) esc = false;
        else if (c == '\\') esc = true;
        else if (c == '"') in_str = false;
        continue;
      }
      if (c == '"') {
        in_str = true;
        continue;
      }
      if (c == '{') ++depth;
      else if (c == '}') {
        --depth;
        if (depth == 0) {
          rows.push_back(array.substr(start, i - start + 1));
          ++i;
          break;
        }
      }
    }
  }
  return rows;
}

std::string TodayYmdLocal() {
#ifdef _WIN32
  SYSTEMTIME st;
  GetLocalTime(&st);
  char buf[16];
  snprintf(buf, sizeof(buf), "%04u-%02u-%02u", st.wYear, st.wMonth, st.wDay);
  return buf;
#else
  return "1970-01-01";
#endif
}

}  // namespace

std::wstring ShadowContextPathW() { return BehaviorDirW() + L"\\shadow_context.json"; }

std::wstring ShadowLogPathWForToday() {
  std::string ymd = TodayYmdLocal();
  std::wstring w(ymd.begin(), ymd.end());
  return BehaviorDirW() + L"\\shadow_classifications-" + w + L".jsonl";
}

std::string ShadowGetContextJson() {
  std::wstring path = ShadowContextPathW();
  std::string body = ReadFileShareDelete(path);
  if (body == "\x01TOO_LARGE") {
    return R"({"type":"get_shadow_context","ok":false,"error":"context_too_large"})";
  }
  if (body.empty()) {
    return R"({"type":"get_shadow_context","ok":false,"error":"context_missing","context_missing":true})";
  }
  // Reply must stay under browser 1 MB limit; body already capped at 900 KB.
  return std::string("{\"type\":\"get_shadow_context\",\"ok\":true,\"context_missing\":false,\"document\":") +
         body + "}";
}

std::string ShadowLogAppendJson(const std::string& msg) {
  std::string array;
  if (!ExtractRowsArray(msg, array)) {
    return R"({"type":"shadow_log","ok":false,"error":"rows_missing"})";
  }
  std::vector<std::string> rows = SplitJsonObjects(array);
  if (rows.empty()) {
    return R"({"type":"shadow_log","ok":true,"written":0})";
  }
  if (rows.size() > 80) {
    return R"({"type":"shadow_log","ok":false,"error":"batch_too_large"})";
  }

  std::wstring dir = BehaviorDirW();
  EnsureDir(dir);
  std::wstring path = ShadowLogPathWForToday();

  std::string blob;
  blob.reserve(rows.size() * 256);
  for (const auto& row : rows) {
    blob.append(row);
    blob.push_back('\n');
  }

#ifdef _WIN32
  HANDLE h = CreateFileW(path.c_str(), FILE_APPEND_DATA,
                         FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, nullptr,
                         OPEN_ALWAYS, FILE_ATTRIBUTE_NORMAL, nullptr);
  if (h == INVALID_HANDLE_VALUE) {
    return R"({"type":"shadow_log","ok":false,"error":"open_failed"})";
  }
  DWORD wrote = 0;
  BOOL ok = WriteFile(h, blob.data(), static_cast<DWORD>(blob.size()), &wrote, nullptr);
  FlushFileBuffers(h);
  CloseHandle(h);
  if (!ok || wrote != blob.size()) {
    return R"({"type":"shadow_log","ok":false,"error":"write_failed"})";
  }
#else
  (void)blob;
  return R"({"type":"shadow_log","ok":false,"error":"unsupported"})";
#endif

  char buf[96];
  snprintf(buf, sizeof(buf),
           "{\"type\":\"shadow_log\",\"ok\":true,\"written\":%zu}", rows.size());
  return buf;
}
