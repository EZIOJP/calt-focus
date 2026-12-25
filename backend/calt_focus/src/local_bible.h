#pragma once

#include <string>

/**
 * In-process Bible & Journal SoT handler inside calt_focus.
 * Uses the exact same SQLite DB (data/productivity/productivity.db) and
 * behavior mirrors (bible_devotion.json, softland_policy.json, day_loop.json)
 * as calt_enforcer — so Bible reading, devotion notes/prayers, and completion
 * keep working even when calt_enforcer is stopped.
 */

bool LocalBibleCanHandle(const std::string& op);

/** Execute a bible.* or journal.* command locally; returns full enforcer_cmd_result JSON. */
std::string LocalBibleHandleCommand(const std::string& op, const std::string& id,
                                    const std::string& reqJson);

/** Refresh today's bible_devotion.json / day_loop.json mirrors (safe on startup / midnight). */
void LocalBibleRefreshMirrors();
