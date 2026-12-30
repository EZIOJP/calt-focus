/**
 * SoftLand get_mode — C++ Productivity decide (Prod P3).
 * Reads data/productivity/behavior/softland_policy.json. Never arms OS kills. No Python.
 *
 * NOTE: Schedule / free-window / incubation interpretation is intentionally duplicated
 * here (not via enforcer pipe) so Gate SoftLand still works while calt_enforcer is
 * restarting (Arm fail-open window). Keep in lockstep with enforcer softland_tick /
 * SoftLand mode resolution when changing rules.
 */

#include "softland_decide.h"
#include "../../calt_enforcer/src/confirmed_study.h"

#include <windows.h>

#include <algorithm>
#include <cctype>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <ctime>
#include <fstream>
#include <sstream>
#include <string>
#include <vector>

namespace {

std::string Narrow(const std::wstring& w) {
  if (w.empty()) return {};
  int n = WideCharToMultiByte(CP_UTF8, 0, w.c_str(), (int)w.size(), nullptr, 0, nullptr, nullptr);
  std::string s(n, '\0');
  WideCharToMultiByte(CP_UTF8, 0, w.c_str(), (int)w.size(), s.data(), n, nullptr, nullptr);
  return s;
}

std::string ToLower(std::string s) {
  for (auto& c : s) c = (char)std::tolower((unsigned char)c);
  return s;
}

bool JsonBoolNear(const std::string& body, const char* key, bool* out) {
  std::string needle = std::string("\"") + key + "\"";
  size_t p = body.find(needle);
  if (p == std::string::npos) return false;
  size_t colon = body.find(':', p + needle.size());
  if (colon == std::string::npos) return false;
  size_t i = colon + 1;
  while (i < body.size() && (body[i] == ' ' || body[i] == '\t' || body[i] == '\r' || body[i] == '\n')) ++i;
  if (body.compare(i, 4, "true") == 0) {
    *out = true;
    return true;
  }
  if (body.compare(i, 5, "false") == 0) {
    *out = false;
    return true;
  }
  return false;
}

bool JsonStringNear(const std::string& body, const char* key, std::string* out) {
  std::string needle = std::string("\"") + key + "\"";
  size_t p = body.find(needle);
  if (p == std::string::npos) return false;
  size_t colon = body.find(':', p + needle.size());
  if (colon == std::string::npos) return false;
  size_t i = colon + 1;
  while (i < body.size() && (body[i] == ' ' || body[i] == '\t' || body[i] == '\r' || body[i] == '\n')) ++i;
  if (i < body.size() && body[i] == 'n') {
    *out = "";
    return true;  // null
  }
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

bool JsonIntNear(const std::string& body, const char* key, int* out) {
  std::string needle = std::string("\"") + key + "\"";
  size_t p = body.find(needle);
  if (p == std::string::npos) return false;
  size_t colon = body.find(':', p + needle.size());
  if (colon == std::string::npos) return false;
  size_t i = colon + 1;
  while (i < body.size() && (body[i] == ' ' || body[i] == '\t' || body[i] == '\r' || body[i] == '\n')) ++i;
  if (i >= body.size()) return false;
  if (body[i] == '-' || (body[i] >= '0' && body[i] <= '9')) {
    *out = atoi(body.c_str() + i);
    return true;
  }
  return false;
}

void ParseStringArrayNear(const std::string& body, const char* key, std::vector<std::string>& out) {
  out.clear();
  std::string needle = std::string("\"") + key + "\"";
  size_t p = body.find(needle);
  if (p == std::string::npos) return;
  size_t lb = body.find('[', p);
  if (lb == std::string::npos) return;
  size_t rb = body.find(']', lb);
  if (rb == std::string::npos || rb <= lb) return;
  std::string arr = body.substr(lb, rb - lb + 1);
  size_t i = 0;
  while (i < arr.size()) {
    if (arr[i] == '"') {
      size_t j = i + 1;
      std::string tok;
      while (j < arr.size() && arr[j] != '"') {
        if (arr[j] == '\\' && j + 1 < arr.size()) {
          tok.push_back(arr[j + 1]);
          j += 2;
          continue;
        }
        tok.push_back(arr[j++]);
      }
      if (!tok.empty()) out.push_back(ToLower(tok));
      i = (j < arr.size()) ? j + 1 : j;
      continue;
    }
    ++i;
  }
}

bool FileExistsW(const std::wstring& path) {
  DWORD a = GetFileAttributesW(path.c_str());
  return a != INVALID_FILE_ATTRIBUTES && !(a & FILE_ATTRIBUTE_DIRECTORY);
}

std::wstring JoinPath(const std::wstring& a, const std::wstring& b) {
  if (a.empty()) return b;
  if (a.back() == L'\\' || a.back() == L'/') return a + b;
  return a + L"\\" + b;
}

std::wstring ParentDir(const std::wstring& path) {
  size_t slash = path.find_last_of(L"\\/");
  if (slash == std::wstring::npos) return L".";
  return path.substr(0, slash);
}

std::string ReadFileUtf8(const std::wstring& path) {
  std::ifstream in(Narrow(path), std::ios::binary);
  if (!in) return {};
  std::ostringstream ss;
  ss << in.rdbuf();
  return ss.str();
}

std::string JsonEscape(const std::string& s) {
  std::string o;
  o.reserve(s.size() + 8);
  for (char c : s) {
    if (c == '"' || c == '\\') {
      o.push_back('\\');
      o.push_back(c);
    } else if (c == '\n') {
      o += "\\n";
    } else {
      o.push_back(c);
    }
  }
  return o;
}

std::string HostFromUrl(const std::string& url) {
  std::string u = ToLower(url);
  size_t scheme = u.find("://");
  size_t start = (scheme == std::string::npos) ? 0 : scheme + 3;
  size_t end = u.find_first_of("/?#", start);
  std::string host = (end == std::string::npos) ? u.substr(start) : u.substr(start, end - start);
  size_t colon = host.find(':');
  if (colon != std::string::npos) host = host.substr(0, colon);
  if (host.rfind("www.", 0) == 0) host = host.substr(4);
  return host;
}

bool HostMatches(const std::string& host, const std::string& domain) {
  if (host.empty() || domain.empty()) return false;
  if (host == domain) return true;
  if (host.size() > domain.size() && host.compare(host.size() - domain.size() - 1, domain.size() + 1, "." + domain) == 0)
    return true;
  return false;
}

bool ListMatch(const std::string& host, const std::vector<std::string>& domains) {
  for (const auto& d : domains) {
    if (HostMatches(host, d)) return true;
  }
  return false;
}

// Single SoT: extensions/calt-gate-extension/data/host_seed.json → host_seed.generated.h
#include "host_seed.generated.h"

// WATCH + SOCIAL from host_seed (matches gate DISTRACTION_DOMAINS + social).
const std::vector<std::string>& BuiltinWatch() { return SeedWatchHosts(); }

const std::vector<std::string>& BuiltinAllow() { return SeedAllowHosts(); }

const std::vector<std::string>& BuiltinPornHosts() { return SeedPornHosts(); }

const std::vector<std::string>& BuiltinPornSuffix() { return SeedPornSuffix(); }

/** Sites that are not tubes but routinely surface adult content. */
const std::vector<std::string>& BuiltinSensitiveHosts() { return SeedSensitiveHosts(); }

bool LooksSensitive(const std::string& host) {
  return ListMatch(host, BuiltinSensitiveHosts());
}

bool LooksPorn(const std::string& host) {
  if (host.empty()) return false;
  for (const auto& s : BuiltinPornSuffix()) {
    if (host.size() >= s.size() && host.compare(host.size() - s.size(), s.size(), s) == 0)
      return true;
  }
  if (ListMatch(host, BuiltinPornHosts())) return true;
  // Whole-label match only (avoids Scunthorpe) — labels from host_seed.json.
  {
    std::string labels = host;
    for (char& c : labels) {
      if (c == '.' || c == '-') c = ' ';
    }
    std::string tok;
    auto checkTok = [&](const std::string& t) {
      if (t.size() < 3) return false;
      for (const auto& lab : SeedPornLabels()) {
        if (t == lab) return true;
      }
      return false;
    };
    for (size_t i = 0; i <= labels.size(); ++i) {
      char c = i < labels.size() ? labels[i] : ' ';
      if (c == ' ') {
        if (checkTok(tok)) return true;
        tok.clear();
      } else {
        tok.push_back(c);
      }
    }
  }
  return false;
}

struct LocalNow {
  int weekday = 0;  // 0=Mon .. 6=Sun
  int minutes = 0;
  std::time_t unix = 0;
  std::string ymd;  // YYYY-MM-DD local
};

LocalNow LocalClock() {
  LocalNow n;
  n.unix = std::time(nullptr);
  std::tm local{};
  localtime_s(&local, &n.unix);
  // tm_wday: 0=Sun → convert to Mon=0
  int w = local.tm_wday;
  n.weekday = (w == 0) ? 6 : (w - 1);
  n.minutes = local.tm_hour * 60 + local.tm_min;
  char buf[16];
  snprintf(buf, sizeof(buf), "%04d-%02d-%02d", local.tm_year + 1900, local.tm_mon + 1,
           local.tm_mday);
  n.ymd = buf;
  return n;
}

int ParseHm(const std::string& hm) {
  if (hm.size() < 4) return -1;
  int h = 0, m = 0;
  try {
    h = std::stoi(hm.substr(0, 2));
    size_t colon = hm.find(':');
    if (colon != std::string::npos) m = std::stoi(hm.substr(colon + 1));
  } catch (...) {
    return -1;
  }
  return h * 60 + m;
}

bool InWindow(int cur, int start, int end) {
  if (start < 0 || end < 0) return false;
  if (start <= end) return cur >= start && cur < end;
  return cur >= start || cur < end;
}

/**
 * Is an ISO `until` stamp still in the future?
 *
 * Stamps come from two writers with different shapes: the enforcer writes bare
 * local wall clock ("…T23:59:59") and Python writes an offset
 * ("…T23:59:59+05:30"). Both mean the same instant, so a bare stamp is read as
 * local time and an offset (or "Z") is honoured. Reading everything as UTC —
 * as this did — made every free window and incubation outlive its own UI copy
 * by the whole UTC offset (5h30m here).
 */
bool IsoStillActive(const std::string& iso, std::time_t now) {
  if (iso.empty() || iso == "null") return false;

  int y = 0, mo = 0, d = 0, H = 0, M = 0, S = 0;
  if (std::sscanf(iso.c_str(), "%d-%d-%dT%d:%d:%d", &y, &mo, &d, &H, &M, &S) < 5) {
    return true;  // non-empty but unparseable: treat as still active (fail closed)
  }

  std::tm tm{};
  tm.tm_year = y - 1900;
  tm.tm_mon = mo - 1;
  tm.tm_mday = d;
  tm.tm_hour = H;
  tm.tm_min = M;
  tm.tm_sec = S;
  tm.tm_isdst = -1;

  // Look for a trailing zone marker after the time part only ('-' also appears in the date).
  int offsetMinutes = 0;
  bool hasZone = false;
  size_t tpos = iso.find('T');
  if (tpos != std::string::npos) {
    size_t z = iso.find_first_of("Zz+-", tpos);
    if (z != std::string::npos) {
      hasZone = true;
      if (iso[z] != 'Z' && iso[z] != 'z') {
        int oh = 0, om = 0;
        if (std::sscanf(iso.c_str() + z + 1, "%d:%d", &oh, &om) >= 1) {
          offsetMinutes = oh * 60 + om;
          if (iso[z] == '-') offsetMinutes = -offsetMinutes;
        }
      }
    }
  }

  std::time_t until;
  if (hasZone) {
    std::tm utc = tm;
    until = _mkgmtime(&utc);
    if (until != (std::time_t)-1) until -= (std::time_t)offsetMinutes * 60;
  } else {
    until = std::mktime(&tm);
  }
  if (until == (std::time_t)-1) return true;  // unrepresentable: keep the block on
  return until > now;
}

std::string ExtractObject(const std::string& body, const char* key) {
  std::string needle = std::string("\"") + key + "\"";
  size_t p = body.find(needle);
  if (p == std::string::npos) return {};
  size_t brace = body.find('{', p);
  if (brace == std::string::npos) return {};
  int depth = 0;
  for (size_t i = brace; i < body.size(); ++i) {
    if (body[i] == '{') ++depth;
    else if (body[i] == '}') {
      --depth;
      if (depth == 0) return body.substr(brace, i - brace + 1);
    }
  }
  return {};
}

/** Text of an array value, brackets included. */
std::string ExtractArray(const std::string& body, const char* key) {
  std::string needle = std::string("\"") + key + "\"";
  size_t p = body.find(needle);
  if (p == std::string::npos) return {};
  size_t lb = body.find('[', p);
  if (lb == std::string::npos) return {};
  int depth = 0;
  bool inStr = false;
  for (size_t i = lb; i < body.size(); ++i) {
    char c = body[i];
    if (inStr) {
      if (c == '\\')
        ++i;
      else if (c == '"')
        inStr = false;
      continue;
    }
    if (c == '"')
      inStr = true;
    else if (c == '[')
      ++depth;
    else if (c == ']') {
      --depth;
      if (depth == 0) return body.substr(lb, i - lb + 1);
    }
  }
  return {};
}

/** Mon=0..Sun=6 membership; a missing or empty days list means every day. */
bool DaysInclude(const std::string& winJson, int weekday) {
  size_t daysKey = winJson.find("\"days\"");
  if (daysKey == std::string::npos) return true;
  size_t lb = winJson.find('[', daysKey);
  size_t rb = winJson.find(']', lb == std::string::npos ? 0 : lb);
  if (lb == std::string::npos || rb == std::string::npos || rb <= lb) return true;
  std::string arr = winJson.substr(lb + 1, rb - lb - 1);
  bool any = false;
  for (size_t i = 0; i < arr.size();) {
    if (!isdigit((unsigned char)arr[i])) {
      ++i;
      continue;
    }
    int num = 0;
    while (i < arr.size() && isdigit((unsigned char)arr[i])) {
      num = num * 10 + (arr[i] - '0');
      ++i;
    }
    any = true;
    if (num == weekday) return true;
  }
  return !any;
}

struct ModeFlags {
  bool block_watch_sites = true;
  bool block_porn = true;
  bool block_sensitive = true;
  bool block_social = true;
  bool block_keywords = true;
  bool block_other = true;
  bool strict_allowlist = true;
};

ModeFlags FlagsForMode(const std::string& body, const std::string& mode) {
  ModeFlags f;
  if (mode == "free") {
    f.block_watch_sites = false;
    f.block_social = false;
    f.block_other = false;
    f.strict_allowlist = false;
  }
  std::string mode_flags = ExtractObject(body, "mode_flags");
  std::string section = ExtractObject(mode_flags.empty() ? body : mode_flags, mode.c_str());
  if (section.empty() && mode != "study" && mode != "free") {
    section = ExtractObject(mode_flags.empty() ? body : mode_flags, "study");
  }
  if (!section.empty()) {
    bool v = false;
    if (JsonBoolNear(section, "block_watch_sites", &v)) f.block_watch_sites = v;
    if (JsonBoolNear(section, "block_porn", &v)) f.block_porn = v;
    if (JsonBoolNear(section, "block_sensitive", &v)) f.block_sensitive = v;
    if (JsonBoolNear(section, "block_social", &v)) f.block_social = v;
    if (JsonBoolNear(section, "block_keywords", &v)) f.block_keywords = v;
    if (JsonBoolNear(section, "block_other", &v)) f.block_other = v;
    if (JsonBoolNear(section, "strict_allowlist", &v)) f.strict_allowlist = v;
  }
  return f;
}

std::string ResolveScheduleMode(const std::string& body, const LocalNow& now) {
  std::string schedules = ExtractObject(body, "schedules");
  bool enabled = false;
  if (!schedules.empty()) JsonBoolNear(schedules, "enabled", &enabled);
  if (!enabled) return "";

  // Iterate the windows array itself. Scanning `schedules` for '{' used to
  // match the schedules object first, so only window 1 was ever evaluated.
  std::string windows = ExtractArray(schedules, "windows");
  if (windows.empty()) return "";

  size_t pos = 1;  // skip the opening '['
  while (pos < windows.size()) {
    size_t win = windows.find('{', pos);
    if (win == std::string::npos) break;
    int depth = 0;
    size_t end = std::string::npos;
    bool inStr = false;
    for (size_t i = win; i < windows.size(); ++i) {
      char c = windows[i];
      if (inStr) {
        if (c == '\\')
          ++i;
        else if (c == '"')
          inStr = false;
        continue;
      }
      if (c == '"')
        inStr = true;
      else if (c == '{')
        ++depth;
      else if (c == '}') {
        --depth;
        if (depth == 0) {
          end = i;
          break;
        }
      }
    }
    if (end == std::string::npos) break;
    std::string w = windows.substr(win, end - win + 1);
    pos = end + 1;

    if (!DaysInclude(w, now.weekday)) continue;
    std::string start, endHm, mode;
    JsonStringNear(w, "start", &start);
    JsonStringNear(w, "end", &endHm);
    JsonStringNear(w, "mode", &mode);
    if (!InWindow(now.minutes, ParseHm(start), ParseHm(endHm))) continue;
    if (!mode.empty()) return ToLower(mode);  // first matching window wins
  }
  return "";
}

}  // namespace

std::wstring SoftlandPolicyPathW() {
  wchar_t env[MAX_PATH] = {};
  if (GetEnvironmentVariableW(L"CALT_DATA_DIR", env, MAX_PATH) > 0) {
    return JoinPath(env, L"behavior\\softland_policy.json");
  }
  if (GetEnvironmentVariableW(L"CALT_ROOT", env, MAX_PATH) > 0) {
    std::wstring prod = JoinPath(env, L"data\\productivity\\behavior\\softland_policy.json");
    if (FileExistsW(prod)) return prod;
    return JoinPath(env, L"data\\behavior\\softland_policy.json");
  }
  wchar_t mod[MAX_PATH] = {};
  GetModuleFileNameW(nullptr, mod, MAX_PATH);
  std::wstring dir = ParentDir(mod);
  for (int i = 0; i < 8; ++i) {
    std::wstring candidate =
        JoinPath(dir, L"data\\productivity\\behavior\\softland_policy.json");
    if (FileExistsW(candidate)) return candidate;
    candidate = JoinPath(dir, L"data\\behavior\\softland_policy.json");
    if (FileExistsW(candidate)) return candidate;
    std::wstring next = ParentDir(dir);
    if (next == dir) break;
    dir = next;
  }
  return JoinPath(ParentDir(mod),
                  L"data\\productivity\\behavior\\softland_policy.json");
}

void TouchGateHeartbeat(const char* source) {
  std::wstring policy = SoftlandPolicyPathW();
  size_t slash = policy.find_last_of(L"\\/");
  std::wstring dir = (slash == std::wstring::npos) ? L"." : policy.substr(0, slash);
  CreateDirectoryW(dir.c_str(), nullptr);

  SYSTEMTIME st;
  GetSystemTime(&st);
  char iso[40];
  snprintf(iso, sizeof(iso), "%04u-%02u-%02uT%02u:%02u:%02uZ", st.wYear, st.wMonth, st.wDay,
           st.wHour, st.wMinute, st.wSecond);

  const char* src = (source && *source) ? source : "native";
  std::string body = std::string("{\"ok\":true,\"source\":\"") + src + "\",\"at\":\"" + iso +
                     "\"}\n";

  std::wstring tmp = JoinPath(dir, L"gate_heartbeat.json.tmp");
  std::wstring path = JoinPath(dir, L"gate_heartbeat.json");
  FILE* f = nullptr;
#if defined(_MSC_VER)
  _wfopen_s(&f, tmp.c_str(), L"wb");
#else
  f = _wfopen(tmp.c_str(), L"wb");
#endif
  if (!f) return;
  fwrite(body.data(), 1, body.size(), f);
  fclose(f);
  MoveFileExW(tmp.c_str(), path.c_str(), MOVEFILE_REPLACE_EXISTING | MOVEFILE_WRITE_THROUGH);
}

// Active work session: only the chosen hosts (plus localhost). Returns true when
// the session made the decision. Inactive sessions return false.
bool WorkSessionSiteDecision(const std::wstring& policyPath, const std::string& url,
                             SoftlandModeResult* r) {
  if (!r) return false;
  size_t slash = policyPath.find_last_of(L"\\/");
  if (slash == std::wstring::npos) return false;
  std::string body = ReadFileUtf8(policyPath.substr(0, slash) + L"\\work_session.json");
  if (body.empty()) return false;
  bool active = false;
  if (!JsonBoolNear(body, "active", &active) || !active) return false;
  LocalNow now = LocalClock();
  std::string ends;
  JsonStringNear(body, "ends_at", &ends);
  if (!ends.empty() && ends != "null") {
    if (!IsoStillActive(ends, now.unix)) return false;
  } else {
    // Open-ended session from a previous calendar day must not block planning.
    std::string started;
    JsonStringNear(body, "started_at", &started);
    if (started.size() >= 10 && started.compare(0, 10, now.ymd) < 0) return false;
  }
  std::vector<std::string> sites;
  ParseStringArrayNear(body, "sites", sites);
  std::string host = HostFromUrl(url);
  r->ok = true;
  r->mode = "study";
  r->enforce = true;
  r->softland_enabled = true;
  if (host.empty()) {
    r->action = "allow";
    r->reason = "no_host";
    r->enforce = false;
    r->interstitial = false;
    return true;
  }
  if (host == "localhost" || host == "127.0.0.1" || host == "calt.app" ||
      host == "calt-learn.app" || host == "calt-data.app" || host == "calt-bible.app" ||
      ListMatch(host, sites)) {
    r->action = "allow";
    r->reason = "session_site";
    r->matched = host;
    r->interstitial = false;
    return true;
  }
  r->action = "block";
  r->reason = "session_block";
  r->matched = host;
  r->interstitial = true;
  return true;
}

struct DayRitual {
  bool bible_today = false;
  bool plan_today = false;
  bool pending = false;
  const char* reason = "";
};

/** Planning is required. Bible: morning always, afternoon from 12:00, evening from 17:00. */
DayRitual ReadDayRitual(const std::string& goals, const LocalNow& now) {
  DayRitual r;
  bool bible_done = false;
  bool plan_confirmed = false;
  std::string bible_date, plan_date, aft, eve;
  if (!goals.empty()) {
    JsonBoolNear(goals, "bible_done", &bible_done);
    JsonBoolNear(goals, "plan_confirmed", &plan_confirmed);
    JsonStringNear(goals, "bible_done_for_date", &bible_date);
    JsonStringNear(goals, "plan_confirmed_for_date", &plan_date);
    JsonStringNear(goals, "bible_afternoon_for_date", &aft);
    JsonStringNear(goals, "bible_evening_for_date", &eve);
  }
  r.bible_today = bible_done && bible_date == now.ymd;
  r.plan_today = plan_confirmed && plan_date == now.ymd;
  if (!r.bible_today) {
    r.pending = true;
    r.reason = "morning_bible";
  } else if (now.minutes >= 12 * 60 && aft != now.ymd) {
    r.pending = true;
    r.reason = "afternoon_bible";
  } else if (now.minutes >= 17 * 60 && eve != now.ymd) {
    r.pending = true;
    r.reason = "evening_bible";
  } else if (!r.plan_today) {
    r.pending = true;
    r.reason = "morning_plan";
  }
  return r;
}

SoftlandModeResult SoftlandGetMode(const std::string& url, const std::string& /*now_iso_opt*/) {
  SoftlandModeResult r;
  r.schema_version = 1;
  r.action = "allow";
  r.mode = "free";
  r.reason = "ok";

  std::wstring path = SoftlandPolicyPathW();
  std::string body = ReadFileUtf8(path);
  if (body.empty()) {
    // Fail-closed: missing policy must not open the web (solo-pack).
    r.ok = true;
    r.error = "softland_policy_missing";
    r.reason = "softland_policy_missing";
    r.mode = "study";
    r.action = "block";
    r.enforce = true;
    r.interstitial = true;
    r.softland_enabled = true;
    return r;
  }

  bool enabled = false;
  if (!JsonBoolNear(body, "softland_enabled", &enabled)) {
    // Fail-closed: corrupt / unparseable policy must not open the web.
    r.ok = true;
    r.error = "softland_policy_corrupt";
    r.reason = "softland_policy_corrupt";
    r.mode = "study";
    r.action = "block";
    r.enforce = true;
    r.interstitial = true;
    r.softland_enabled = true;
    return r;
  }
  r.softland_enabled = enabled;
  if (!enabled) {
    if (WorkSessionSiteDecision(path, url, &r)) return r;
    r.ok = true;
    r.action = "allow";
    r.enforce = false;
    r.interstitial = false;
    r.reason = "softland_off";
    return r;
  }

  LocalNow now = LocalClock();
  std::string runtime = ExtractObject(body, "runtime");
  std::string free_until, incubation_until, free_after;
  bool reward_day = false;
  bool bedtime_active = false;
  if (!runtime.empty()) {
    JsonStringNear(runtime, "free_until", &free_until);
    JsonStringNear(runtime, "incubation_until", &incubation_until);
    JsonStringNear(runtime, "free_after_hm", &free_after);
    JsonBoolNear(runtime, "reward_day_active", &reward_day);
    JsonBoolNear(runtime, "bedtime_active", &bedtime_active);
  }

  std::string goalsObj = ExtractObject(body, "goals");
  const DayRitual ritual = ReadDayRitual(goalsObj, now);
  const bool bible_today = ritual.bible_today;
  const bool plan_today = ritual.plan_today;
  const bool morning_pending = ritual.pending;
  (void)bible_today;
  (void)plan_today;
  const char* ritual_reason = ritual.reason;

  bool incubating = IsoStillActive(incubation_until, now.unix);
  bool free_win = IsoStillActive(free_until, now.unix);
  std::string goal_free_date;
  if (!runtime.empty()) JsonStringNear(runtime, "goal_free_granted_date", &goal_free_date);
  if (!free_after.empty() && free_after != "null") {
    int fa = ParseHm(free_after);
    if (fa >= 0 && now.minutes >= fa) free_win = true;
  }
  std::string emergency_until;
  if (!runtime.empty()) JsonStringNear(runtime, "emergency_until", &emergency_until);
  bool emergency = IsoStillActive(emergency_until, now.unix);
  if (emergency) free_win = true;
  std::string game_until;
  if (!runtime.empty()) JsonStringNear(runtime, "game_session_until", &game_until);
  if (IsoStillActive(game_until, now.unix)) free_win = true;
  // Study goal met: every site except porn. Emergency / incubation / bedtime keep tighter rules.
  const bool study_complete = goal_free_date == now.ymd && free_win && !emergency && !incubating &&
                              !morning_pending && !bedtime_active;

  // Morning ritual wins over leftover free/reward until Bible + Confirm today.
  if (morning_pending && !emergency) {
    free_win = false;
    reward_day = false;
  }
  // Strict sleep: leftover free/reward does not open Focus sites until wake.
  if (bedtime_active && !emergency) {
    free_win = false;
    reward_day = false;
  }

  std::string mode = ResolveScheduleMode(body, now);
  if (mode.empty()) mode = "study";
  if (reward_day || free_win) mode = "free";
  if (incubating || morning_pending || (bedtime_active && !emergency)) mode = "study";

  ModeFlags flags = FlagsForMode(body, mode);
  // Emergency: keep porn/watch blocks even in free (distraction trim).
  if (emergency) {
    ModeFlags studyFlags = FlagsForMode(body, "study");
    flags.block_porn = studyFlags.block_porn;
    flags.block_watch_sites = studyFlags.block_watch_sites;
    flags.block_social = studyFlags.block_social;
    flags.block_keywords = studyFlags.block_keywords;
  }
  if (morning_pending || (bedtime_active && !emergency)) {
    ModeFlags studyFlags = FlagsForMode(body, "study");
    flags.block_watch_sites = studyFlags.block_watch_sites;
    flags.block_social = studyFlags.block_social;
    flags.block_keywords = studyFlags.block_keywords;
  }
  r.mode = mode;
  r.enforce = true;
  if (incubating) {
    r.until = incubation_until;
    r.reason = "incubation";
  } else if (bedtime_active && !emergency) {
    r.reason = "bedtime";
  } else if (morning_pending) {
    r.reason = ritual_reason;
  } else if (emergency) {
    r.reason = "emergency_winddown";
    r.until = emergency_until;
  } else if (reward_day) {
    r.reason = "reward_day";
    r.until = free_until.empty() ? free_after : free_until;
  } else if (free_win) {
    r.reason = "free_window";
    r.until = free_until.empty() ? free_after : free_until;
  }

  std::string host = HostFromUrl(url);
  if (host.empty()) {
    r.ok = true;
    r.action = "allow";
    r.reason = "no_host";
    r.enforce = false;
    return r;
  }

  std::string site_rules = ExtractObject(body, "site_rules");
  std::vector<std::string> allow_extra, watch_extra, block_extra;
  if (!site_rules.empty()) {
    ParseStringArrayNear(site_rules, "allow_extra", allow_extra);
    ParseStringArrayNear(site_rules, "watch_extra", watch_extra);
    ParseStringArrayNear(site_rules, "block_extra", block_extra);
  }

  // Focus virtual hosts + loopback — always allow (offline Math→ML, Bible, mirrors).
  if (host == "localhost" || host == "127.0.0.1" || host == "calt.app" ||
      host == "calt-learn.app" || host == "calt-data.app" || host == "calt-bible.app") {
    r.ok = true;
    r.action = "allow";
    r.reason = "allow_list";
    r.matched = host;
    r.interstitial = false;
    return r;
  }

  // Work session: only the chosen sites. Allow-extra and free mode do not widen it.
  if (WorkSessionSiteDecision(path, url, &r)) return r;

  // Porn is absolute while SoftLand is on — before allow_extra, ignores block_porn off.
  if (LooksPorn(host)) {
    r.ok = true;
    r.action = "block";
    r.enforce = true;
    if (!incubating) r.reason = "porn";
    r.matched = host;
    r.interstitial = true;
    return r;
  }

  // Grok, Reddit, Venice: direct block in every mode, including an allow_extra entry.
  if (flags.block_sensitive && LooksSensitive(host)) {
    r.ok = true;
    r.action = "block";
    r.enforce = true;
    if (!incubating) r.reason = "sensitive";
    r.matched = host;
    r.interstitial = true;
    return r;
  }

  // allow_extra + host_seed TRUSTED/SEARCH (same spirit as Gate FALLBACK_ALLOW).
  // Study tools stay open during morning bible/plan — ritual only blocks non-allow hosts.
  if (ListMatch(host, allow_extra) || ListMatch(host, BuiltinAllow())) {
    r.ok = true;
    r.action = "allow";
    r.reason = ListMatch(host, allow_extra) ? "allow_list" : "seed_allow";
    r.matched = host;
    r.interstitial = false;
    return r;
  }

  // Morning ritual: SoftLand on + Bible/Confirm not done today → block every non-allow host.
  if (morning_pending && !emergency) {
    r.ok = true;
    r.action = "block";
    r.enforce = true;
    r.reason = ritual_reason;
    r.matched = host;
    r.interstitial = true;
    return r;
  }

  // After the study goal, only porn stays blocked. Explicit block_extra opens with everything else.
  if (!study_complete && ListMatch(host, block_extra)) {
    r.ok = true;
    r.action = "block";
    r.enforce = true;
    if (!incubating) r.reason = "block_extra";
    r.matched = host;
    r.interstitial = true;
    return r;
  }

  if (mode == "free" && !incubating && !(bedtime_active && !emergency)) {
    // Emergency wind-down: free browsing except distraction lists (watch/social/porn already handled).
    if (emergency && flags.block_watch_sites) {
      if (ListMatch(host, watch_extra) || ListMatch(host, BuiltinWatch())) {
        r.ok = true;
        r.action = "block";
        r.enforce = true;
        r.reason = "emergency_distraction";
        r.matched = host;
        r.interstitial = true;
        return r;
      }
    }
    r.ok = true;
    r.action = "allow";
    // Keep reward_day / free_window / emergency reason when already set above.
    if (r.reason.empty() || r.reason == "ok") r.reason = emergency ? "emergency_winddown" : "free_mode";
    r.enforce = true;
    r.interstitial = false;
    return r;
  }

  if (flags.block_watch_sites) {
    if (ListMatch(host, watch_extra) || ListMatch(host, BuiltinWatch())) {
      r.ok = true;
      r.action = "block";
      r.enforce = true;
      if (morning_pending) r.reason = ritual_reason;
      else if (!incubating)
        r.reason = "watch_list";
      r.matched = host;
      r.interstitial = true;
      return r;
    }
  }

  // Social subset in builtin watch already covers common social.
  if (flags.block_other && flags.strict_allowlist) {
    // Without full allowlist compiled in, only block known distractors above.
    r.ok = true;
    r.action = "allow";
    r.reason = "not_listed";
    r.interstitial = false;
    return r;
  }

  r.ok = true;
  r.action = "allow";
  r.reason = "default_allow";
  r.interstitial = false;
  return r;
}

std::string SoftlandModeResultToJson(const SoftlandModeResult& r) {
  std::ostringstream o;
  o << "{"
    << "\"schema_version\":" << r.schema_version << ","
    << "\"ok\":" << (r.ok ? "true" : "false") << ","
    << "\"action\":\"" << JsonEscape(r.action) << "\","
    << "\"mode\":\"" << JsonEscape(r.mode) << "\","
    << "\"reason\":\"" << JsonEscape(r.reason) << "\","
    << "\"softland_enabled\":" << (r.softland_enabled ? "true" : "false") << ","
    << "\"enforce\":" << (r.enforce ? "true" : "false") << ","
    << "\"interstitial\":" << (r.interstitial ? "true" : "false") << ",";
  if (r.until.empty())
    o << "\"until\":null,";
  else
    o << "\"until\":\"" << JsonEscape(r.until) << "\",";
  if (r.matched.empty())
    o << "\"matched\":null,";
  else
    o << "\"matched\":\"" << JsonEscape(r.matched) << "\",";
  if (r.redirect_url.empty())
    o << "\"redirect_url\":null";
  else
    o << "\"redirect_url\":\"" << JsonEscape(r.redirect_url) << "\"";
  if (!r.error.empty()) o << ",\"error\":\"" << JsonEscape(r.error) << "\"";
  o << "}";
  return o.str();
}

static std::string ModeLabelUpper(const std::string& mode) {
  std::string out = mode;
  for (char& c : out) {
    if (c >= 'a' && c <= 'z') c = static_cast<char>(c - 'a' + 'A');
  }
  if (out.empty()) out = "STUDY";
  return out;
}

static std::string JsonBoolLit(bool v) { return v ? "true" : "false"; }

// Calendar dates are local, planner timestamps are UTC. Count each minute once
// even if a previous Apply left duplicate study blocks in the confirmed plan.
static std::string ScheduledStudy(const std::wstring& policy, const std::string& day) {
  const auto file = Narrow(JoinPath(ParentDir(ParentDir(policy)), L"productivity.db"));
  sqlite3* db = nullptr;
  std::string result = "null";
  if (sqlite3_open_v2(file.c_str(), &db, SQLITE_OPEN_READONLY, nullptr) == SQLITE_OK) {
    sqlite3_busy_timeout(db, 80);
    ConfirmedStudyTime study;
    if (ReadStudyTime(db, day, study))
      result = "{\"minutes\":" + std::to_string(study.minutes) + ",\"blocks\":" + std::to_string(study.blocks) + "}";
  }
  sqlite3_close(db);
  return result;
}

static std::string WithUtcZ(std::string iso) {
  if (iso.empty() || iso == "null") return iso;
  if (iso.back() == 'Z' || iso.find('+') != std::string::npos) return iso;
  return iso + "Z";
}

static int MinutesLeftUntilLocal(const std::string& until, const LocalNow& now) {
  if (until.size() < 16) return -1;
  try {
    const int uh = std::stoi(until.substr(11, 2));
    const int um = std::stoi(until.substr(14, 2));
    int left = (uh * 60 + um) - now.minutes;
    if (until.compare(0, 10, now.ymd) > 0) left += 24 * 60;
    else if (until.compare(0, 10, now.ymd) < 0) return -1;
    return left < 0 ? 0 : left;
  } catch (...) {
    return -1;
  }
}

// Live plan block the enforcer already applied (sleep, meals, study, custom).
static std::string CurrentBlockJson(const std::string& runtime, const LocalNow& now) {
  if (runtime.empty()) return "null";
  const std::string block = ExtractObject(runtime, "plan_block");
  if (block.empty()) return "null";
  std::string title, category, mode, until;
  JsonStringNear(block, "title", &title);
  JsonStringNear(block, "category", &category);
  JsonStringNear(block, "mode", &mode);
  JsonStringNear(block, "until", &until);
  if (title.empty()) return "null";
  const int left = MinutesLeftUntilLocal(until, now);
  std::ostringstream o;
  o << "{\"title\":\"" << JsonEscape(title) << "\","
    << "\"category\":\"" << JsonEscape(category) << "\","
    << "\"mode\":\"" << JsonEscape(mode) << "\","
    << "\"until\":" << (until.empty() ? "null" : ("\"" + JsonEscape(until) + "\"")) << ","
    << "\"minutes_left\":" << (left < 0 ? "null" : std::to_string(left)) << "}";
  return o.str();
}

// Today's routine blocks, including overnight sleep that started yesterday.
static std::string TodayBlocksJson(const std::wstring& policy, const LocalNow& now) {
  const auto file = Narrow(JoinPath(ParentDir(ParentDir(policy)), L"productivity.db"));
  sqlite3* db = nullptr;
  if (sqlite3_open_v2(file.c_str(), &db, SQLITE_OPEN_READONLY, nullptr) != SQLITE_OK) {
    sqlite3_close(db);
    return "[]";
  }
  sqlite3_busy_timeout(db, 80);
  std::tm local{};
  localtime_s(&local, &now.unix);
  const sqlite3_int64 day_start = static_cast<sqlite3_int64>(now.unix) - now.minutes * 60 - local.tm_sec;
  const sqlite3_int64 day_end = day_start + 24 * 60 * 60;
  sqlite3_stmt* q = nullptr;
  const char* sql =
      "SELECT id, title, category, start_at, end_at FROM planner_blocks "
      "WHERE user_id=1 AND status NOT IN ('cancelled','rolled') "
      "AND unixepoch(start_at) < ?2 AND unixepoch(end_at) > ?1 "
      "ORDER BY start_at LIMIT 32";
  std::ostringstream o;
  o << "[";
  int n = 0;
  if (sqlite3_prepare_v2(db, sql, -1, &q, nullptr) == SQLITE_OK) {
    sqlite3_bind_int64(q, 1, day_start);
    sqlite3_bind_int64(q, 2, day_end);
    while (sqlite3_step(q) == SQLITE_ROW) {
      const char* title = reinterpret_cast<const char*>(sqlite3_column_text(q, 1));
      const char* category = reinterpret_cast<const char*>(sqlite3_column_text(q, 2));
      const char* start = reinterpret_cast<const char*>(sqlite3_column_text(q, 3));
      const char* end = reinterpret_cast<const char*>(sqlite3_column_text(q, 4));
      if (n) o << ",";
      o << "{\"id\":" << sqlite3_column_int(q, 0) << ","
        << "\"title\":\"" << JsonEscape(title ? title : "") << "\","
        << "\"category\":\"" << JsonEscape(category ? category : "") << "\","
        << "\"start_at\":\"" << JsonEscape(WithUtcZ(start ? start : "")) << "\","
        << "\"end_at\":\"" << JsonEscape(WithUtcZ(end ? end : "")) << "\"}";
      ++n;
    }
  }
  sqlite3_finalize(q);
  sqlite3_close(db);
  o << "]";
  return o.str();
}

static std::string LastAppKillJson(const std::wstring& policy) {
  const std::string body = ReadFileUtf8(JoinPath(ParentDir(policy), L"enforcer_status.json"));
  if (body.empty()) return "null";
  std::string exe, reason, line;
  JsonStringNear(body, "last_kill_exe", &exe);
  JsonStringNear(body, "last_kill_reason", &reason);
  JsonStringNear(body, "last_kill", &line);
  if (exe.empty() && line.empty()) return "null";
  std::string at = line.size() >= 19 ? line.substr(0, 19) : "";
  std::ostringstream o;
  o << "{\"exe\":\"" << JsonEscape(exe) << "\","
    << "\"reason\":\"" << JsonEscape(reason.empty() ? "arm" : reason) << "\","
    << "\"at\":" << (at.empty() ? "null" : ("\"" + JsonEscape(at) + "\"")) << "}";
  return o.str();
}

std::string SoftlandGateSnapshotJson() {
  std::wstring path = SoftlandPolicyPathW();
  std::string body = ReadFileUtf8(path);
  if (body.empty()) {
    return R"({"type":"get_softland_doc","ok":false,"error":"softland_policy_missing"})";
  }

  bool enabled = false;
  if (!JsonBoolNear(body, "softland_enabled", &enabled)) {
    return R"({"type":"get_softland_doc","ok":false,"error":"softland_policy_corrupt"})";
  }

  LocalNow now = LocalClock();
  std::string runtime = ExtractObject(body, "runtime");
  std::string free_until, incubation_until, free_after;
  bool reward_day = false;
  bool day_pass = false;
  bool bedtime_active = false;
  if (!runtime.empty()) {
    JsonStringNear(runtime, "free_until", &free_until);
    JsonStringNear(runtime, "incubation_until", &incubation_until);
    JsonStringNear(runtime, "free_after_hm", &free_after);
    JsonBoolNear(runtime, "reward_day_active", &reward_day);
    JsonBoolNear(runtime, "bedtime_active", &bedtime_active);
    std::string dp = ExtractObject(runtime, "day_pass");
    if (!dp.empty()) {
      bool spent = false;
      JsonBoolNear(dp, "spent", &spent);
      std::string date;
      JsonStringNear(dp, "date", &date);
      // Active day pass: dated today-ish and not spent (or remaining seconds > 0).
      int rem = 0;
      // remaining_seconds is numeric — treat spent=false + non-empty date as day_pass signal.
      if (!date.empty() && date != "null" && !spent) day_pass = true;
      (void)rem;
    }
  }

  bool incubating = IsoStillActive(incubation_until, now.unix);
  bool free_win = IsoStillActive(free_until, now.unix);
  if (!free_after.empty() && free_after != "null") {
    int fa = ParseHm(free_after);
    if (fa >= 0 && now.minutes >= fa) free_win = true;
  }

  // Day-loop emergency: temporary free for non-distraction hosts.
  std::string emergency_until;
  if (!runtime.empty()) JsonStringNear(runtime, "emergency_until", &emergency_until);
  bool emergency = IsoStillActive(emergency_until, now.unix);
  if (emergency) free_win = true;
  std::string game_until;
  if (!runtime.empty()) JsonStringNear(runtime, "game_session_until", &game_until);
  if (IsoStillActive(game_until, now.unix)) free_win = true;
  if (bedtime_active && !emergency) free_win = false;

  std::string mode = ResolveScheduleMode(body, now);
  if (mode.empty()) mode = "study";
  if (reward_day || free_win || day_pass) mode = "free";
  if (incubating || (bedtime_active && !emergency)) mode = "study";
  if (!enabled) mode = "free";

  // Emergency keeps distraction blocks (porn/watch) via flags — use study flags for block_watch/porn
  // while mode is free for allow path. SoftLandGetMode still blocks porn before free allow.

  ModeFlags flags = FlagsForMode(body, mode);
  bool free_mode =
      (mode == "free" && !incubating && !(bedtime_active && !emergency)) || !enabled;
  bool locked = enabled && !free_mode;

  std::string goals = ExtractObject(body, "goals");
  bool goal_met = false;
  int daily_focus = 0;
  if (!goals.empty()) {
    JsonBoolNear(goals, "goal_met", &goal_met);
    JsonIntNear(goals, "daily_focus_minutes", &daily_focus);
  }
  const DayRitual ritual = ReadDayRitual(goals, now);
  const bool bible_today = ritual.bible_today;
  const bool plan_today = ritual.plan_today;
  const bool planning_enabled = true;

  // Live productive minutes from enforcer day_rollup.json (same folder as policy).
  int productive_minutes = 0;
  {
    std::wstring rollupPath = JoinPath(ParentDir(path), L"day_rollup.json");
    std::string rollup = ReadFileUtf8(rollupPath);
    if (!rollup.empty()) {
      std::string rollupDate;
      JsonStringNear(rollup, "local_date", &rollupDate);
      const bool sameDay = rollupDate.empty() || rollupDate == now.ymd;
      if (sameDay) {
        int pm = 0;
        if (JsonIntNear(rollup, "productive_minutes", &pm) && pm >= 0) productive_minutes = pm;
        // A rollup can still describe the previous target after a settings change.
        if (daily_focus > 0 && productive_minutes >= daily_focus) goal_met = true;
      }
    }
  }
  // The policy owns the target, including an explicit zero.
  const bool has_daily_goal = daily_focus > 0;
  int remaining_minutes = daily_focus - productive_minutes;
  if (remaining_minutes < 0) remaining_minutes = 0;
  // Access during a planned break or pass doesn't complete the daily target.
  if (goal_met) remaining_minutes = 0;
  // Locked page / Gate: hide goal UI when planning is off or no target was configured.
  const bool show_daily_goal = has_daily_goal && planning_enabled;

  // Gate unions these with its offline FALLBACK_* lists. Publish only site_rules
  // extras here — never a full replacement list (that used to wipe google.com).
  std::string site_rules = ExtractObject(body, "site_rules");
  std::string watch_domains = "[]";
  std::string allow_domains = "[]";
  std::string block_domains = "[]";
  if (!site_rules.empty()) {
    std::string w = ExtractArray(site_rules, "watch_extra");
    std::string a = ExtractArray(site_rules, "allow_extra");
    std::string b = ExtractArray(site_rules, "block_extra");
    if (!w.empty()) watch_domains = w;
    if (!a.empty()) allow_domains = a;
    if (!b.empty()) block_domains = b;
  }

  std::string morning_next = "open";
  if (ritual.pending && std::string(ritual.reason).find("bible") != std::string::npos)
    morning_next = "bible";
  else if (!plan_today)
    morning_next = "plan";

  std::string label = ModeLabelUpper(mode);
  bool block_watch = enabled && !free_mode && flags.block_watch_sites;
  bool block_social = enabled && !free_mode && flags.block_social;
  bool block_other = enabled && !free_mode && flags.block_other;
  bool block_porn = flags.block_porn;  // often stays on in free
  bool block_keywords = flags.block_keywords;

  std::ostringstream o;
  o << "{"
    << "\"type\":\"get_softland_doc\","
    << "\"ok\":true,"
    << "\"source\":\"native\","
    << "\"enabled\":" << JsonBoolLit(enabled) << ","
    << "\"locked\":" << JsonBoolLit(locked) << ","
    << "\"unlocked\":" << JsonBoolLit(!locked) << ","
    << "\"reward_day\":" << JsonBoolLit(reward_day) << ","
    << "\"day_unlimited\":" << JsonBoolLit(reward_day || day_pass || goal_met) << ","
    << "\"day_pass\":" << JsonBoolLit(day_pass) << ","
    << "\"goal_met\":" << JsonBoolLit(goal_met) << ","
    << "\"free_window\":" << JsonBoolLit(free_win) << ","
    << "\"free_until\":" << (free_until.empty() ? "null" : ("\"" + JsonEscape(free_until) + "\"")) << ","
    << "\"chapter_goal_met\":" << JsonBoolLit(bible_today) << ","
    << "\"productive_minutes\":" << productive_minutes << ","
    << "\"daily_goal_minutes\":" << (show_daily_goal ? daily_focus : 0) << ","
    << "\"remaining_minutes\":" << (show_daily_goal ? remaining_minutes : 0) << ","
    << "\"has_daily_goal\":" << JsonBoolLit(show_daily_goal) << ","
    << "\"planning_enabled\":" << JsonBoolLit(planning_enabled) << ","
    << "\"suggested_links\":[],"
    << "\"scheduled_study\":" << ScheduledStudy(path, now.ymd) << ","
    << "\"current_block\":" << CurrentBlockJson(runtime, now) << ","
    << "\"today_blocks\":" << TodayBlocksJson(path, now) << ","
    << "\"last_app_kill\":" << LastAppKillJson(path) << ","
    << "\"bedtime_active\":" << JsonBoolLit(bedtime_active) << ","
    << "\"incubation_active\":" << JsonBoolLit(incubating) << ","
    << "\"morning\":{"
    << "\"next\":\"" << JsonEscape(morning_next) << "\","
    << "\"bible_done\":" << JsonBoolLit(bible_today) << ","
    << "\"plan_done\":" << JsonBoolLit(plan_today) << ","
    << "\"bible_url\":null,"
    << "\"plan_url\":null,"
    << "\"redirect_url\":null,"
    << "\"hint\":\"\""
    << "},"
    << "\"browser\":{"
    << "\"mode\":\"" << JsonEscape(mode) << "\","
    << "\"mode_label\":\"" << JsonEscape(label) << "\","
    << "\"enforce\":" << JsonBoolLit(enabled) << ","
    << "\"planning_enabled\":" << JsonBoolLit(planning_enabled) << ","
    << "\"block_watch_sites\":" << JsonBoolLit(block_watch) << ","
    << "\"block_porn\":" << JsonBoolLit(block_porn) << ","
    << "\"block_sensitive\":" << JsonBoolLit(flags.block_sensitive) << ","
    << "\"block_social\":" << JsonBoolLit(block_social) << ","
    << "\"block_other\":" << JsonBoolLit(block_other) << ","
    << "\"block_keywords\":" << JsonBoolLit(block_keywords) << ","
    << "\"strict_allowlist\":" << JsonBoolLit(flags.strict_allowlist && enabled && !free_mode) << ","
    << "\"watch_domains\":" << watch_domains << ","
    << "\"allow_domains\":" << allow_domains << ","
    << "\"block_domains\":" << block_domains << ","
    << "\"porn_domains\":[";
  {
    const auto& porn = BuiltinPornHosts();
    for (size_t i = 0; i < porn.size(); ++i) {
      if (i) o << ",";
      o << "\"" << JsonEscape(porn[i]) << "\"";
    }
  }
  o << "],"
    << "\"force_porn_hosts\":[";
  {
    const auto& porn = BuiltinPornHosts();
    for (size_t i = 0; i < porn.size(); ++i) {
      if (i) o << ",";
      o << "\"" << JsonEscape(porn[i]) << "\"";
    }
  }
  o << "],"
    << "\"porn_suffixes\":[\".xxx\",\".porn\",\".sex\",\".adult\"],"
    << "\"sensitive_domains\":[";
  {
    const auto& sens = BuiltinSensitiveHosts();
    for (size_t i = 0; i < sens.size(); ++i) {
      if (i) o << ",";
      o << "\"" << JsonEscape(sens[i]) << "\"";
    }
  }
  o << "]"
    << "}"
    << "}";
  return o.str();
}
