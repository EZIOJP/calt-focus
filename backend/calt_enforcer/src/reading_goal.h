#pragma once

#include "productivity_store.h"
#include "sqlite3.h"

// Daily totals are absolute so repeated webhook deliveries are idempotent.
inline std::string ReadingGoalCommand(const std::string& operation, int minutes,
                                      std::string* response, bool* met = nullptr) {
  constexpr int targetMinutes = 20;
  const std::string day = ProductivityLocalDate();
  ProductivityLockGuard lock;
  if (!gDb ||
      sqlite3_exec(gDb, "CREATE TABLE IF NOT EXISTS reading_goal_daily("
                        "day TEXT PRIMARY KEY, minutes INTEGER NOT NULL "
                        "CHECK(minutes BETWEEN 0 AND 1440))",
                   nullptr, nullptr, nullptr) != SQLITE_OK ||
      sqlite3_exec(gDb, "CREATE TABLE IF NOT EXISTS reading_goal_timer("
                        "day TEXT PRIMARY KEY, seconds INTEGER NOT NULL DEFAULT 0, "
                        "started INTEGER)", nullptr, nullptr, nullptr) != SQLITE_OK)
    return "reading_goal_store_failed";

  sqlite3_stmt* statement = nullptr;
  if (operation == "start" || operation == "stop") {
    const char* sql = operation == "start"
        ? "INSERT INTO reading_goal_timer(day, started) VALUES(?1, unixepoch()) "
          "ON CONFLICT(day) DO UPDATE SET started = coalesce(started, excluded.started)"
        : "UPDATE reading_goal_timer SET seconds = min(86400, seconds + "
          "max(0, unixepoch() - started)), started = NULL WHERE day = ?1 AND started IS NOT NULL";
    if (sqlite3_prepare_v2(gDb, sql, -1, &statement, nullptr) != SQLITE_OK)
      return "reading_goal_store_failed";
    sqlite3_bind_text(statement, 1, day.c_str(), -1, SQLITE_TRANSIENT);
    const int result = sqlite3_step(statement);
    sqlite3_finalize(statement);
    if (result != SQLITE_DONE) return "reading_goal_store_failed";
  }
  if (operation == "set_minutes") {
    const char* writeSql = "INSERT INTO reading_goal_daily(day, minutes) VALUES(?1, ?2) "
                           "ON CONFLICT(day) DO UPDATE SET minutes = excluded.minutes";
    if (sqlite3_prepare_v2(gDb, writeSql, -1, &statement, nullptr) != SQLITE_OK)
      return "reading_goal_store_failed";
    sqlite3_bind_text(statement, 1, day.c_str(), -1, SQLITE_TRANSIENT);
    sqlite3_bind_int(statement, 2, minutes);
    const int result = sqlite3_step(statement);
    sqlite3_finalize(statement);
    if (result != SQLITE_DONE) return "reading_goal_store_failed";
  }
  {
    const char* readSql =
        "SELECT max(coalesce((SELECT minutes FROM reading_goal_daily WHERE day = ?1), 0), "
        "coalesce((SELECT seconds / 60 FROM reading_goal_timer WHERE day = ?1), 0)), "
        "coalesce((SELECT started FROM reading_goal_timer WHERE day = ?1), 0)";
    if (sqlite3_prepare_v2(gDb, readSql, -1, &statement, nullptr) != SQLITE_OK)
      return "reading_goal_store_failed";
    sqlite3_bind_text(statement, 1, day.c_str(), -1, SQLITE_TRANSIENT);
    const int result = sqlite3_step(statement);
    const auto started = result == SQLITE_ROW ? sqlite3_column_int64(statement, 1) : 0;
    if (result == SQLITE_ROW) minutes = sqlite3_column_int(statement, 0);
    sqlite3_finalize(statement);
    if (result != SQLITE_ROW) return "reading_goal_store_failed";
    if (met) *met = minutes >= targetMinutes;
    if (response) {
      *response = ",\"reading_goal\":{\"day\":\"" + day + "\",\"minutes\":" +
                  std::to_string(minutes) + ",\"target_minutes\":" +
                  std::to_string(targetMinutes) + ",\"timer_started_at\":" +
                  std::to_string(started) + ",\"met\":" +
                  (minutes >= targetMinutes ? "true}" : "false}");
    }
  }
  return "";
}
