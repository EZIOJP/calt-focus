#pragma once

#include <string>

/** Journal + Bible day SoT in vocab_app.db (Focus / enforcer owned). */
void LifeEnsureTables();

// --- Journal (user_id default 1) ---
std::string LifeJournalSummaryJson(const std::string& dayYmd, int userId = 1);
std::string LifeJournalLogJson(int limit, int userId = 1);
bool LifeJournalUpsert(const std::string& payloadJson, int userId, std::string* outEntryJson);

/** journal_today.json + journal_log.json for Focus FE reads. */
bool PublishJournalMirrors(const std::wstring& behaviorDir, int userId = 1);

// --- Bible progress ---
/** Ensure today's row; import legacy day_*.json once if SQLite empty. */
void LifeBibleEnsureToday(int userId, const std::wstring& bibleDataDir);

std::string LifeBibleTodayJson(int userId, const std::wstring& bibleDataDir);
std::string LifeBibleStateJson(int userId, const std::wstring& bibleDataDir);

/** Mark assigned chapter done/undone; updates SoftLand goals.bible_done + publishes. */
bool LifeBibleTick(int userId, const std::string& book, int chapter, bool done,
                   const std::wstring& bibleDataDir, const std::wstring& behaviorDir,
                   std::string* outStateJson);

/** If today's Bible row is already complete, publish SoftLand goals Gate reads. */
bool LifeBibleReconcileSoftland(int userId, const std::wstring& behaviorDir);

bool LifeBibleHeartbeat(int userId, const std::string& book, int chapter, bool focused,
                        const std::wstring& bibleDataDir, std::string* outStateJson);

bool LifeBibleDevotionDone(int userId, const std::string& slot, bool done,
                           const std::wstring& bibleDataDir, const std::wstring& behaviorDir,
                           std::string* outJson);

/** Afternoon opens at 12:00, evening at 17:00. Morning is always open. */
bool LifeBibleDevotionSlotOpen(const std::string& slot);

bool LifeBibleDevotionNotes(int userId, const std::string& slot, const std::string& notes,
                            const std::wstring& bibleDataDir, std::string* outJson);

/** Set today's chapter for a slot and update the progress cursor. */
bool LifeBibleDevotionAssign(int userId, const std::string& slot, const std::string& book,
                             int chapter, const std::wstring& bibleDataDir, std::string* outJson);

/** Step prev/next for a slot (delta -1 or +1). */
bool LifeBibleDevotionStep(int userId, const std::string& slot, int delta,
                           const std::wstring& bibleDataDir, std::string* outJson);

/** Save or reset editable prayer text for a slot. */
bool LifeBibleDevotionPrayer(int userId, const std::string& slot, const std::string& text,
                             bool reset, const std::wstring& bibleDataDir, std::string* outJson);

std::string LifeBibleDevotionTodayJson(int userId, const std::wstring& bibleDataDir);

/**
 * Publish SQLite devotion SoT → behavior/bible_devotion.json for Focus FE reads
 * (calt-data.app) — no named-pipe round-trip for load.
 */
bool PublishBibleDevotionMirror(const std::wstring& behaviorDir, const std::wstring& bibleDataDir,
                                int userId = 1);
