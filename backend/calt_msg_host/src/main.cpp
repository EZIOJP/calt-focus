/**
 * CALT Native Messaging Host — SoftLand get_mode + track_tab + shadow logger.
 * Chrome/Edge: 4-byte LE length + UTF-8 JSON on stdin/stdout.
 *
 * Origin ACL (argv[1] = caller origin):
 * - Shadow extension: ping, get_mode, get_shadow_context, shadow_log only
 * - Gate / SelfTracker / other allowed origins: existing ops; never shadow_log
 */

#include "shadow_io.h"
#include "softland_decide.h"
#include "track_tab.h"

#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>

#ifdef _WIN32
#include <fcntl.h>
#include <io.h>
#include <windows.h>
#endif

namespace {

/** Pinned calt-shadow-logger ID (manifest "key"). */
constexpr const char* kShadowOrigin =
    "chrome-extension://pdpgbknloldligdokmojmfhankcbdiio/";

bool ReadMessage(std::string& out) {
  std::uint32_t len = 0;
  if (std::fread(&len, 4, 1, stdin) != 1) return false;
  if (len == 0 || len > 1024 * 1024) return false;
  out.assign(len, '\0');
  return std::fread(out.data(), 1, len, stdin) == len;
}

void WriteMessage(const std::string& msg) {
  std::uint32_t len = static_cast<std::uint32_t>(msg.size());
  std::fwrite(&len, 4, 1, stdout);
  std::fwrite(msg.data(), 1, len, stdout);
  std::fflush(stdout);
}

bool HasType(const std::string& msg, const char* type) {
  std::string a = std::string("\"type\":\"") + type + "\"";
  std::string b = std::string("\"type\": \"") + type + "\"";
  return msg.find(a) != std::string::npos || msg.find(b) != std::string::npos;
}

std::string ExtractJsonString(const std::string& msg, const char* key) {
  std::string needle = std::string("\"") + key + "\"";
  size_t p = msg.find(needle);
  if (p == std::string::npos) return {};
  size_t colon = msg.find(':', p + needle.size());
  if (colon == std::string::npos) return {};
  size_t i = colon + 1;
  while (i < msg.size() && (msg[i] == ' ' || msg[i] == '\t')) ++i;
  if (i < msg.size() && msg[i] == 'n') return {};
  if (i >= msg.size() || msg[i] != '"') return {};
  ++i;
  std::string tok;
  while (i < msg.size() && msg[i] != '"') {
    if (msg[i] == '\\' && i + 1 < msg.size()) {
      tok.push_back(msg[i + 1]);
      i += 2;
      continue;
    }
    tok.push_back(msg[i++]);
  }
  return tok;
}

bool OriginIsShadow(const std::string& origin) {
  if (origin.empty()) return false;
  if (origin == kShadowOrigin) return true;
  // Tolerate missing trailing slash.
  std::string alt = kShadowOrigin;
  if (!alt.empty() && alt.back() == '/') alt.pop_back();
  return origin == alt;
}

bool ShadowOpAllowed(const std::string& msg) {
  return HasType(msg, "ping") || HasType(msg, "get_mode") ||
         HasType(msg, "get_shadow_context") || HasType(msg, "shadow_log") ||
         HasType(msg, "log_ext_crash");
}

bool GateForbiddenShadow(const std::string& msg) {
  return HasType(msg, "shadow_log") || HasType(msg, "get_shadow_context");
}

}  // namespace

int main(int argc, char** argv) {
#ifdef _WIN32
  _setmode(_fileno(stdin), _O_BINARY);
  _setmode(_fileno(stdout), _O_BINARY);
#endif

  std::string origin;
  if (argc >= 2 && argv[1]) origin = argv[1];
  const bool is_shadow = OriginIsShadow(origin);

  std::string msg;
  while (ReadMessage(msg)) {
    if (is_shadow && !ShadowOpAllowed(msg)) {
      WriteMessage(R"({"type":"error","ok":false,"error":"shadow_origin_denied"})");
      continue;
    }
    if (!is_shadow && GateForbiddenShadow(msg)) {
      WriteMessage(R"({"type":"error","ok":false,"error":"origin_denied_shadow_op"})");
      continue;
    }

    if (HasType(msg, "ping")) {
      TouchGateHeartbeat("ping");
      WriteMessage(
          R"({"type":"pong","ok":true,"host":"calt_msg_host","softland":true,"track":true,"shadow":true})");
      continue;
    }
    if (HasType(msg, "get_mode")) {
      std::string url = ExtractJsonString(msg, "url");
      std::string now = ExtractJsonString(msg, "now");
      SoftlandModeResult r = SoftlandGetMode(url, now);
      TouchGateHeartbeat("get_mode");
      WriteMessage(SoftlandModeResultToJson(r));
      continue;
    }
    if (HasType(msg, "get_shadow_context")) {
      TouchGateHeartbeat("get_shadow_context");
      WriteMessage(ShadowGetContextJson());
      continue;
    }
    if (HasType(msg, "shadow_log")) {
      TouchGateHeartbeat("shadow_log");
      WriteMessage(ShadowLogAppendJson(msg));
      continue;
    }
    if (HasType(msg, "log_ext_crash")) {
      // Append one JSONL crash/error entry from Gate, SelfTracker, or Shadow Logger.
      // Never touches policy or tracked_sessions; caps line size and rotates at 2 MB.
      std::wstring policy = SoftlandPolicyPathW();
      size_t slash = policy.find_last_of(L"\\/");
      std::wstring dir = (slash == std::wstring::npos) ? L"." : policy.substr(0, slash);
      CreateDirectoryW(dir.c_str(), nullptr);
      std::wstring path = dir + L"\\extension_crashes.jsonl";
      std::wstring prev = dir + L"\\extension_crashes.prev.jsonl";
      WIN32_FILE_ATTRIBUTE_DATA fad{};
      if (GetFileAttributesExW(path.c_str(), GetFileExInfoStandard, &fad)) {
        ULARGE_INTEGER sz{};
        sz.LowPart = fad.nFileSizeLow;
        sz.HighPart = fad.nFileSizeHigh;
        if (sz.QuadPart > 2ULL * 1024ULL * 1024ULL) {
          MoveFileExW(path.c_str(), prev.c_str(), MOVEFILE_REPLACE_EXISTING);
        }
      }
      std::string line = msg.size() > 4096 ? msg.substr(0, 4096) : msg;
      for (char& c : line) {
        if (c == '\r' || c == '\n') c = ' ';
      }
      FILE* f = nullptr;
#if defined(_MSC_VER)
      _wfopen_s(&f, path.c_str(), L"ab");
#else
      f = _wfopen(path.c_str(), L"ab");
#endif
      if (f) {
        fwrite(line.data(), 1, line.size(), f);
        fputc('\n', f);
        fclose(f);
        WriteMessage(R"({"type":"log_ext_crash","ok":true})");
      } else {
        WriteMessage(R"({"type":"log_ext_crash","ok":false,"error":"write_failed"})");
      }
      continue;
    }
    if (HasType(msg, "get_softland_doc")) {
      TouchGateHeartbeat("get_softland_doc");
      WriteMessage(SoftlandGateSnapshotJson());
      continue;
    }
    if (HasType(msg, "track_tab") || HasType(msg, "track_heartbeat")) {
      std::string url = ExtractJsonString(msg, "url");
      std::string title = ExtractJsonString(msg, "title");
      std::string domain = ExtractJsonString(msg, "domain");
      if (domain.empty() && !url.empty()) {
        size_t p = url.find("://");
        size_t start = p == std::string::npos ? 0 : p + 3;
        size_t end = url.find('/', start);
        domain = end == std::string::npos ? url.substr(start) : url.substr(start, end - start);
      }
      bool ok = TrackTabToSqlite(url, title, domain);
      if (ok) TouchGateHeartbeat(HasType(msg, "track_heartbeat") ? "track_heartbeat" : "track_tab");
      WriteMessage(ok ? R"({"type":"track_tab","ok":true})"
                      : R"({"type":"track_tab","ok":false,"error":"db_write_failed"})");
      continue;
    }
    if (HasType(msg, "set_quinn_prefs") || HasType(msg, "get_quinn_prefs")) {
      // Quinn permanently off (user decision 2026-11-30): never read or write
      // quinn_dashboard.json; the Gate always sees appeals disabled.
      if (HasType(msg, "set_quinn_prefs")) {
        WriteMessage(R"({"type":"set_quinn_prefs","ok":false,"error":"quinn_permanently_off"})");
      } else {
        WriteMessage(R"({"type":"get_quinn_prefs","ok":true,"appeals_enabled":false,"source":"hard_off"})");
      }
      continue;
    }
    if (HasType(msg, "log_appeal")) {
      std::wstring policy = SoftlandPolicyPathW();
      size_t slash = policy.find_last_of(L"\\/");
      std::wstring dir = (slash == std::wstring::npos) ? L"." : policy.substr(0, slash);
      CreateDirectoryW(dir.c_str(), nullptr);
      std::wstring path = dir + L"\\porn_appeals.jsonl";
      FILE* f = nullptr;
#if defined(_MSC_VER)
      _wfopen_s(&f, path.c_str(), L"ab");
#else
      f = _wfopen(path.c_str(), L"ab");
#endif
      if (f) {
        fwrite(msg.data(), 1, msg.size(), f);
        fputc('\n', f);
        fclose(f);
        WriteMessage(R"({"type":"log_appeal","ok":true})");
      } else {
        WriteMessage(R"({"type":"log_appeal","ok":false,"error":"write_failed"})");
      }
      continue;
    }
    if (HasType(msg, "softland_path")) {
      std::wstring p = SoftlandPolicyPathW();
      std::string narrow;
      int n = WideCharToMultiByte(CP_UTF8, 0, p.c_str(), (int)p.size(), nullptr, 0, nullptr, nullptr);
      narrow.assign(n, '\0');
      WideCharToMultiByte(CP_UTF8, 0, p.c_str(), (int)p.size(), narrow.data(), n, nullptr, nullptr);
      std::string esc;
      for (char c : narrow) {
        if (c == '\\') esc += "\\\\";
        else if (c == '"') esc += "\\\"";
        else esc.push_back(c);
      }
      WriteMessage(std::string("{\"ok\":true,\"path\":\"") + esc + "\"}");
      continue;
    }
    WriteMessage(R"({"type":"error","ok":false,"error":"unknown_message"})");
  }
  return 0;
}
