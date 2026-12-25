#pragma once
#include "sqlite3.h"
#include <string>

struct ConfirmedStudyTime {
  int minutes = 0;
  int blocks = 0;
};

// UTC intervals clipped to local midnight boundaries. Merge intersecting
// intervals so a duplicated calendar block cannot raise the requirement.
inline bool ReadStudyTime(sqlite3* db, const std::string& day, ConfirmedStudyTime& out) {
  if (!db) return false;
  sqlite3_stmt* q = nullptr;
  const char* sql = R"SQL(
      WITH bounds AS (SELECT unixepoch(?1,'utc') AS a, unixepoch(?1,'+1 day','utc') AS b)
      SELECT max(a,unixepoch(start_at)), min(b,unixepoch(end_at))
      FROM planner_blocks, bounds WHERE user_id=1
        AND category IN ('study','work','coursework','deep_work','focus')
        AND status NOT IN ('cancelled','rolled')
        AND unixepoch(start_at)<b AND unixepoch(end_at)>a ORDER BY 1,2
    )SQL";
  if (sqlite3_prepare_v2(db, sql, -1, &q, nullptr) != SQLITE_OK) return false;
  sqlite3_bind_text(q, 1, day.c_str(), -1, SQLITE_TRANSIENT);
  sqlite3_int64 through = 0, seconds = 0;
  int rc, count = 0;
  while ((rc = sqlite3_step(q)) == SQLITE_ROW) {
    auto start = sqlite3_column_int64(q, 0), end = sqlite3_column_int64(q, 1);
    if (end <= start || end <= through) continue;
    seconds += end - (start > through ? start : through);
    through = end;
    ++count;
  }
  sqlite3_finalize(q);
  if (rc != SQLITE_DONE) return false;
  out = {static_cast<int>(seconds / 60), count};
  return true;
}
