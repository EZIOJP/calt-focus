#pragma once

#include <string>

/** Behavior-dir shadow_context.json (read-only for host). */
std::wstring ShadowContextPathW();

/** Daily rotated shadow_classifications-YYYY-MM-DD.jsonl under behavior dir. */
std::wstring ShadowLogPathWForToday();

/**
 * Read shadow_context.json with share-delete friendly open + short retries.
 * Returns JSON reply for the extension (includes document or error).
 */
std::string ShadowGetContextJson();

/**
 * Append one batch of row objects from a shadow_log message.
 * Expects msg to contain a top-level "rows":[ {...}, ... ] array.
 * Writes one JSON object per line (single append).
 */
std::string ShadowLogAppendJson(const std::string& msg);
