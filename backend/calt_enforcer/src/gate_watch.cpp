#include "gate_watch.h"

#include "kill.h"
#include "productivity_store.h"

#include <windows.h>
#include <tlhelp32.h>

#include <cstdio>
#include <fstream>
#include <sstream>
#include <string>
#include <vector>

namespace {

// Gate alarm runs every 1 min; Chromium MV3 can throttle alarms when unfocused/idle.
// 5 min catches a genuinely removed/disabled Gate without false-killing Edge.
constexpr double kDeadS = 300.0;
constexpr DWORD kStartupGraceMs = 90000;
constexpr int kDeadStrikesNeeded = 5;
constexpr DWORD kCloseCooldownMs = 120000;
/** After Edge relaunches, give Gate SW + msg_host time to write a fresh heartbeat. */
constexpr DWORD kEdgeRecoveryGraceMs = 120000;
/** After Windows resumes from sleep/hibernate, give Gate time to refresh heartbeat. */
constexpr DWORD kWakeGraceMs = 120000;
/** Wall-clock jump between consecutive ticks that indicates system sleep/wake. */
constexpr ULONGLONG kSleepJump100Ns = 20ULL * 10000000ULL;  // 20 seconds

DWORD gProcessStartMs = 0;
int gDeadStrikes = 0;
DWORD gLastCloseMs = 0;
ULONGLONG gLastWall100Ns = 0;
DWORD gWakeGraceUntilMs = 0;

std::string ReadFileUtf8(const std::wstring& path) {
  std::ifstream in(path.c_str(), std::ios::binary);
  if (!in) return {};
  std::ostringstream ss;
  ss << in.rdbuf();
  return ss.str();
}

bool JsonStringNear(const std::string& body, const char* key, std::string* out) {
  if (!out) return false;
  std::string needle = std::string("\"") + key + "\"";
  size_t p = body.find(needle);
  if (p == std::string::npos) return false;
  size_t colon = body.find(':', p + needle.size());
  if (colon == std::string::npos) return false;
  size_t i = colon + 1;
  while (i < body.size() &&
         (body[i] == ' ' || body[i] == '\t' || body[i] == '\r' || body[i] == '\n'))
    ++i;
  if (i >= body.size() || body[i] != '"') return false;
  ++i;
  std::string tok;
  while (i < body.size() && body[i] != '"') {
    if (body[i] == '\\' && i + 1 < body.size()) {
      tok.push_back(body[i + 1]);
      i += 2;
      continue;
    }
    tok.push_back(body[i++]);
  }
  *out = tok;
  return true;
}

std::string IsoLocalNow() {
  SYSTEMTIME st;
  GetLocalTime(&st);
  char buf[40];
  snprintf(buf, sizeof(buf), "%04u-%02u-%02uT%02u:%02u:%02u", st.wYear, st.wMonth, st.wDay,
           st.wHour, st.wMinute, st.wSecond);
  return buf;
}

std::string NormalizeIsoForCompare(std::string s) {
  if (s.empty() || s == "null") return {};
  if (!s.empty() && (s.back() == 'Z' || s.back() == 'z')) s.pop_back();
  size_t plus = s.find('+');
  if (plus != std::string::npos && plus > 10) s = s.substr(0, plus);
  if (s.size() > 19) s = s.substr(0, 19);
  return s;
}

bool FreeUntilActive(const std::string& free_until) {
  std::string u = NormalizeIsoForCompare(free_until);
  if (u.empty()) return false;
  return u > IsoLocalNow();
}

ULONGLONG NowWall100Ns() {
  FILETIME nowFt{};
  GetSystemTimeAsFileTime(&nowFt);
  ULARGE_INTEGER b{};
  b.LowPart = nowFt.dwLowDateTime;
  b.HighPart = nowFt.dwHighDateTime;
  return b.QuadPart;
}

/** Age in seconds of ISO-Z heartbeat `at` field; negative if unparseable/missing. */
double HeartbeatAgeS(const std::string& body) {
  std::string at;
  if (!JsonStringNear(body, "at", &at) || at.size() < 19) return -1.0;
  SYSTEMTIME st{};
  st.wYear = (WORD)atoi(at.c_str());
  st.wMonth = (WORD)atoi(at.c_str() + 5);
  st.wDay = (WORD)atoi(at.c_str() + 8);
  st.wHour = (WORD)atoi(at.c_str() + 11);
  st.wMinute = (WORD)atoi(at.c_str() + 14);
  st.wSecond = (WORD)atoi(at.c_str() + 17);
  FILETIME ft;
  if (!SystemTimeToFileTime(&st, &ft)) return -1.0;
  ULARGE_INTEGER a{};
  a.LowPart = ft.dwLowDateTime;
  a.HighPart = ft.dwHighDateTime;
  ULONGLONG now = NowWall100Ns();
  if (now < a.QuadPart) return 0.0;
  return (double)(now - a.QuadPart) / 10000000.0;
}

void AppendGateCloseLog(const std::wstring& behaviorDir, int killed, double hbAgeS,
                        const std::string& hbSource) {
  std::wstring path = behaviorDir + L"\\enforcer_kills.log";
  FILE* f = nullptr;
#if defined(_MSC_VER)
  _wfopen_s(&f, path.c_str(), L"ab");
#else
  f = _wfopen(path.c_str(), L"ab");
#endif
  if (!f) return;
  SYSTEMTIME st;
  GetLocalTime(&st);
  fprintf(f,
          "%04u-%02u-%02u %02u:%02u:%02u gate_watch close msedge killed=%d hb_age_s=%.1f "
          "hb_source=%s\n",
          st.wYear, st.wMonth, st.wDay, st.wHour, st.wMinute, st.wSecond, killed, hbAgeS,
          hbSource.empty() ? "none" : hbSource.c_str());
  fclose(f);
}

/** Youngest msedge.exe age in ms; MAXDWORD if none. Prevents kill-storm while Gate boots. */
DWORD YoungestMsedgeAgeMs() {
  HANDLE snap = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0);
  if (snap == INVALID_HANDLE_VALUE) return MAXDWORD;
  PROCESSENTRY32W pe{};
  pe.dwSize = sizeof(pe);
  DWORD youngest = MAXDWORD;
  ULONGLONG now = NowWall100Ns();
  if (Process32FirstW(snap, &pe)) {
    do {
      if (_wcsicmp(pe.szExeFile, L"msedge.exe") != 0) continue;
      HANDLE h = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, pe.th32ProcessID);
      if (!h) continue;
      FILETIME create{}, exitT{}, kernel{}, user{};
      if (GetProcessTimes(h, &create, &exitT, &kernel, &user)) {
        ULARGE_INTEGER c{};
        c.LowPart = create.dwLowDateTime;
        c.HighPart = create.dwHighDateTime;
        if (now >= c.QuadPart) {
          DWORD ageMs = (DWORD)((now - c.QuadPart) / 10000ULL);
          if (ageMs < youngest) youngest = ageMs;
        }
      }
      CloseHandle(h);
    } while (Process32NextW(snap, &pe));
  }
  CloseHandle(snap);
  return youngest;
}

}  // namespace

GateWatchTickResult TickGateWatch(const std::wstring& behaviorDir) {
  GateWatchTickResult out;
  const DWORD nowMs = GetTickCount();
  if (gProcessStartMs == 0) gProcessStartMs = nowMs;

  // Detect sleep/hibernate resume via wall-clock jump and grant grace so Gate can ping.
  const ULONGLONG wallNow = NowWall100Ns();
  if (gLastWall100Ns != 0 && wallNow > gLastWall100Ns &&
      (wallNow - gLastWall100Ns) > kSleepJump100Ns) {
    gWakeGraceUntilMs = nowMs + kWakeGraceMs;
    gDeadStrikes = 0;
  }
  gLastWall100Ns = wallNow;

  if (gWakeGraceUntilMs != 0 && (int)(gWakeGraceUntilMs - nowMs) > 0) {
    gDeadStrikes = 0;
    return out;
  }

  ProductivitySoftland soft;
  if (!ProductivityLoadSoftland(soft) || !soft.softland_enabled) {
    gDeadStrikes = 0;
    return out;
  }
  // Free / reward browsing: never close Edge for a missing extension.
  if (soft.reward_day_active || FreeUntilActive(soft.free_until)) {
    gDeadStrikes = 0;
    return out;
  }

  if (nowMs - gProcessStartMs < kStartupGraceMs) {
    gDeadStrikes = 0;
    return out;
  }

  const std::string hb = ReadFileUtf8(behaviorDir + L"\\gate_heartbeat.json");
  const double age = HeartbeatAgeS(hb);
  const bool dead = (age < 0.0) || (age > kDeadS);
  out.candidate = dead;
  if (!dead) {
    gDeadStrikes = 0;
    out.strikes = 0;
    return out;
  }

  // If Edge is not running, do not accumulate strikes; if freshly launched, give Gate time.
  const DWORD edgeAge = YoungestMsedgeAgeMs();
  if (edgeAge == MAXDWORD || edgeAge < kEdgeRecoveryGraceMs) {
    gDeadStrikes = 0;
    out.strikes = 0;
    return out;
  }

  ++gDeadStrikes;
  out.strikes = gDeadStrikes;
  if (gDeadStrikes < kDeadStrikesNeeded) return out;
  if (gLastCloseMs && (nowMs - gLastCloseMs) < kCloseCooldownMs) return out;

  std::string hbSource;
  JsonStringNear(hb, "source", &hbSource);
  KillResult kr = KillMatchingExes({L"msedge.exe"}, L"Gate extension not running.");
  out.killed = kr.killed;
  out.last_exe = kr.last_exe;
  out.last_pid = kr.last_pid;
  if (kr.killed > 0) {
    gLastCloseMs = nowMs;
    gDeadStrikes = 0;
    AppendGateCloseLog(behaviorDir, kr.killed, age, hbSource);
  }
  return out;
}
