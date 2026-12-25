#include "day_loop.h"
#include "productivity_store.h"
#include "confirmed_study.h"
#include <cassert>
#include <filesystem>
#include <iostream>

// Pass a new temporary directory. Never open the live store.
int wmain(int argc, wchar_t** argv) {
  namespace fs = std::filesystem;
  if (argc != 2 || !fs::create_directory(argv[1])) return 1;
  fs::path root(argv[1]);
  const auto dir = (root / L"behavior").wstring();
  fs::create_directory(dir);
  const auto db = (root / L"productivity.db").wstring();
  assert(ProductivityStoreOpen(db));
  assert(ProductivityMigrateAndImport(dir + L"\\softland_policy.json"));
  const auto today = ProductivityLocalDate();
  const auto date = "\"" + today + "\"";
  ProductivitySoftland s;
  assert(ProductivityLoadSoftland(s));
  const auto goals = std::string("{\"daily_focus_minutes\":0,\"bible_done\":true,\"bible_done_for_date\":")+date+
    ",\"bible_afternoon_for_date\":"+date+",\"bible_evening_for_date\":"+date+
    ",\"plan_confirmed\":true,\"plan_confirmed_for_date\":"+date+",\"goal_met\":true}";
  assert(ProductivityReplaceJsonValue(s.document_json, "goals", goals));
  s.softland_enabled = true;
  assert(ProductivitySaveSoftland(s));
  auto sql = [](const char* q) {
    char* error = nullptr;
    if (sqlite3_exec(gDb,q,nullptr,nullptr,&error) != SQLITE_OK) { std::cerr<<error; std::abort(); }
  };
  sql(R"SQL(
    WITH items(kind,a,b,state) AS (VALUES
    ('study',540,630,'scheduled'),('work',600,675,'done'),
    ('study',600,675,'scheduled'),('food',720,780,'scheduled'),('personal',780,795,'scheduled'),
    ('study',800,880,'cancelled'),('study',900,960,'rolled'))
    INSERT INTO planner_blocks(user_id,title,category,start_at,end_at,planned_minutes,remaining_minutes,status)
    SELECT 1,'test',kind,datetime('now','localtime','start of day','+'||a||' minutes','utc'),
    datetime('now','localtime','start of day','+'||b||' minutes','utc'),b-a,b-a,state FROM items;
  )SQL");
  auto check = [&](int target, bool free) {
    assert(ProductivityLoadSoftland(s));
    std::cout << "Expect " << target << " min, free=" << free << std::endl;
    assert(s.document_json.find("\"daily_focus_minutes\":"+std::to_string(target)+",") != std::string::npos);
    assert(!s.free_until.empty() == free);
  };
  DayLoopTick(dir, db);
  check(135,false);
  auto confirm = [&]() {
    auto err=DayLoopConfirmPlan(dir,nullptr);
    if(!err.empty()) std::cerr << err << std::endl;
    assert(err.empty());
  };
  confirm();
  check(135,false);
  assert(ProductivityReplaceJsonValue(s.document_json,"daily_focus_minutes","0"));
  assert(ProductivityReplaceJsonValue(s.document_json,"focus_override_for_date",date));
  assert(ProductivitySaveSoftland(s));
  DayLoopTick(dir, db);
  check(0,true);
  confirm();
  check(0,true);
  assert(ProductivityReplaceJsonValue(s.document_json,"focus_override_for_date","\"2000-01-01\""));
  assert(ProductivitySaveSoftland(s));
  sql("DELETE FROM planner_blocks WHERE category='work' OR status='done' OR planned_minutes=75");
  confirm();
  check(90,false);
  sql("DELETE FROM planner_blocks WHERE category NOT IN ('food','personal')");
  confirm();
  check(0,true);
  ProductivityStoreClose();
  std::cout << "PASS confirmed plan, overlap, today override, expired override, routine-only day\n";
}

