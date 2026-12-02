package com.calt.focus.system

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

data class SharedBreakRules(
    val workMinutes: Int = 45,
    val breakMinutes: Int = 8,
    val maxIncubationsPerHour: Int = 1,
    val allowSnooze: Boolean = false,
    val earnBibleDone: Int = 15,
    val earnPlanConfirm: Int = 10,
    val earnDailyGoal: Int = 30,
    val dailyEarnCap: Int = 60,
    val updatedAtMs: Long = 0L,
)

data class SharedGamingRules(
    val planFirstRequired: Boolean = true,
    val preStudyGameCapMin: Int = 45,
    val allowGamingBlocks: Boolean = true,
    val date: String = LocalDate.now().toString(),
    val planConfirmedToday: Boolean = false,
    val preStudyGameUsedMin: Int = 0,
    val gameSessionActive: Boolean = false,
    val gameSessionUntil: String? = null,
    val updatedAtMs: Long = 0L,
)

data class RulesMergeOutcome(
    val mergedJson: JSONObject,
    val breakFromRemote: Boolean,
    val gamingFromRemote: Boolean,
    val blocksFromRemote: Boolean,
    val blockerFromRemote: Boolean,
)

/**
 * Stores and merges cross-device Break & Gaming rules synced via Google Drive
 * (`calt-focus-rules.enc` in appDataFolder) with the Windows CALT Focus enforcer.
 */
object SharedRulesStore {
    private const val PREF = "calt_shared_rules"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun loadBreak(ctx: Context): SharedBreakRules {
        val p = prefs(ctx)
        return SharedBreakRules(
            workMinutes = p.getInt("work_minutes", 45),
            breakMinutes = p.getInt("break_minutes", 8),
            maxIncubationsPerHour = p.getInt("max_incubations_per_hour", 1),
            allowSnooze = p.getBoolean("allow_snooze", false),
            earnBibleDone = p.getInt("earn_bible_done", 15),
            earnPlanConfirm = p.getInt("earn_plan_confirm", 10),
            earnDailyGoal = p.getInt("earn_daily_goal", 30),
            dailyEarnCap = p.getInt("daily_earn_cap", 60),
            updatedAtMs = p.getLong("break_updated_at_ms", 0L),
        )
    }

    fun saveBreak(ctx: Context, rules: SharedBreakRules, bumpTimestamp: Boolean = true) {
        val ts = if (bumpTimestamp) System.currentTimeMillis() else rules.updatedAtMs
        prefs(ctx).edit()
            .putInt("work_minutes", rules.workMinutes.coerceIn(10, 120))
            .putInt("break_minutes", rules.breakMinutes.coerceIn(2, 45))
            .putInt("max_incubations_per_hour", rules.maxIncubationsPerHour.coerceIn(1, 6))
            .putBoolean("allow_snooze", rules.allowSnooze)
            .putInt("earn_bible_done", rules.earnBibleDone.coerceIn(0, 60))
            .putInt("earn_plan_confirm", rules.earnPlanConfirm.coerceIn(0, 60))
            .putInt("earn_daily_goal", rules.earnDailyGoal.coerceIn(0, 120))
            .putInt("daily_earn_cap", rules.dailyEarnCap.coerceIn(0, 240))
            .putLong("break_updated_at_ms", ts)
            .apply()
    }

    fun loadGaming(ctx: Context): SharedGamingRules {
        val p = prefs(ctx)
        val today = LocalDate.now().toString()
        val savedDate = p.getString("gaming_date", today) ?: today
        val sameDay = savedDate == today
        val mainPrefs = ctx.getSharedPreferences("calt_focus_prefs", Context.MODE_PRIVATE)
        val localPlanConfirmed = mainPrefs.getBoolean("plan_confirmed", false)
        return SharedGamingRules(
            planFirstRequired = p.getBoolean("plan_first_required", true),
            preStudyGameCapMin = p.getInt("pre_study_game_cap_min", 45),
            allowGamingBlocks = p.getBoolean("allow_gaming_blocks", true),
            date = today,
            planConfirmedToday = (if (sameDay) p.getBoolean("plan_confirmed_today", false) else false) || localPlanConfirmed,
            preStudyGameUsedMin = if (sameDay) p.getInt("pre_study_game_used_min", 0) else 0,
            gameSessionActive = if (sameDay) p.getBoolean("game_session_active", false) else false,
            gameSessionUntil = if (sameDay) p.getString("game_session_until", null) else null,
            updatedAtMs = p.getLong("gaming_updated_at_ms", 0L),
        )
    }

    fun saveGaming(ctx: Context, rules: SharedGamingRules, bumpTimestamp: Boolean = true) {
        val ts = if (bumpTimestamp) System.currentTimeMillis() else rules.updatedAtMs
        prefs(ctx).edit()
            .putBoolean("plan_first_required", rules.planFirstRequired)
            .putInt("pre_study_game_cap_min", rules.preStudyGameCapMin.coerceIn(0, 90))
            .putBoolean("allow_gaming_blocks", rules.allowGamingBlocks)
            .putString("gaming_date", rules.date)
            .putBoolean("plan_confirmed_today", rules.planConfirmedToday)
            .putInt("pre_study_game_used_min", rules.preStudyGameUsedMin.coerceAtLeast(0))
            .putBoolean("game_session_active", rules.gameSessionActive)
            .putString("game_session_until", rules.gameSessionUntil)
            .putLong("gaming_updated_at_ms", ts)
            .apply()
    }

    fun allowGamingBlocks(ctx: Context): Boolean =
        prefs(ctx).getBoolean("allow_gaming_blocks", true)

    fun touchBlocker(ctx: Context) {
        prefs(ctx).edit().putLong("blocker_updated_at_ms", System.currentTimeMillis()).apply()
    }

    fun touchPlanBlocks(ctx: Context) {
        prefs(ctx).edit().putLong("plan_updated_at_ms", System.currentTimeMillis()).apply()
    }

    fun exportLocalEnvelope(ctx: Context): JSONObject {
        val br = loadBreak(ctx)
        val gr = loadGaming(ctx)
        val p = prefs(ctx)
        val today = LocalDate.now().toString()

        val brJson = JSONObject()
            .put("updated_at_ms", br.updatedAtMs)
            .put("work_minutes", br.workMinutes)
            .put("break_minutes", br.breakMinutes)
            .put("max_incubations_per_hour", br.maxIncubationsPerHour)
            .put("allow_snooze", br.allowSnooze)
            .put(
                "earn",
                JSONObject()
                    .put("bible_done", br.earnBibleDone)
                    .put("plan_confirm", br.earnPlanConfirm)
                    .put("daily_goal", br.earnDailyGoal),
            )
            .put("daily_earn_cap", br.dailyEarnCap)

        val grJson = JSONObject()
            .put("updated_at_ms", gr.updatedAtMs)
            .put("plan_first_required", gr.planFirstRequired)
            .put("pre_study_game_cap_min", gr.preStudyGameCapMin)
            .put("allow_gaming_blocks", gr.allowGamingBlocks)
            .put("date", gr.date)
            .put("plan_confirmed_today", gr.planConfirmedToday)
            .put("pre_study_game_used_min", gr.preStudyGameUsedMin)
            .put("game_session_active", gr.gameSessionActive)
            .put("game_session_until", gr.gameSessionUntil ?: JSONObject.NULL)

        val planJson = JSONObject()
            .put("updated_at_ms", p.getLong("plan_updated_at_ms", 0L))
            .put("date", today)
            .put("blocks", AppBlocker.exportOfflineBlocksJson(ctx))

        val blockerJson = AppBlocker.exportProfilesJson(ctx)
            .put("updated_at_ms", p.getLong("blocker_updated_at_ms", 0L))

        return JSONObject()
            .put("schema", 1)
            .put("updated_at_ms", System.currentTimeMillis())
            .put("updated_by", "android")
            .put("break_rules", brJson)
            .put("gaming_rules", grJson)
            .put("plan_blocks", planJson)
            .put("android_blocker", blockerJson)
    }

    fun mergeAndApply(ctx: Context, remote: JSONObject?): RulesMergeOutcome {
        val local = exportLocalEnvelope(ctx)
        if (remote == null) {
            return RulesMergeOutcome(local, false, false, false, false)
        }

        var breakFromRemote = false
        var gamingFromRemote = false
        var blocksFromRemote = false
        var blockerFromRemote = false

        // 1. break_rules: newer updated_at_ms wins
        val lBr = local.getJSONObject("break_rules")
        val rBr = remote.optJSONObject("break_rules")
        if (rBr != null && rBr.optLong("updated_at_ms", 0L) > lBr.optLong("updated_at_ms", 0L)) {
            val earn = rBr.optJSONObject("earn")
            saveBreak(
                ctx,
                SharedBreakRules(
                    workMinutes = rBr.optInt("work_minutes", 45),
                    breakMinutes = rBr.optInt("break_minutes", 8),
                    maxIncubationsPerHour = rBr.optInt("max_incubations_per_hour", 1),
                    allowSnooze = rBr.optBoolean("allow_snooze", false),
                    earnBibleDone = earn?.optInt("bible_done", 15) ?: 15,
                    earnPlanConfirm = earn?.optInt("plan_confirm", 10) ?: 10,
                    earnDailyGoal = earn?.optInt("daily_goal", 30) ?: 30,
                    dailyEarnCap = rBr.optInt("daily_earn_cap", 60),
                    updatedAtMs = rBr.optLong("updated_at_ms", System.currentTimeMillis()),
                ),
                bumpTimestamp = false,
            )
            local.put("break_rules", rBr)
            breakFromRemote = true
        }

        // 2. gaming_rules: newer policy wins; same-day usage takes max & plan_confirmed takes OR
        val lGr = local.getJSONObject("gaming_rules")
        val rGr = remote.optJSONObject("gaming_rules")
        if (rGr != null) {
            var cur = loadGaming(ctx)
            var dirty = false
            if (rGr.optLong("updated_at_ms", 0L) > lGr.optLong("updated_at_ms", 0L)) {
                cur = cur.copy(
                    planFirstRequired = rGr.optBoolean("plan_first_required", cur.planFirstRequired),
                    preStudyGameCapMin = rGr.optInt("pre_study_game_cap_min", cur.preStudyGameCapMin),
                    allowGamingBlocks = rGr.optBoolean("allow_gaming_blocks", cur.allowGamingBlocks),
                    updatedAtMs = rGr.optLong("updated_at_ms", cur.updatedAtMs),
                )
                dirty = true
            }
            if (rGr.optString("date", "") == cur.date) {
                val rPlan = rGr.optBoolean("plan_confirmed_today", false)
                val rUsed = rGr.optInt("pre_study_game_used_min", 0)
                val rActive = rGr.optBoolean("game_session_active", false)
                val rUntil = rGr.optString("game_session_until", "").ifBlank { null }
                if ((rPlan && !cur.planConfirmedToday) || rUsed > cur.preStudyGameUsedMin || rActive != cur.gameSessionActive) {
                    cur = cur.copy(
                        planConfirmedToday = cur.planConfirmedToday || rPlan,
                        preStudyGameUsedMin = maxOf(cur.preStudyGameUsedMin, rUsed),
                        gameSessionActive = rActive,
                        gameSessionUntil = rUntil,
                    )
                    dirty = true
                }
            }
            if (dirty) {
                saveGaming(ctx, cur, bumpTimestamp = false)
                gamingFromRemote = true
            }
        }

        // 3. plan_blocks: newer for today updates AppBlocker offline timetable
        val lPb = local.getJSONObject("plan_blocks")
        val rPb = remote.optJSONObject("plan_blocks")
        val today = LocalDate.now().toString()
        if (rPb != null &&
            rPb.optString("date", "") == today &&
            rPb.optLong("updated_at_ms", 0L) > lPb.optLong("updated_at_ms", 0L)
        ) {
            val arr = rPb.optJSONArray("blocks")
            if (arr != null && arr.length() > 0) {
                AppBlocker.importOfflineBlocksJson(ctx, arr)
                prefs(ctx).edit().putLong("plan_updated_at_ms", rPb.optLong("updated_at_ms", System.currentTimeMillis())).apply()
                blocksFromRemote = true
            }
        }

        // 4. android_blocker: restore if remote is newer
        val lAb = local.getJSONObject("android_blocker")
        val rAb = remote.optJSONObject("android_blocker")
        if (rAb != null && rAb.optLong("updated_at_ms", 0L) > lAb.optLong("updated_at_ms", 0L)) {
            AppBlocker.importProfilesJson(ctx, rAb)
            prefs(ctx).edit().putLong("blocker_updated_at_ms", rAb.optLong("updated_at_ms", System.currentTimeMillis())).apply()
            blockerFromRemote = true
        }

        val merged = exportLocalEnvelope(ctx)
        return RulesMergeOutcome(merged, breakFromRemote, gamingFromRemote, blocksFromRemote, blockerFromRemote)
    }
}
