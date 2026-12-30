#include "day_loop.h"
#include "confirmed_study.h"
#include "life_content.h"

#include "plan_gate.h"
#include "policy_db.h"
#include "productivity_store.h"
#include "softland_publish.h"

#include <windows.h>

#include <cctype>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

#include "sqlite3.h"

namespace {

std::string IsoLocalNow() {
  SYSTEMTIME st;
  GetLocalTime(&st);
  char buf[40];
  snprintf(buf, sizeof(buf), "%04u-%02u-%02uT%02u:%02u:%02u", st.wYear, st.wMonth, st.wDay, st.wHour,
           st.wMinute, st.wSecond);
  return buf;
}

std::string LocalDate() { return ProductivityLocalDate(); }

std::string AddMinutesLocalIso(int minutes) {
  SYSTEMTIME st;
  GetLocalTime(&st);
  FILETIME ft;
  SystemTimeToFileTime(&st, &ft);
  ULARGE_INTEGER uli;
  uli.LowPart = ft.dwLowDateTime;
  uli.HighPart = ft.dwHighDateTime;
  uli.QuadPart += (ULONGLONG)minutes * 60ULL * 10000000ULL;
  ft.dwLowDateTime = uli.LowPart;
  ft.dwHighDateTime = uli.HighPart;
  SYSTEMTIME outSt;
  FileTimeToSystemTime(&ft, &outSt);
  char buf[40];
  snprintf(buf, sizeof(buf), "%04u-%02u-%02uT%02u:%02u:%02u", outSt.wYear, outSt.wMonth, outSt.wDay,
           outSt.wHour, outSt.wMinute, outSt.wSecond);
  return buf;
}

std::string EndOfLocalDayIso() {
  SYSTEMTIME st;
  GetLocalTime(&st);
  char buf[40];
  snprintf(buf, sizeof(buf), "%04u-%02u-%02uT23:59:59", st.wYear, st.wMonth, st.wDay);
  return buf;
}

std::wstring BehaviorToDbPath(const std::wstring& behaviorDir) {
  std::wstring dataDir = behaviorDir;
  size_t slash = dataDir.find_last_of(L"\\/");
  if (slash != std::wstring::npos) dataDir = dataDir.substr(0, slash);
  std::wstring dbPath = dataDir + L"\\productivity.db";
  if (GetFileAttributesW(dbPath.c_str()) == INVALID_FILE_ATTRIBUTES)
    dbPath = dataDir + L"\\vocab_app.db";
  return dbPath;
}

bool ArmHardBlock(const std::wstring& behaviorDir, bool* armedOut) {
  std::wstring dbPath = BehaviorToDbPath(behaviorDir);
  std::wstring polPath = behaviorDir + L"\\enforcer_policy.json";
  EnforcerSnapshot cur;
  std::string loadErr;
  LoadEnforcerSnapshot(dbPath, cur, loadErr);
  cur.armed = true;
  cur.locked = true;
  if (cur.lock_mode.empty()) cur.lock_mode = "none";

  // Seed kill list once (Arm ON with empty exes kills nothing).
  static const wchar_t* kSeed[] = {
      L"cursor.exe",
      L"steam.exe",
      L"steamwebhelper.exe",
      L"discord.exe",
      L"discordptb.exe",
      L"discordcanary.exe",
      L"spotify.exe",
      L"epicgameslauncher.exe",
      L"riotclientservices.exe",
      L"leagueclient.exe",
      L"valorant.exe",
      L"robloxplayerbeta.exe",
      L"battle.net.exe",
      L"netflix.exe",
      L"mhur.exe",  // My Hero Ultra Rumble
      nullptr,
  };
  if (cur.exes.empty()) {
    for (int i = 0; kSeed[i]; ++i) cur.exes.push_back(kSeed[i]);
  }
  // Never auto-add cursor.exe — that kills the editor while developing Focus.
  // Study-temp kills (if any) stay explicit via Settings / arm.set only.

  if (!WriteEnforcerPolicyJson(polPath, cur, cur.anti_tamper, false)) return false;
  SyncEnforcerRuntimeSqlite(dbPath, cur);
  if (armedOut) *armedOut = true;
  return true;
}

/** Arm stays off until Confirm couples SoftLand + Arm for today. */
bool DisarmHardBlock(const std::wstring& behaviorDir) {
  std::wstring dbPath = BehaviorToDbPath(behaviorDir);
  std::wstring polPath = behaviorDir + L"\\enforcer_policy.json";
  EnforcerSnapshot cur;
  std::string loadErr;
  LoadEnforcerSnapshot(dbPath, cur, loadErr);
  if (!cur.armed && !cur.locked) return true;
  cur.armed = false;
  cur.locked = false;
  if (!WriteEnforcerPolicyJson(polPath, cur, cur.anti_tamper, false)) return false;
  SyncEnforcerRuntimeSqlite(dbPath, cur);
  return true;
}

/** Drop cursor.exe from the kill list after goal free. The list stays armed until study free pauses kills. */
bool ClearStudyTempKills(const std::wstring& behaviorDir) {
  std::wstring dbPath = BehaviorToDbPath(behaviorDir);
  std::wstring polPath = behaviorDir + L"\\enforcer_policy.json";
  EnforcerSnapshot cur;
  std::string loadErr;
  LoadEnforcerSnapshot(dbPath, cur, loadErr);
  std::vector<std::wstring> next;
  for (const auto& e : cur.exes) {
    if (_wcsicmp(e.c_str(), L"cursor.exe") == 0) continue;
    next.push_back(e);
  }
  if (next.size() == cur.exes.size()) return true;
  cur.exes = std::move(next);
  if (!WriteEnforcerPolicyJson(polPath, cur, cur.anti_tamper, false)) return false;
  SyncEnforcerRuntimeSqlite(dbPath, cur);
  return true;
}

std::string JsonEscape(const std::string& in) {
  std::string out;
  out.reserve(in.size() + 8);
  for (unsigned char c : in) {
    switch (c) {
      case '"':
        out += "\\\"";
        break;
      case '\\':
        out += "\\\\";
        break;
      case '\n':
        out += "\\n";
        break;
      case '\r':
        out += "\\r";
        break;
      case '\t':
        out += "\\t";
        break;
      default:
        if (c < 0x20) {
          char b[8];
          snprintf(b, sizeof(b), "\\u%04x", c);
          out += b;
        } else
          out.push_back((char)c);
    }
  }
  return out;
}

bool JsonGetString(const std::string& body, const char* key, std::string* out) {
  std::string needle = std::string("\"") + key + "\"";
  size_t p = body.find(needle);
  if (p == std::string::npos) return false;
  size_t colon = body.find(':', p + needle.size());
  if (colon == std::string::npos) return false;
  size_t i = colon + 1;
  while (i < body.size() && (body[i] == ' ' || body[i] == '\t')) ++i;
  if (i >= body.size() || body[i] != '"') return false;
  ++i;
  std::string val;
  while (i < body.size() && body[i] != '"') {
    if (body[i] == '\\' && i + 1 < body.size()) {
      val.push_back(body[i + 1]);
      i += 2;
      continue;
    }
    val.push_back(body[i++]);
  }
  *out = val;
  return true;
}

bool JsonGetBool(const std::string& body, const char* key, bool* out) {
  std::string needle = std::string("\"") + key + "\"";
  size_t p = body.find(needle);
  if (p == std::string::npos) return false;
  size_t colon = body.find(':', p + needle.size());
  if (colon == std::string::npos) return false;
  size_t i = colon + 1;
  while (i < body.size() && (body[i] == ' ' || body[i] == '\t')) ++i;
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

bool JsonGetInt(const std::string& body, const char* key, int* out) {
  std::string needle = std::string("\"") + key + "\"";
  size_t p = body.find(needle);
  if (p == std::string::npos) return false;
  size_t colon = body.find(':', p + needle.size());
  if (colon == std::string::npos) return false;
  size_t i = colon + 1;
  while (i < body.size() && (body[i] == ' ' || body[i] == '\t')) ++i;
  if (i >= body.size()) return false;
  *out = atoi(body.c_str() + i);
  return true;
}

bool ConfirmMatches(const std::string& payload, const char* expected) {
  std::string got;
  if (!JsonGetString(payload, "confirm", &got)) return false;
  size_t a = got.find_first_not_of(" \t\r\n");
  size_t b = got.find_last_not_of(" \t\r\n");
  if (a == std::string::npos) return false;
  std::string trimmed = got.substr(a, b - a + 1);
  for (auto& c : trimmed) c = (char)toupper((unsigned char)c);
  return trimmed == expected;
}

std::string ReadFileUtf8(const std::wstring& path) {
  HANDLE h = CreateFileW(path.c_str(), GENERIC_READ, FILE_SHARE_READ, nullptr, OPEN_EXISTING,
                         FILE_ATTRIBUTE_NORMAL, nullptr);
  if (h == INVALID_HANDLE_VALUE) return {};
  LARGE_INTEGER sz{};
  if (!GetFileSizeEx(h, &sz) || sz.QuadPart <= 0 || sz.QuadPart > 4 * 1024 * 1024) {
    CloseHandle(h);
    return {};
  }
  std::string out(static_cast<size_t>(sz.QuadPart), '\0');
  DWORD n = 0;
  BOOL ok = ReadFile(h, out.data(), static_cast<DWORD>(out.size()), &n, nullptr);
  CloseHandle(h);
  if (!ok) return {};
  out.resize(n);
  return out;
}

int PlannedMinutesToday(int userId) {
  // UTC-store bounds via productivity_store — naive local T00:00 strings miss
  // plan.upsert rows and leave Confirm stuck on "needs a plan block".
  return ProductivityPlannedNonFreeMinutesForDay("", userId);
}

int TrackedProductiveMinutes(const std::wstring& behaviorDir) {
  std::string body = ReadFileUtf8(behaviorDir + L"\\day_rollup.json");
  if (body.empty()) return 0;
  std::string day;
  if (!JsonGetString(body, "local_date", &day) || day != LocalDate()) return 0;
  int mins = 0;
  if (JsonGetInt(body, "productive_minutes", &mins)) return mins < 0 ? 0 : mins;
  return 0;
}

void TaskCounts(const std::string& date, int userId, int* total, int* done) {
  *total = 0;
  *done = 0;
  if (!gDb) return;
  sqlite3_stmt* st = nullptr;
  if (sqlite3_prepare_v2(gDb,
                         "SELECT COUNT(*), COALESCE(SUM(CASE WHEN done=1 THEN 1 ELSE 0 END),0) "
                         "FROM productivity_day_tasks WHERE user_id=? AND task_date=?;",
                         -1, &st, nullptr) != SQLITE_OK)
    return;
  sqlite3_bind_int(st, 1, userId);
  sqlite3_bind_text(st, 2, date.c_str(), -1, SQLITE_TRANSIENT);
  if (sqlite3_step(st) == SQLITE_ROW) {
    *total = sqlite3_column_int(st, 0);
    *done = sqlite3_column_int(st, 1);
  }
  sqlite3_finalize(st);
}

std::string SaveSoftland(ProductivitySoftland& s, const std::wstring& behaviorDir) {
  s.updated_at = IsoLocalNow();
  ProductivityApplyCacheToDocument(s);
  if (!ProductivitySaveSoftland(s)) return "store_save_failed";
  ProductivityBumpSeq();
  PublishSoftlandMirror(behaviorDir, s);
  return "";
}

bool SetRuntimeString(ProductivitySoftland& s, const char* key, const std::string& valOrEmpty,
                      bool asNullIfEmpty) {
  std::string raw;
  if (asNullIfEmpty && valOrEmpty.empty())
    raw = "null";
  else
    raw = std::string("\"") + JsonEscape(valOrEmpty) + "\"";
  // Prefer nested under runtime object via Replace on document — key may live in runtime.
  if (ProductivityReplaceJsonValue(s.document_json, key, raw)) return true;
  // Insert into runtime object if missing
  size_t rt = s.document_json.find("\"runtime\"");
  if (rt == std::string::npos) return false;
  size_t brace = s.document_json.find('{', rt);
  if (brace == std::string::npos) return false;
  std::string insert = std::string("\"") + key + "\": " + raw + ", ";
  s.document_json.insert(brace + 1, insert);
  return true;
}

bool SetRuntimeBool(ProductivitySoftland& s, const char* key, bool v) {
  if (ProductivityReplaceJsonValue(s.document_json, key, v ? "true" : "false")) return true;
  size_t rt = s.document_json.find("\"runtime\"");
  if (rt == std::string::npos) return false;
  size_t brace = s.document_json.find('{', rt);
  if (brace == std::string::npos) return false;
  s.document_json.insert(brace + 1, std::string("\"") + key + "\": " + (v ? "true" : "false") + ", ");
  return true;
}

int ParseHm(const std::string& hm) {
  if (hm.size() < 4) return -1;
  int h = atoi(hm.c_str());
  size_t colon = hm.find(':');
  if (colon == std::string::npos) return -1;
  int m = atoi(hm.c_str() + colon + 1);
  if (h < 0 || h > 23 || m < 0 || m > 59) return -1;
  return h * 60 + m;
}

bool IsoStillActive(const std::string& until, const std::string& now) {
  if (until.empty() || until == "null") return false;
  std::string u = until.size() > 19 ? until.substr(0, 19) : until;
  std::string n = now.size() > 19 ? now.substr(0, 19) : now;
  return u > n;
}

int DailyFocusMinutesFromDoc(const std::string& doc) {
  int focus = 0;
  if (!JsonGetInt(doc, "daily_focus_minutes", &focus)) return 0;
  return focus < 0 ? 180 : focus;
}

int LocalMinutesNow() {
  SYSTEMTIME st;
  GetLocalTime(&st);
  return st.wHour * 60 + st.wMinute;
}

bool GoalsDoneToday(const std::string& doc, const char* doneKey, const char* dateKey,
                    const std::string& today);

bool DateFieldToday(const std::string& doc, const char* key, const std::string& today) {
  std::string d;
  JsonGetString(doc, key, &d);
  return d == today;
}

/** Morning is always due. Afternoon opens at 12:00. Evening opens at 17:00. */
bool BibleRitualPending(const std::string& doc, const std::string& today) {
  if (!GoalsDoneToday(doc, "bible_done", "bible_done_for_date", today)) return true;
  const int m = LocalMinutesNow();
  if (m >= 12 * 60 && !DateFieldToday(doc, "bible_afternoon_for_date", today)) return true;
  if (m >= 17 * 60 && !DateFieldToday(doc, "bible_evening_for_date", today)) return true;
  return false;
}

std::string JsonDateLit(const std::string& d) {
  return d.empty() ? "null" : ("\"" + d + "\"");
}

bool RewriteGoalsObject(ProductivitySoftland& s, bool bible, bool planConfirmed, bool goalMet,
                        int focusMin, const std::string& planDate, const std::string& bibleDate) {
  const std::string today = LocalDate();
  std::string aft, eve;
  JsonGetString(s.document_json, "bible_afternoon_for_date", &aft);
  JsonGetString(s.document_json, "bible_evening_for_date", &eve);
  if (aft != today) aft.clear();
  if (eve != today) eve.clear();
  if (!bible && bibleDate.empty()) {
    aft.clear();
    eve.clear();
  }
  std::string manualDate;
  JsonGetString(s.document_json, "focus_override_for_date", &manualDate);
  if (manualDate != today) manualDate.clear();
  std::string goalsRaw = std::string("{\"daily_focus_minutes\":") + std::to_string(focusMin) +
                         ",\"focus_override_for_date\":" + JsonDateLit(manualDate) +
                         ",\"focus_plan_for_date\":" + JsonDateLit(planConfirmed ? planDate : "") +
                         ",\"goal_met\":" + (goalMet ? "true" : "false") +
                         ",\"bible_done\":" + (bible ? "true" : "false") +
                         ",\"bible_done_for_date\":" + JsonDateLit(bibleDate) +
                         ",\"plan_confirmed_for_date\":" + JsonDateLit(planDate) +
                         ",\"plan_confirmed\":" + (planConfirmed ? "true" : "false") +
                         ",\"planning_enabled\":true" +
                         ",\"bible_afternoon_for_date\":" + JsonDateLit(aft) +
                         ",\"bible_evening_for_date\":" + JsonDateLit(eve) + "}";
  return ProductivityReplaceJsonValue(s.document_json, "goals", goalsRaw);
}

bool GoalsDoneToday(const std::string& doc, const char* doneKey, const char* dateKey,
                    const std::string& today) {
  bool done = false;
  JsonGetBool(doc, doneKey, &done);
  if (!done) return false;
  std::string d;
  JsonGetString(doc, dateKey, &d);
  return d == today;
}

}  // namespace

void DayLoopEnsureSchema() {
  if (!gDb) return;
  sqlite3_exec(gDb,
               "CREATE TABLE IF NOT EXISTS productivity_day_tasks ("
               "  id INTEGER PRIMARY KEY AUTOINCREMENT,"
               "  user_id INTEGER NOT NULL DEFAULT 1,"
               "  task_date TEXT NOT NULL,"
               "  title TEXT NOT NULL,"
               "  done INTEGER NOT NULL DEFAULT 0,"
               "  sort_order INTEGER NOT NULL DEFAULT 0,"
               "  created_at TEXT NOT NULL"
               ");"
               "CREATE INDEX IF NOT EXISTS idx_day_tasks_date "
               "ON productivity_day_tasks(user_id, task_date);",
               nullptr, nullptr, nullptr);
}

std::string DayLoopTaskListJson(const std::string& dateYmdOrEmpty, int userId) {
  DayLoopEnsureSchema();
  const std::string date = dateYmdOrEmpty.empty() ? LocalDate() : dateYmdOrEmpty;
  if (!gDb) return "[]";
  sqlite3_stmt* st = nullptr;
  if (sqlite3_prepare_v2(gDb,
                         "SELECT id, title, done, sort_order FROM productivity_day_tasks "
                         "WHERE user_id=? AND task_date=? ORDER BY sort_order, id;",
                         -1, &st, nullptr) != SQLITE_OK)
    return "[]";
  sqlite3_bind_int(st, 1, userId);
  sqlite3_bind_text(st, 2, date.c_str(), -1, SQLITE_TRANSIENT);
  std::string out = "[";
  bool first = true;
  while (sqlite3_step(st) == SQLITE_ROW) {
    if (!first) out += ",";
    first = false;
    long long id = sqlite3_column_int64(st, 0);
    const char* title = reinterpret_cast<const char*>(sqlite3_column_text(st, 1));
    int done = sqlite3_column_int(st, 2);
    int sort = sqlite3_column_int(st, 3);
    out += "{\"id\":" + std::to_string(id) + ",\"title\":\"" + JsonEscape(title ? title : "") +
           "\",\"done\":" + (done ? "true" : "false") + ",\"sort_order\":" + std::to_string(sort) +
           ",\"task_date\":\"" + date + "\"}";
  }
  sqlite3_finalize(st);
  out += "]";
  return out;
}

bool DayLoopTaskUpsert(const std::string& payloadJson, int userId, std::string* outTaskJson) {
  DayLoopEnsureSchema();
  if (!gDb) return false;
  long long id = 0;
  {
    std::string idStr;
    if (JsonGetString(payloadJson, "id", &idStr) && !idStr.empty()) id = atoll(idStr.c_str());
    int idInt = 0;
    if (JsonGetInt(payloadJson, "id", &idInt) && idInt > 0) id = idInt;
  }
  std::string title, date;
  JsonGetString(payloadJson, "title", &title);
  JsonGetString(payloadJson, "task_date", &date);
  if (date.empty()) date = LocalDate();
  if (title.empty()) return false;
  bool done = false;
  JsonGetBool(payloadJson, "done", &done);
  int sort = 0;
  JsonGetInt(payloadJson, "sort_order", &sort);
  const std::string now = IsoLocalNow();

  if (id > 0) {
    sqlite3_stmt* st = nullptr;
    if (sqlite3_prepare_v2(gDb,
                           "UPDATE productivity_day_tasks SET title=?, done=?, sort_order=?, task_date=? "
                           "WHERE id=? AND user_id=?;",
                           -1, &st, nullptr) != SQLITE_OK)
      return false;
    sqlite3_bind_text(st, 1, title.c_str(), -1, SQLITE_TRANSIENT);
    sqlite3_bind_int(st, 2, done ? 1 : 0);
    sqlite3_bind_int(st, 3, sort);
    sqlite3_bind_text(st, 4, date.c_str(), -1, SQLITE_TRANSIENT);
    sqlite3_bind_int64(st, 5, id);
    sqlite3_bind_int(st, 6, userId);
    bool ok = sqlite3_step(st) == SQLITE_DONE;
    sqlite3_finalize(st);
    if (!ok) return false;
  } else {
    sqlite3_stmt* st = nullptr;
    if (sqlite3_prepare_v2(gDb,
                           "INSERT INTO productivity_day_tasks "
                           "(user_id, task_date, title, done, sort_order, created_at) "
                           "VALUES (?,?,?,?,?,?);",
                           -1, &st, nullptr) != SQLITE_OK)
      return false;
    sqlite3_bind_int(st, 1, userId);
    sqlite3_bind_text(st, 2, date.c_str(), -1, SQLITE_TRANSIENT);
    sqlite3_bind_text(st, 3, title.c_str(), -1, SQLITE_TRANSIENT);
    sqlite3_bind_int(st, 4, done ? 1 : 0);
    sqlite3_bind_int(st, 5, sort);
    sqlite3_bind_text(st, 6, now.c_str(), -1, SQLITE_TRANSIENT);
    bool ok = sqlite3_step(st) == SQLITE_DONE;
    sqlite3_finalize(st);
    if (!ok) return false;
    id = sqlite3_last_insert_rowid(gDb);
  }
  if (outTaskJson) {
    *outTaskJson = "{\"id\":" + std::to_string(id) + ",\"title\":\"" + JsonEscape(title) +
                   "\",\"done\":" + (done ? "true" : "false") + ",\"sort_order\":" +
                   std::to_string(sort) + ",\"task_date\":\"" + date + "\"}";
  }
  ProductivityBumpSeq();
  return true;
}

bool DayLoopTaskSetDone(long long id, bool done, int userId) {
  DayLoopEnsureSchema();
  if (!gDb || id <= 0) return false;
  sqlite3_stmt* st = nullptr;
  if (sqlite3_prepare_v2(gDb, "UPDATE productivity_day_tasks SET done=? WHERE id=? AND user_id=?;", -1,
                         &st, nullptr) != SQLITE_OK)
    return false;
  sqlite3_bind_int(st, 1, done ? 1 : 0);
  sqlite3_bind_int64(st, 2, id);
  sqlite3_bind_int(st, 3, userId);
  bool ok = sqlite3_step(st) == SQLITE_DONE && sqlite3_changes(gDb) > 0;
  sqlite3_finalize(st);
  if (ok) ProductivityBumpSeq();
  return ok;
}

bool DayLoopTaskDelete(long long id, int userId) {
  DayLoopEnsureSchema();
  if (!gDb || id <= 0) return false;
  sqlite3_stmt* st = nullptr;
  if (sqlite3_prepare_v2(gDb, "DELETE FROM productivity_day_tasks WHERE id=? AND user_id=?;", -1, &st,
                         nullptr) != SQLITE_OK)
    return false;
  sqlite3_bind_int64(st, 1, id);
  sqlite3_bind_int(st, 2, userId);
  bool ok = sqlite3_step(st) == SQLITE_DONE && sqlite3_changes(gDb) > 0;
  sqlite3_finalize(st);
  if (ok) ProductivityBumpSeq();
  return ok;
}

// Snapshot the actual saved calendar, not the proposed pacing budget.
static bool SetConfirmedFocus(ProductivitySoftland& s, const std::wstring& behaviorDir,
                              const std::string& today) {
  ConfirmedStudyTime study;
  if (!ReadStudyTime(gDb, today, study)) return false;
  const int old = DailyFocusMinutesFromDoc(s.document_json);
  // A positive override is a real choice. Zero is not a target while the plan
  // still has study time — confirm used to keep that zero and unlock the day.
  const bool manual = DateFieldToday(s.document_json, "focus_override_for_date", today) && old > 0;
  const int minutes = manual ? old : study.minutes;
  if (!RewriteGoalsObject(s, true, true, false, minutes, today, today)) return false;
  DayLoopReconcileFocusTarget(s, behaviorDir, old);
  return true;
}

bool DayLoopMaybeGrantGoalFree(const std::wstring& behaviorDir);

std::string DayLoopConfirmPlan(const std::wstring& behaviorDir, std::string* extraOut) {
  ProductivitySoftland s;
  if (!ProductivityLoadSoftland(s)) return "store_load_failed";
  const std::string today = LocalDate();

  if (BibleRitualPending(s.document_json, today)) return "bible_required";

  // Planning is required. Confirm needs a real today plan — no empty confirm.
  if (PlannedMinutesToday(1) <= 0) return "plan_required";

  if (!SetConfirmedFocus(s, behaviorDir, today)) return "study_target_unavailable";

  // Study day: SoftLand + Arm both on (engines stay separate; Confirm couples activation).
  s.softland_enabled = true;
  std::string err = SaveSoftland(s, behaviorDir);
  if (!err.empty()) return err;

  bool armed = false;
  if (!ArmHardBlock(behaviorDir, &armed)) return "arm_write_failed";
  DayLoopMaybeGrantGoalFree(behaviorDir);
  ProductivityBumpSeq();

  if (extraOut)
    *extraOut = ",\"plan_confirmed\":true,\"plan_confirmed_for_date\":\"" + today +
                "\",\"softland_enabled\":true,\"armed\":" + (armed ? "true" : "false");
  return "";
}

namespace {
int PreStudyGameCapMinutes(const std::string& docJson);
int PreStudyGameUsedToday(const std::string& docJson, const std::string& today);
}  // namespace

std::string DayLoopSnapshotObjectJson(const std::wstring& behaviorDir) {
  DayLoopEnsureSchema();
  ProductivitySoftland s;
  if (!ProductivityLoadSoftland(s)) return {};
  const std::string today = LocalDate();
  int planned = ProductivityPlannedNonFreeMinutesForDay(today, 1);
  int tracked = TrackedProductiveMinutes(behaviorDir);
  int total = 0, done = 0;
  TaskCounts(today, 1, &total, &done);
  bool checkboxesOk = (total == 0) || (done >= total && total > 0);
  int need = planned > 0 ? (planned + 1) / 2 : 0;
  bool timeOk = planned > 0 && tracked >= need;
  bool freeGranted = false;
  std::string grantedDate;
  JsonGetString(s.document_json, "closeout_free_granted_date", &grantedDate);
  if (grantedDate == today) freeGranted = true;
  std::string bedtime, wake, emergency;
  JsonGetString(s.document_json, "bedtime_hm", &bedtime);
  JsonGetString(s.document_json, "wake_hm", &wake);
  JsonGetString(s.document_json, "emergency_until", &emergency);
  bool bedtimeActive = false;
  JsonGetBool(s.document_json, "bedtime_active", &bedtimeActive);
  bool planConfirmed =
      GoalsDoneToday(s.document_json, "plan_confirmed", "plan_confirmed_for_date", today);
  bool bibleDone = GoalsDoneToday(s.document_json, "bible_done", "bible_done_for_date", today);
  const bool aftDone = DateFieldToday(s.document_json, "bible_afternoon_for_date", today);
  const bool eveDone = DateFieldToday(s.document_json, "bible_evening_for_date", today);
  const int nowMin = LocalMinutesNow();
  const char* bibleDue = "";
  if (!bibleDone)
    bibleDue = "morning";
  else if (nowMin >= 12 * 60 && !aftDone)
    bibleDue = "afternoon";
  else if (nowMin >= 17 * 60 && !eveDone)
    bibleDue = "evening";
  const bool planningOn = true;

  std::string tasks = DayLoopTaskListJson(today, 1);
  std::string freeJs = s.free_until.empty() ? "null" : ("\"" + JsonEscape(s.free_until) + "\"");
  std::string bedJs = bedtime.empty() ? "null" : ("\"" + JsonEscape(bedtime) + "\"");
  std::string wakeJs = wake.empty() ? "null" : ("\"" + JsonEscape(wake) + "\"");
  std::string emJs = emergency.empty() ? "null" : ("\"" + JsonEscape(emergency) + "\"");
  std::string gameUntil;
  JsonGetString(s.document_json, "game_session_until", &gameUntil);
  const bool gameActive = IsoStillActive(gameUntil, IsoLocalNow());
  std::string gameJs =
      gameActive && !gameUntil.empty() ? ("\"" + JsonEscape(gameUntil) + "\"") : "null";

  const int preCap = PreStudyGameCapMinutes(s.document_json);
  const int preUsed = PreStudyGameUsedToday(s.document_json, today);
  const int preRem = preCap > preUsed ? (preCap - preUsed) : 0;

  return std::string("{") + "\"date\":\"" + today + "\",\"planned_minutes\":" +
         std::to_string(planned) + ",\"tracked_productive_minutes\":" + std::to_string(tracked) +
         ",\"threshold_minutes\":" + std::to_string(need) + ",\"tasks_total\":" +
         std::to_string(total) + ",\"tasks_done\":" + std::to_string(done) +
         ",\"checkboxes_ok\":" + (checkboxesOk ? "true" : "false") +
         ",\"time_ok\":" + (timeOk ? "true" : "false") +
         ",\"dual_gate_ok\":" + ((checkboxesOk && timeOk) ? "true" : "false") +
         ",\"closeout_free_granted\":" + (freeGranted ? "true" : "false") +
         ",\"free_until\":" + freeJs + ",\"bedtime_hm\":" + bedJs + ",\"wake_hm\":" + wakeJs +
         ",\"bedtime_active\":" + (bedtimeActive ? "true" : "false") +
         ",\"emergency_until\":" + emJs + ",\"game_session_active\":" +
         (gameActive ? "true" : "false") + ",\"game_session_until\":" + gameJs +
         ",\"pre_study_game_cap_min\":" + std::to_string(preCap) +
         ",\"pre_study_game_used_min\":" + std::to_string(preUsed) +
         ",\"pre_study_game_remaining_min\":" + std::to_string(preRem) +
         ",\"bible_done\":" + (bibleDone ? "true" : "false") +
         ",\"bible_afternoon_done\":" + (aftDone ? "true" : "false") +
         ",\"bible_evening_done\":" + (eveDone ? "true" : "false") +
         ",\"bible_due\":\"" + bibleDue + "\"" +
         ",\"plan_confirmed\":" + (planConfirmed ? "true" : "false") +
         ",\"planning_enabled\":" + (planningOn ? "true" : "false") +
         ",\"softland_enabled\":" + (s.softland_enabled ? "true" : "false") + ",\"tasks\":" +
         tasks + "}";
}

bool PublishDayLoopMirror(const std::wstring& behaviorDir) {
  std::string body = DayLoopSnapshotObjectJson(behaviorDir);
  if (body.empty()) return false;
  return WriteBehaviorMirrorFile(behaviorDir, L"day_loop.json", body);
}

std::string DayLoopSnapshot(const std::wstring& behaviorDir, const std::wstring& /*dbPath*/,
                            std::string* extraOut) {
  std::string loop = DayLoopSnapshotObjectJson(behaviorDir);
  if (loop.empty()) return "store_load_failed";
  WriteBehaviorMirrorFile(behaviorDir, L"day_loop.json", loop);
  if (extraOut) *extraOut = ",\"loop\":" + loop;
  return "";
}

std::string DayLoopEvaluateClose(const std::wstring& behaviorDir, const std::wstring& dbPath,
                                 std::string* extraOut) {
  std::string snapExtra;
  std::string err = DayLoopSnapshot(behaviorDir, dbPath, &snapExtra);
  if (!err.empty()) return err;

  ProductivitySoftland s;
  if (!ProductivityLoadSoftland(s)) return "store_load_failed";
  const std::string today = LocalDate();
  std::string grantedDate;
  JsonGetString(s.document_json, "closeout_free_granted_date", &grantedDate);
  if (grantedDate == today) {
    if (extraOut) *extraOut = snapExtra + ",\"granted\":false,\"reason\":\"already_granted\"";
    return "";
  }

  int planned = PlannedMinutesToday(1);
  int tracked = TrackedProductiveMinutes(behaviorDir);
  int total = 0, done = 0;
  TaskCounts(today, 1, &total, &done);
  bool checkboxesOk = (total == 0) || (done >= total);
  int need = planned > 0 ? (planned + 1) / 2 : 0;
  bool timeOk = planned > 0 && tracked >= need;
  if (!checkboxesOk || !timeOk) {
    if (extraOut)
      *extraOut = snapExtra + ",\"granted\":false,\"reason\":\"dual_gate_failed\"";
    return "";
  }

  // SoftLand watch free (YouTube) requires the daily focus goal — dual-gate alone
  // must not open FREE while goal_met is still false (was auto-granting at ~50% plan).
  const int dailyFocus = DailyFocusMinutesFromDoc(s.document_json);
  if (dailyFocus > 0 && tracked < dailyFocus) {
    if (extraOut)
      *extraOut = snapExtra +
                  ",\"granted\":false,\"reason\":\"daily_goal_pending\",\"need_minutes\":" +
                  std::to_string(dailyFocus) + ",\"tracked_minutes\":" + std::to_string(tracked);
    return "";
  }

  s.free_until = AddMinutesLocalIso(60);
  SetRuntimeString(s, "closeout_free_granted_date", today, false);
  err = SaveSoftland(s, behaviorDir);
  if (!err.empty()) return err;
  ProductivityLedgerAdd("earn", 3600, "closeout dual-gate 1h free", "day_loop");
  if (extraOut)
    *extraOut = snapExtra + ",\"granted\":true,\"free_until\":\"" + JsonEscape(s.free_until) + "\"";
  return "";
}

std::string DayLoopSetBedtime(const std::wstring& behaviorDir, const std::string& payload) {
  ProductivitySoftland s;
  if (!ProductivityLoadSoftland(s)) return "store_load_failed";
  std::string bed, wake;
  JsonGetString(payload, "bedtime_hm", &bed);
  JsonGetString(payload, "wake_hm", &wake);
  if (bed.empty() || ParseHm(bed) < 0) return "bad_payload";
  if (!wake.empty() && ParseHm(wake) < 0) return "bad_payload";
  SetRuntimeString(s, "bedtime_hm", bed, false);
  if (!wake.empty())
    SetRuntimeString(s, "wake_hm", wake, false);
  else
    SetRuntimeString(s, "wake_hm", "", true);
  return SaveSoftland(s, behaviorDir);
}

void DayLoopReconcileFocusTarget(ProductivitySoftland& s, const std::wstring& behaviorDir,
                                 int previousMinutes) {
  const int target = DailyFocusMinutesFromDoc(s.document_json);
  if (target == previousMinutes || target == 0 || TrackedProductiveMinutes(behaviorDir) >= target)
    return;
  ProductivityReplaceJsonValue(s.document_json, "goal_met", "false");
  std::string granted;
  JsonGetString(s.document_json, "goal_free_granted_date", &granted);
  if (granted != LocalDate()) return;
  SetRuntimeString(s, "goal_free_granted_date", "", true);
  // Only revoke the all-day grant issued by DayLoopMaybeGrantGoalFree.
  if (s.free_until == EndOfLocalDayIso() && !s.reward_day_active && !ProductivityPassGrantedToday())
    s.free_until.clear();
}

bool DayLoopBlendFocusFromPlan(const std::wstring& behaviorDir) {
  ProductivitySoftland s;
  if (!ProductivityLoadSoftland(s)) return false;
  const std::string today = LocalDate();
  if (!GoalsDoneToday(s.document_json, "plan_confirmed", "plan_confirmed_for_date", today))
    return false;
  if (!gDb) return false;
  ConfirmedStudyTime study;
  if (!ReadStudyTime(gDb, today, study) || study.minutes <= 0) return false;
  const int focus = DailyFocusMinutesFromDoc(s.document_json);
  if (focus > 0) return false;

  const bool bible = GoalsDoneToday(s.document_json, "bible_done", "bible_done_for_date", today);
  if (!RewriteGoalsObject(s, bible, true, false, study.minutes, today, bible ? today : ""))
    return false;
  DayLoopReconcileFocusTarget(s, behaviorDir, 0);
  return SaveSoftland(s, behaviorDir).empty();
}

bool DayLoopMaybeGrantGoalFree(const std::wstring& behaviorDir) {
  DayLoopBlendFocusFromPlan(behaviorDir);

  ProductivitySoftland s;
  if (!ProductivityLoadSoftland(s)) return false;
  if (!s.softland_enabled) return false;

  const std::string today = LocalDate();
  if (BibleRitualPending(s.document_json, today)) return false;
  if (!GoalsDoneToday(s.document_json, "plan_confirmed", "plan_confirmed_for_date", today))
    return false;

  std::string granted;
  JsonGetString(s.document_json, "goal_free_granted_date", &granted);
  int focus = DailyFocusMinutesFromDoc(s.document_json);
  if (focus <= 0 && gDb) {
    ConfirmedStudyTime study;
    if (ReadStudyTime(gDb, today, study) && study.minutes > 0) return false;
  }
  if (granted == today) {
    // Older builds saved a changed target with goal_met=false but kept the
    // zero-target grant. Repair it on the first tick after an update.
    bool met = false;
    if (focus <= 0 || !JsonGetBool(s.document_json, "goal_met", &met) || met) return false;
    if (TrackedProductiveMinutes(behaviorDir) < focus) {
      DayLoopReconcileFocusTarget(s, behaviorDir, -1);
    } else {
      ProductivityReplaceJsonValue(s.document_json, "goal_met", "true");
    }
    return SaveSoftland(s, behaviorDir).empty();
  }

  if (focus > 0 && TrackedProductiveMinutes(behaviorDir) < focus) return false;

  bool bible = GoalsDoneToday(s.document_json, "bible_done", "bible_done_for_date", today);
  std::string bibleDate = bible ? today : "";
  if (!RewriteGoalsObject(s, bible, true, true, focus, today, bibleDate)) return false;
  s.free_until = EndOfLocalDayIso();
  SetRuntimeString(s, "goal_free_granted_date", today, false);
  if (!SaveSoftland(s, behaviorDir).empty()) return false;
  DayLoopClearStudyTempKills(behaviorDir);  // drop study-temp cursor.exe; study free pauses the rest
  ProductivityLedgerAdd("earn", 0,
                        focus == 0 ? "no focus target: free until eod" : "goal_met free until eod",
                        "day_loop");
  return true;
}

bool DayLoopBibleDoneToday(const std::string& softlandDocumentJson) {
  return !BibleRitualPending(softlandDocumentJson, LocalDate());
}

bool DayLoopPlanConfirmedToday(const std::string& softlandDocumentJson) {
  return GoalsDoneToday(softlandDocumentJson, "plan_confirmed", "plan_confirmed_for_date",
                        LocalDate());
}

bool DayLoopMorningLockCleared(const std::string& softlandDocumentJson) {
  // SoftLand settings (allow/watch/block extras) unlock after *morning* Bible + plan.
  // Afternoon/evening devotion still uses BibleRitualPending for free/closeout — not here.
  const std::string today = LocalDate();
  if (!GoalsDoneToday(softlandDocumentJson, "bible_done", "bible_done_for_date", today))
    return false;
  return DayLoopPlanConfirmedToday(softlandDocumentJson);
}

bool DayLoopClearStudyTempKills(const std::wstring& behaviorDir) {
  return ClearStudyTempKills(behaviorDir);
}

bool DayLoopStudyFreeOpen() {
  ProductivitySoftland s;
  if (!ProductivityLoadSoftland(s) || !s.softland_enabled) return false;
  const std::string now = IsoLocalNow();
  const std::string today = LocalDate();
  if (IsoStillActive(s.incubation_until, now)) return false;
  std::string emergency;
  JsonGetString(s.document_json, "emergency_until", &emergency);
  if (IsoStillActive(emergency, now)) return false;
  std::string granted;
  JsonGetString(s.document_json, "goal_free_granted_date", &granted);
  if (granted != today) return false;
  if (BibleRitualPending(s.document_json, today)) return false;
  return IsoStillActive(s.free_until, now);
}

bool DayLoopPlanFreeBlockOpen() {
  ProductivitySoftland s;
  if (!ProductivityLoadSoftland(s)) return false;
  const std::string now = IsoLocalNow();
  const std::string today = LocalDate();
  if (!DayLoopPlanConfirmedToday(s.document_json)) return false;
  if (IsoStillActive(s.incubation_until, now)) return false;
  std::string emergency;
  JsonGetString(s.document_json, "emergency_until", &emergency);
  if (IsoStillActive(emergency, now)) return false;
  if (BibleRitualPending(s.document_json, today)) return false;

  // runtime.plan_block is written by ApplyActivePlanToSoftland: {"id":..,"mode":..,"until":..}
  const size_t key = s.document_json.find("\"plan_block\"");
  if (key == std::string::npos) return false;
  const size_t colon = s.document_json.find(':', key);
  if (colon == std::string::npos) return false;
  size_t i = colon + 1;
  while (i < s.document_json.size() && isspace((unsigned char)s.document_json[i])) ++i;
  if (i >= s.document_json.size() || s.document_json[i] != '{') return false;
  size_t j = i;
  bool inStr = false;
  for (; j < s.document_json.size(); ++j) {
    const char c = s.document_json[j];
    if (inStr) {
      if (c == '\\') ++j;
      else if (c == '"') inStr = false;
      continue;
    }
    if (c == '"') inStr = true;
    else if (c == '}') break;
  }
  const std::string block = s.document_json.substr(i, j - i + 1);
  std::string mode, until;
  JsonGetString(block, "mode", &mode);
  JsonGetString(block, "until", &until);
  return mode == "free" && IsoStillActive(until, now);
}

bool DayLoopBedtimeActive() {
  ProductivitySoftland s;
  if (!ProductivityLoadSoftland(s)) return false;
  bool active = false;
  JsonGetBool(s.document_json, "bedtime_active", &active);
  return active;
}

bool DayLoopTick(const std::wstring& behaviorDir, const std::wstring& dbPath) {
  ProductivitySoftland s;
  if (!ProductivityLoadSoftland(s)) return false;
  bool changed = false;
  const std::string now = IsoLocalNow();
  const std::string today = LocalDate();

  // Midnight / new calendar day: clear sticky bible/plan so morning ritual returns.
  {
    bool bibleSticky = false;
    bool planSticky = false;
    JsonGetBool(s.document_json, "bible_done", &bibleSticky);
    JsonGetBool(s.document_json, "plan_confirmed", &planSticky);
    bool bibleToday =
        GoalsDoneToday(s.document_json, "bible_done", "bible_done_for_date", today);
    bool planToday =
        GoalsDoneToday(s.document_json, "plan_confirmed", "plan_confirmed_for_date", today);
    bool goalMet = false;
    JsonGetBool(s.document_json, "goal_met", &goalMet);
    if ((bibleSticky && !bibleToday) || (planSticky && !planToday) || (goalMet && !planToday)) {
      int focus = DailyFocusMinutesFromDoc(s.document_json);
      if (RewriteGoalsObject(s, false, false, false, focus, "", "")) changed = true;
      // Stale free / goal grant from a prior calendar day must not skip morning.
      std::string goalGrant;
      JsonGetString(s.document_json, "goal_free_granted_date", &goalGrant);
      if (!goalGrant.empty() && goalGrant != today) {
        SetRuntimeString(s, "goal_free_granted_date", "", true);
        changed = true;
      }
      std::string closeGrant;
      JsonGetString(s.document_json, "closeout_free_granted_date", &closeGrant);
      if (!closeGrant.empty() && closeGrant != today) {
        SetRuntimeString(s, "closeout_free_granted_date", "", true);
        changed = true;
      }
      if (!s.free_until.empty()) {
        // free_until dated before today → clear so leftover EOD free doesn't skip ritual.
        std::string fu = s.free_until.size() >= 10 ? s.free_until.substr(0, 10) : "";
        if (!fu.empty() && fu < today) {
          s.free_until.clear();
          changed = true;
        }
      }
      if (s.reward_day_active) {
        s.reward_day_active = false;
        changed = true;
      }
    }

    // Chapter completion is the Bible SoT. A missed SoftLand publish must not
    // keep Gate saying the morning chapter is still pending.
    if (LifeBibleReconcileSoftland(1, behaviorDir)) {
      if (ProductivityLoadSoftland(s)) {
        bibleToday =
            GoalsDoneToday(s.document_json, "bible_done", "bible_done_for_date", today);
        changed = true;
      }
    }

    const int plannedMin = PlannedMinutesToday(1);

    // Upgrade already-confirmed plans once, without changing the calendar.
    if (planToday && bibleToday && plannedMin > 0 &&
        !DateFieldToday(s.document_json, "focus_plan_for_date", today)) {
      if (!SetConfirmedFocus(s, behaviorDir, today)) return false;
      changed = true;
    }

    // Nothing planned is not a finished planning phase. Reopen it, and drop a
    // goal-free window that was granted with an empty plan so Confirm does not
    // jump straight back to a free day.
    if (planToday && plannedMin <= 0) {
      int focus = DailyFocusMinutesFromDoc(s.document_json);
      std::string bibleDate = bibleToday ? today : "";
      if (RewriteGoalsObject(s, bibleToday, false, false, focus, "", bibleDate)) {
        planToday = false;
        changed = true;
        if (!s.reward_day_active) {
          std::string goalGrant;
          JsonGetString(s.document_json, "goal_free_granted_date", &goalGrant);
          if (goalGrant == today) SetRuntimeString(s, "goal_free_granted_date", "", true);
          if (!s.free_until.empty()) {
            std::string fu = s.free_until.size() >= 10 ? s.free_until.substr(0, 10) : "";
            if (fu == today) s.free_until.clear();
          }
        }
      }
    }

    // Arm stays off until today's plan is actually confirmed.
    if (!planToday) {
      if (!s.softland_enabled) {
        s.softland_enabled = true;
        changed = true;
      }
      DisarmHardBlock(behaviorDir);
    }
  }

  std::string emergency;
  JsonGetString(s.document_json, "emergency_until", &emergency);
  if (!emergency.empty() && !IsoStillActive(emergency, now)) {
    SetRuntimeString(s, "emergency_until", "", true);
    changed = true;
  }

  std::string bed, wake;
  JsonGetString(s.document_json, "bedtime_hm", &bed);
  JsonGetString(s.document_json, "wake_hm", &wake);
  bool wasActive = false;
  JsonGetBool(s.document_json, "bedtime_active", &wasActive);
  bool active = false;
  if (!bed.empty()) {
    SYSTEMTIME st;
    GetLocalTime(&st);
    int nowM = st.wHour * 60 + st.wMinute;
    int bedM = ParseHm(bed);
    int wakeM = wake.empty() ? 6 * 60 : ParseHm(wake);
    if (bedM >= 0) {
      if (wakeM < 0) wakeM = 6 * 60;
      // Overnight window: bedtime 23:00 wake 06:00 → active if now>=bed OR now<wake
      if (bedM > wakeM)
        active = nowM >= bedM || nowM < wakeM;
      else
        active = nowM >= bedM && nowM < wakeM;
    }
  }
  if (active != wasActive) {
    SetRuntimeBool(s, "bedtime_active", active);
    changed = true;
  }
  // Sleep window: keep SoftLand on so Focus watch/block lists still apply.
  if (active && !s.softland_enabled) {
    s.softland_enabled = true;
    changed = true;
  }

  if (changed) {
    s.updated_at = IsoLocalNow();
    ProductivityApplyCacheToDocument(s);
    ProductivitySaveSoftland(s);
    ProductivityBumpSeq();
    PublishSoftlandMirror(behaviorDir, s);
  }

  DayLoopMaybeGrantGoalFree(behaviorDir);

  // Closeout SoftLand free is manual only (`day.evaluate_close` / Check unlock).
  // Auto-grant here opened YouTube after ~50% of planned minutes while daily goal unmet.
  PublishDayLoopMirror(behaviorDir);
  return changed;
}

std::string DayLoopEmergencyWinddown(const std::wstring& behaviorDir, const std::string& payload) {
  if (!ConfirmMatches(payload, "EMERGENCY")) return "confirm_required";
  int minutes = 30;
  JsonGetInt(payload, "minutes", &minutes);
  if (minutes < 5) minutes = 5;
  if (minutes > 120) minutes = 120;
  ProductivitySoftland s;
  if (!ProductivityLoadSoftland(s)) return "store_load_failed";
  std::string until = AddMinutesLocalIso(minutes);
  SetRuntimeString(s, "emergency_until", until, false);
  return SaveSoftland(s, behaviorDir);
}

namespace {

int PreStudyGameCapMinutes(const std::string& docJson) {
  int cap = 45;  // Default controlled pre-study gaming cap (minutes/day after Plan is committed)
  JsonGetInt(docJson, "pre_study_game_cap_min", &cap);
  if (cap < 0) cap = 0;
  if (cap > 90) cap = 90;
  return cap;
}

int PreStudyGameUsedToday(const std::string& docJson, const std::string& today) {
  std::string d;
  JsonGetString(docJson, "pre_study_game_date", &d);
  if (d != today) return 0;
  int used = 0;
  JsonGetInt(docJson, "pre_study_game_used_min", &used);
  return used < 0 ? 0 : used;
}

void SetRuntimeInt(ProductivitySoftland& s, const char* key, int val) {
  if (!ProductivityReplaceJsonValue(s.document_json, key, std::to_string(val))) {
    size_t rt = s.document_json.find("\"runtime\"");
    if (rt != std::string::npos) {
      size_t ob = s.document_json.find('{', rt);
      if (ob != std::string::npos) {
        std::string ins = std::string("\"") + key + "\":" + std::to_string(val) + ",";
        s.document_json.insert(ob + 1, ins);
      }
    }
  }
}

}  // namespace

bool PublishGameSessionMirror(const std::wstring& behaviorDir) {
  if (behaviorDir.empty()) return false;
  ProductivitySoftland s;
  if (!ProductivityLoadSoftland(s)) return false;
  const std::string now = IsoLocalNow();
  const std::string today = LocalDate();
  std::string until;
  JsonGetString(s.document_json, "game_session_until", &until);
  const bool active = IsoStillActive(until, now);
  if (!active) until.clear();
  std::string started;
  JsonGetString(s.document_json, "game_session_started_at", &started);
  const bool planConfirmed =
      GoalsDoneToday(s.document_json, "plan_confirmed", "plan_confirmed_for_date", today);
  const int preCap = PreStudyGameCapMinutes(s.document_json);
  const int preUsed = PreStudyGameUsedToday(s.document_json, today);
  const int preRem = preCap > preUsed ? (preCap - preUsed) : 0;
  std::string body = std::string("{\"active\":") + (active ? "true" : "false") +
                     ",\"until\":" + (until.empty() ? "null" : ("\"" + JsonEscape(until) + "\"")) +
                     ",\"started_at\":" +
                     (started.empty() || !active ? "null" : ("\"" + JsonEscape(started) + "\"")) +
                     ",\"plan_confirmed_today\":" + (planConfirmed ? "true" : "false") +
                     ",\"pre_study_game_cap_min\":" + std::to_string(preCap) +
                     ",\"pre_study_game_used_min\":" + std::to_string(preUsed) +
                     ",\"pre_study_game_remaining_min\":" + std::to_string(preRem) +
                     ",\"updated_at\":\"" + JsonEscape(now) + "\"}";
  return WriteBehaviorMirrorFile(behaviorDir, L"game_session.json", body);
}

bool GameSessionOpen() {
  ProductivitySoftland s;
  if (!ProductivityLoadSoftland(s)) return false;
  std::string until;
  JsonGetString(s.document_json, "game_session_until", &until);
  return IsoStillActive(until, IsoLocalNow());
}

std::string GameSessionStart(const std::wstring& behaviorDir, int minutes, std::string* extraOut) {
  if (DayLoopBedtimeActive()) return "bedtime_active";
  ProductivitySoftland s;
  if (!ProductivityLoadSoftland(s)) return "store_load_failed";

  const std::string today = LocalDate();
  const bool earnedFree = DayLoopStudyFreeOpen() || ProductivityFreeDayOpen();
  bool usedPreStudyPass = false;
  int preRemAfter = 0;

  if (!earnedFree) {
    // Controlled pre-study gaming: user MUST commit today's Plan first, then
    // gets a strictly capped daily warm-up gaming budget (default 45 min/day).
    const bool planConfirmed =
        GoalsDoneToday(s.document_json, "plan_confirmed", "plan_confirmed_for_date", today);
    if (!planConfirmed) return "plan_required";

    const int preCap = PreStudyGameCapMinutes(s.document_json);
    const int preUsed = PreStudyGameUsedToday(s.document_json, today);
    const int preRem = preCap > preUsed ? (preCap - preUsed) : 0;
    if (preRem <= 0) return "pre_study_game_exhausted";

    if (minutes < 10) minutes = 10;
    if (minutes > preRem) minutes = preRem;
    usedPreStudyPass = true;
    preRemAfter = preRem - minutes;
    SetRuntimeString(s, "pre_study_game_date", today, false);
    SetRuntimeInt(s, "pre_study_game_used_min", preUsed + minutes);
  } else {
    if (minutes < 15) minutes = 15;
    if (minutes > 180) minutes = 180;
  }

  const std::string now = IsoLocalNow();
  const std::string until = AddMinutesLocalIso(minutes);
  // SoftLand free covers sites; game_session_until marks tracker/Arm nap window.
  if (!IsoStillActive(s.free_until, now) ||
      (s.free_until.size() >= 19 && until.size() >= 19 && until > s.free_until.substr(0, 19))) {
    s.free_until = until;
  }
  SetRuntimeString(s, "game_session_until", until, false);
  SetRuntimeString(s, "game_session_started_at", now, false);
  std::string err = SaveSoftland(s, behaviorDir);
  if (!err.empty()) return err;
  PublishGameSessionMirror(behaviorDir);
  PublishDayLoopMirror(behaviorDir);
  if (extraOut) {
    *extraOut = ",\"game_session\":{\"active\":true,\"until\":\"" + JsonEscape(until) +
                "\",\"minutes\":" + std::to_string(minutes) +
                ",\"pre_study_pass\":" + (usedPreStudyPass ? "true" : "false") +
                ",\"pre_study_remaining_min\":" + std::to_string(preRemAfter) + "}";
  }
  return "";
}

std::string GameSessionStop(const std::wstring& behaviorDir, std::string* extraOut) {
  ProductivitySoftland s;
  if (!ProductivityLoadSoftland(s)) return "store_load_failed";
  SetRuntimeString(s, "game_session_until", "", true);
  SetRuntimeString(s, "game_session_started_at", "", true);
  // Keep SoftLand free_until (goal/reward/pass) — only end the tracking/enforcer nap.
  std::string err = SaveSoftland(s, behaviorDir);
  if (!err.empty()) return err;
  PublishGameSessionMirror(behaviorDir);
  PublishDayLoopMirror(behaviorDir);
  if (extraOut) *extraOut = ",\"game_session\":{\"active\":false,\"until\":null}";
  return "";
}

std::string GameRulesSync(const std::wstring& behaviorDir, const std::string& payload,
                          std::string* extraOut) {
  ProductivitySoftland s;
  if (!ProductivityLoadSoftland(s)) return "store_load_failed";
  const std::string today = LocalDate();
  bool changed = false;

  int cap = -1;
  if (JsonGetInt(payload, "pre_study_game_cap_min", &cap)) {
    if (cap < 0) cap = 0;
    if (cap > 90) cap = 90;
    if (cap != PreStudyGameCapMinutes(s.document_json)) {
      SetRuntimeInt(s, "pre_study_game_cap_min", cap);
      changed = true;
    }
  }

  std::string incDate;
  int incUsed = -1;
  if (JsonGetString(payload, "date", &incDate) && incDate == today &&
      JsonGetInt(payload, "pre_study_game_used_min", &incUsed) && incUsed >= 0) {
    const int curUsed = PreStudyGameUsedToday(s.document_json, today);
    if (incUsed > curUsed) {
      SetRuntimeString(s, "pre_study_game_date", today, false);
      SetRuntimeInt(s, "pre_study_game_used_min", incUsed);
      changed = true;
    }
  }

  if (changed) {
    std::string err = SaveSoftland(s, behaviorDir);
    if (!err.empty()) return err;
    PublishGameSessionMirror(behaviorDir);
    PublishDayLoopMirror(behaviorDir);
  }
  const int finalCap = PreStudyGameCapMinutes(s.document_json);
  const int finalUsed = PreStudyGameUsedToday(s.document_json, today);
  if (extraOut) {
    *extraOut = ",\"pre_study_game_cap_min\":" + std::to_string(finalCap) +
                ",\"pre_study_game_used_min\":" + std::to_string(finalUsed) +
                ",\"changed\":" + (changed ? "true" : "false");
  }
  return "";
}

std::string DayLoopImportFromDate(const std::string& payload, int userId, std::string* extraOut) {
  (void)payload;
  (void)userId;
  (void)extraOut;
  // Product rule: unfinished yesterday plans do not carry into today.
  return "carry_disabled";
}
