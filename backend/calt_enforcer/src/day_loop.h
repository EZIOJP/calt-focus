#pragma once

#include <string>

struct ProductivitySoftland;
void DayLoopReconcileFocusTarget(ProductivitySoftland& s, const std::wstring& behaviorDir,
                                 int previousMinutes);

/** If today's confirmed plan has study time and the focus target is 0, copy the
 *  study minutes onto the target and drop a zero-target free grant. */
bool DayLoopBlendFocusFromPlan(const std::wstring& behaviorDir);

/** Ensure productivity_day_tasks DDL. */
void DayLoopEnsureSchema();

/** JSON array of tasks for local date (YYYY-MM-DD; empty = today). */
std::string DayLoopTaskListJson(const std::string& dateYmdOrEmpty, int userId = 1);

bool DayLoopTaskUpsert(const std::string& payloadJson, int userId, std::string* outTaskJson);
bool DayLoopTaskSetDone(long long id, bool done, int userId);
bool DayLoopTaskDelete(long long id, int userId);

/**
 * Confirm morning plan: SoftLand ON + Arm ON (study day).
 * Requires every Bible slot that is due (morning, afternoon from 12:00, evening from 17:00)
 * and at least one planned minute. Seeds kill list (incl. cursor until goal).
 * No ledger credit. Returns error token or empty; *extraOut gateway fragment.
 */
std::string DayLoopConfirmPlan(const std::wstring& behaviorDir, std::string* extraOut);

/**
 * Landing / close-out snapshot: planned, tracked, tasks, free, bedtime, mode hints.
 * Writes JSON object fields into *extraOut (leading comma form for gateway).
 */
std::string DayLoopSnapshot(const std::wstring& behaviorDir, const std::wstring& dbPath,
                            std::string* extraOut);

/** Full loop object JSON (for mirrors). Empty on failure. */
std::string DayLoopSnapshotObjectJson(const std::wstring& behaviorDir);

/** SQLite day-loop → behavior/day_loop.json for Focus FE (no pipe on load). */
bool PublishDayLoopMirror(const std::wstring& behaviorDir);

/**
 * Dual gate: all tasks done (or zero tasks) AND tracked ≥ 50% planned → grant 1h free once/day.
 * Returns error or empty; *extraOut may include grant info.
 */
std::string DayLoopEvaluateClose(const std::wstring& behaviorDir, const std::wstring& dbPath,
                                 std::string* extraOut);

/** Set runtime.bedtime_hm / wake_hm. Payload: bedtime_hm, optional wake_hm. */
std::string DayLoopSetBedtime(const std::wstring& behaviorDir, const std::string& payload);

/** Tick: bedtime_active; goal-met EOD free; optional dual-gate evaluate_close. */
bool DayLoopTick(const std::wstring& behaviorDir, const std::wstring& dbPath);

/** True when every Bible slot that is due right now is done for today. */
bool DayLoopBibleDoneToday(const std::string& softlandDocumentJson);

/** True when SoftLand goals.plan_confirmed + plan_confirmed_for_date == today. */
bool DayLoopPlanConfirmedToday(const std::string& softlandDocumentJson);

/**
 * Morning ritual cleared: due Bible slots done, and today's plan confirmed.
 * Used so SoftLand site/schedule/mode edits work without a free day once the day is open.
 * Arm / kill-list still require ProductivityFreeDayOpen.
 */
bool DayLoopMorningLockCleared(const std::string& softlandDocumentJson);

/** Drop study-temp kills (cursor.exe) after free/reward/pass. Games stay on the list. */
bool DayLoopClearStudyTempKills(const std::wstring& behaviorDir);

/**
 * Study goal met today and the end-of-day free window is still open.
 * Pauses Arm so games and other kill-list apps can run. Porn stays a site rule.
 * False during incubation and emergency wind-down. Does not unlock settings edits.
 */
bool DayLoopStudyFreeOpen();

/**
 * True while a confirmed plan block mapped to "free" (lunch, meal, break, free time, relax)
 * is running: Arm kills pause until the block ends. Bible ritual, incubation, and
 * emergency wind-down still keep kills on; callers also check bedtime.
 */
bool DayLoopPlanFreeBlockOpen();

/**
 * SoftLand runtime.bedtime_active (clock between bedtime_hm and wake_hm).
 * Sleep is strict: SoftLand study for Focus sites; Arm kills are not paused by free.
 * Emergency wind-down still opens limited web; it does not pause Arm here.
 */
bool DayLoopBedtimeActive();

/**
 * Emergency wind-down: confirm EMERGENCY → emergency_until = now+minutes (default 30).
 * SoftLand decide treats as free for non-distraction hosts while active.
 */
std::string DayLoopEmergencyWinddown(const std::wstring& behaviorDir, const std::string& payload);

/**
 * Timed Game Session — SoftLand free + Arm pause + FG tracking sleep.
 * SoftLand ≠ Arm under the hood; this is one UX that naps both for gaming.
 * Requires an open free window (goal/reward/pass) and refuses during bedtime.
 */
bool GameSessionOpen();
std::string GameSessionStart(const std::wstring& behaviorDir, int minutes, std::string* extraOut);
std::string GameSessionStop(const std::wstring& behaviorDir, std::string* extraOut);
std::string GameRulesSync(const std::wstring& behaviorDir, const std::string& payload,
                          std::string* extraOut);
bool PublishGameSessionMirror(const std::wstring& behaviorDir);

/**
 * Disabled: unfinished plans do not carry across days (returns carry_disabled).
 */
std::string DayLoopImportFromDate(const std::string& payload, int userId, std::string* extraOut);
