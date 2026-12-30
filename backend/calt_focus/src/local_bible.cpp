#include "local_bible.h"

#include "day_loop.h"
#include "life_content.h"
#include "paths.h"
#include "productivity_store.h"

#include <windows.h>

#include <cstdlib>
#include <mutex>
#include <string>

namespace {

std::mutex gLocalInitMu;
bool gLocalStoreReady = false;

std::wstring ResolveProductivityDbPath() {
  if (const wchar_t* env = _wgetenv(L"CALT_DB")) {
    if (env[0]) return env;
  }
  const std::wstring beh = DataBehaviorDir();
  const size_t slash = beh.find_last_of(L"\\/");
  const std::wstring base = (slash != std::wstring::npos) ? beh.substr(0, slash) : RepoRoot();
  return base + L"\\productivity.db";
}

bool EnsureLocalStore() {
  std::lock_guard<std::mutex> lk(gLocalInitMu);
  if (gLocalStoreReady) return true;
  ProductivityLockGuard storeLock;
  if (gLocalStoreReady) return true;
  const std::wstring dbPath = ResolveProductivityDbPath();
  if (!ProductivityStoreOpen(dbPath)) return false;
  ProductivityMigrateAndImport(SoftlandPolicyPath());
  LifeEnsureTables();
  gLocalStoreReady = true;
  return true;
}

std::string EscapeJson(const std::string& s) {
  std::string o;
  o.reserve(s.size() + 8);
  for (char c : s) {
    if (c == '"')
      o += "\\\"";
    else if (c == '\\')
      o += "\\\\";
    else if (c == '\n')
      o += "\\n";
    else if (c == '\r')
      o += "\\r";
    else if (c == '\t')
      o += "\\t";
    else
      o.push_back(c);
  }
  return o;
}

std::string ExtractPayloadObject(const std::string& req) {
  const std::string needle = "\"payload\"";
  size_t p = req.find(needle);
  if (p == std::string::npos) return "{}";
  size_t colon = req.find(':', p + needle.size());
  if (colon == std::string::npos) return "{}";
  size_t i = colon + 1;
  while (i < req.size() && (req[i] == ' ' || req[i] == '\t' || req[i] == '\r' || req[i] == '\n'))
    ++i;
  if (i >= req.size() || req[i] != '{') return "{}";
  int depth = 0;
  bool inStr = false;
  bool esc = false;
  size_t start = i;
  for (; i < req.size(); ++i) {
    char c = req[i];
    if (inStr) {
      if (esc)
        esc = false;
      else if (c == '\\')
        esc = true;
      else if (c == '"')
        inStr = false;
    } else {
      if (c == '"')
        inStr = true;
      else if (c == '{')
        ++depth;
      else if (c == '}') {
        --depth;
        if (depth == 0) return req.substr(start, i - start + 1);
      }
    }
  }
  return "{}";
}

bool JsonGetString(const std::string& body, const char* key, std::string* out) {
  if (!out) return false;
  std::string needle = std::string("\"") + key + "\"";
  size_t p = body.find(needle);
  if (p == std::string::npos) return false;
  size_t colon = body.find(':', p + needle.size());
  if (colon == std::string::npos) return false;
  size_t i = colon + 1;
  while (i < body.size() && (body[i] == ' ' || body[i] == '\t' || body[i] == '\r' || body[i] == '\n'))
    ++i;
  if (i >= body.size() || body[i] != '"') return false;
  ++i;
  std::string s;
  while (i < body.size() && body[i] != '"') {
    if (body[i] == '\\' && i + 1 < body.size()) {
      char e = body[++i];
      ++i;
      switch (e) {
        case '"': s.push_back('"'); break;
        case '\\': s.push_back('\\'); break;
        case '/': s.push_back('/'); break;
        case 'n': s.push_back('\n'); break;
        case 'r': s.push_back('\r'); break;
        case 't': s.push_back('\t'); break;
        case 'b': s.push_back('\b'); break;
        case 'f': s.push_back('\f'); break;
        default: s.push_back(e); break;
      }
      continue;
    }
    s.push_back(body[i++]);
  }
  *out = std::move(s);
  return true;
}

bool JsonGetInt(const std::string& body, const char* key, int* out) {
  if (!out) return false;
  std::string needle = std::string("\"") + key + "\"";
  size_t p = body.find(needle);
  if (p == std::string::npos) return false;
  size_t colon = body.find(':', p + needle.size());
  if (colon == std::string::npos) return false;
  size_t i = colon + 1;
  while (i < body.size() && (body[i] == ' ' || body[i] == '\t')) ++i;
  if (i >= body.size()) return false;
  char* endp = nullptr;
  long v = std::strtol(body.c_str() + i, &endp, 10);
  if (endp == body.c_str() + i) return false;
  *out = static_cast<int>(v);
  return true;
}

bool JsonGetBool(const std::string& body, const char* key, bool* out) {
  if (!out) return false;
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

std::string MakeErr(const std::string& id, const std::string& err) {
  return std::string("{\"type\":\"enforcer_cmd_result\",\"ok\":false,\"id\":\"") +
         EscapeJson(id) + "\",\"error\":\"" + EscapeJson(err) + "\",\"local\":true}";
}

std::string MakeOk(const std::string& id, const std::string& extra) {
  return std::string("{\"type\":\"enforcer_cmd_result\",\"ok\":true,\"id\":\"") +
         EscapeJson(id) + "\",\"local\":true" + extra + "}";
}

}  // namespace

bool LocalBibleCanHandle(const std::string& op) {
  return op.rfind("bible.", 0) == 0 || op.rfind("journal.", 0) == 0;
}

std::string LocalBibleHandleCommand(const std::string& op, const std::string& id,
                                    const std::string& reqJson) {
  if (!EnsureLocalStore()) return MakeErr(id, "local_db_open_failed");

  const std::wstring behaviorDir = DataBehaviorDir();
  const std::wstring bibleDir = DataBibleDir();
  const std::string payload = ExtractPayloadObject(reqJson);

  ProductivityLockGuard lock;

  if (op == "journal.today") {
    int userId = 1;
    std::string day;
    JsonGetInt(payload, "user_id", &userId);
    if (userId <= 0) userId = 1;
    JsonGetString(payload, "day", &day);
    return MakeOk(id, ",\"summary\":" + LifeJournalSummaryJson(day, userId));
  }
  if (op == "journal.log") {
    int userId = 1;
    int limit = 30;
    JsonGetInt(payload, "user_id", &userId);
    if (userId <= 0) userId = 1;
    JsonGetInt(payload, "limit", &limit);
    return MakeOk(id, ",\"entries\":" + LifeJournalLogJson(limit, userId));
  }
  if (op == "journal.upsert") {
    int userId = 1;
    JsonGetInt(payload, "user_id", &userId);
    if (userId <= 0) userId = 1;
    std::string entry;
    if (!LifeJournalUpsert(payload, userId, &entry)) return MakeErr(id, "journal_upsert_failed");
    PublishJournalMirrors(behaviorDir, userId);
    return MakeOk(id, ",\"entry\":" + entry);
  }

  if (op == "bible.today" || op == "bible.state") {
    int userId = 1;
    JsonGetInt(payload, "user_id", &userId);
    if (userId <= 0) userId = 1;
    return MakeOk(id, ",\"state\":" + LifeBibleTodayJson(userId, bibleDir));
  }
  if (op == "bible.tick") {
    int userId = 1;
    std::string book;
    int chapter = 1;
    bool done = true;
    JsonGetInt(payload, "user_id", &userId);
    if (userId <= 0) userId = 1;
    JsonGetString(payload, "book", &book);
    JsonGetInt(payload, "chapter", &chapter);
    JsonGetBool(payload, "done", &done);
    std::string state;
    if (!LifeBibleTick(userId, book, chapter, done, bibleDir, behaviorDir, &state))
      return MakeErr(id, "tick_failed");
    PublishBibleDevotionMirror(behaviorDir, bibleDir, userId);
    return MakeOk(id, ",\"state\":" + state);
  }
  if (op == "bible.heartbeat") {
    int userId = 1;
    std::string book;
    int chapter = 1;
    bool focused = true;
    JsonGetInt(payload, "user_id", &userId);
    if (userId <= 0) userId = 1;
    JsonGetString(payload, "book", &book);
    JsonGetInt(payload, "chapter", &chapter);
    JsonGetBool(payload, "focused", &focused);
    std::string state;
    if (!LifeBibleHeartbeat(userId, book, chapter, focused, bibleDir, &state))
      return MakeErr(id, "heartbeat_failed");
    return MakeOk(id, ",\"state\":" + state);
  }
  if (op == "bible.devotion.today") {
    int userId = 1;
    JsonGetInt(payload, "user_id", &userId);
    if (userId <= 0) userId = 1;
    PublishBibleDevotionMirror(behaviorDir, bibleDir, userId);
    return MakeOk(id, ",\"devotion\":" + LifeBibleDevotionTodayJson(userId, bibleDir));
  }
  if (op == "bible.devotion.done") {
    int userId = 1;
    std::string slot;
    bool done = true;
    JsonGetInt(payload, "user_id", &userId);
    if (userId <= 0) userId = 1;
    JsonGetString(payload, "slot", &slot);
    JsonGetBool(payload, "done", &done);
    if (done && !LifeBibleDevotionSlotOpen(slot)) return MakeErr(id, "slot_not_open");
    std::string out;
    if (!LifeBibleDevotionDone(userId, slot, done, bibleDir, behaviorDir, &out))
      return MakeErr(id, "devotion_failed");
    PublishBibleDevotionMirror(behaviorDir, bibleDir, userId);
    return MakeOk(id, ",\"devotion\":" + out);
  }
  if (op == "bible.devotion.notes") {
    int userId = 1;
    std::string slot, notes;
    JsonGetInt(payload, "user_id", &userId);
    if (userId <= 0) userId = 1;
    JsonGetString(payload, "slot", &slot);
    JsonGetString(payload, "notes", &notes);
    std::string out;
    if (!LifeBibleDevotionNotes(userId, slot, notes, bibleDir, &out))
      return MakeErr(id, "devotion_failed");
    PublishBibleDevotionMirror(behaviorDir, bibleDir, userId);
    return MakeOk(id, ",\"devotion\":" + out);
  }
  if (op == "bible.devotion.assign") {
    int userId = 1;
    std::string slot, book;
    int chapter = 1;
    JsonGetInt(payload, "user_id", &userId);
    if (userId <= 0) userId = 1;
    JsonGetString(payload, "slot", &slot);
    JsonGetString(payload, "book", &book);
    JsonGetInt(payload, "chapter", &chapter);
    std::string out;
    if (!LifeBibleDevotionAssign(userId, slot, book, chapter, bibleDir, &out))
      return MakeErr(id, "devotion_failed");
    PublishBibleDevotionMirror(behaviorDir, bibleDir, userId);
    return MakeOk(id, ",\"devotion\":" + out);
  }
  if (op == "bible.devotion.step") {
    int userId = 1;
    std::string slot;
    int delta = 1;
    JsonGetInt(payload, "user_id", &userId);
    if (userId <= 0) userId = 1;
    JsonGetString(payload, "slot", &slot);
    JsonGetInt(payload, "delta", &delta);
    std::string out;
    if (!LifeBibleDevotionStep(userId, slot, delta, bibleDir, &out))
      return MakeErr(id, "devotion_failed");
    PublishBibleDevotionMirror(behaviorDir, bibleDir, userId);
    return MakeOk(id, ",\"devotion\":" + out);
  }
  if (op == "bible.devotion.prayer") {
    int userId = 1;
    std::string slot, text;
    bool reset = false;
    JsonGetInt(payload, "user_id", &userId);
    if (userId <= 0) userId = 1;
    JsonGetString(payload, "slot", &slot);
    JsonGetString(payload, "text", &text);
    JsonGetBool(payload, "reset", &reset);
    std::string out;
    if (!LifeBibleDevotionPrayer(userId, slot, text, reset, bibleDir, &out))
      return MakeErr(id, "devotion_failed");
    PublishBibleDevotionMirror(behaviorDir, bibleDir, userId);
    return MakeOk(id, ",\"devotion\":" + out);
  }

  return MakeErr(id, "unknown_local_bible_op");
}

void LocalBibleRefreshMirrors() {
  if (!EnsureLocalStore()) return;
  const std::wstring behaviorDir = DataBehaviorDir();
  const std::wstring bibleDir = DataBibleDir();
  ProductivityLockGuard lock;
  PublishBibleDevotionMirror(behaviorDir, bibleDir, 1);
  LifeBibleReconcileSoftland(1, behaviorDir);
  PublishJournalMirrors(behaviorDir, 1);
  PublishDayLoopMirror(behaviorDir);
}
