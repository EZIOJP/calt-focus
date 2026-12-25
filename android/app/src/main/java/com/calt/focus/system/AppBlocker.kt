package com.calt.focus.system

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import com.calt.focus.data.FocusNow
import com.calt.focus.data.PlanBlock
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime

data class BlockerDecision(
    val blocked: Boolean,
    val mode: String = "free",
    val title: String = "",
    val until: String = "",
)

data class InstalledAppItem(
    val packageName: String,
    val label: String,
    val isCommonDistraction: Boolean,
)

object AppBlocker {
    private const val PREFS = "calt_app_blocker"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PROFILE_PREFIX = "profile_pkgs_"
    private const val KEY_LEGACY_PACKAGES = "blocked_packages"
    private const val KEY_PROFILE = "active_profile"
    private const val KEY_TITLE = "title"
    private const val KEY_UNTIL = "until"
    private const val KEY_SYNC_MS = "sync_ms"
    private const val KEY_BLOCKS = "offline_blocks"
    private const val KEY_DAY = "offline_day"

    val profileNames = listOf("focus", "bible", "bedtime", "strict", "free")

    fun profileLabel(profile: String): String = when (profile.lowercase()) {
        "focus" -> "Focus"
        "bible" -> "Bible"
        "bedtime" -> "Bedtime"
        "strict" -> "Strict"
        "free" -> "Free"
        else -> profile.replaceFirstChar { it.uppercase() }
    }

    val defaultSocialAndVideo = setOf(
        "com.instagram.android",
        "com.google.android.youtube",
        "com.reddit.frontpage",
        "com.twitter.android",
        "com.zhiliaoapp.musically",
        "com.snapchat.android",
        "com.facebook.katana",
        "com.netflix.mediaclient",
        "in.startv.hotstar",
        "com.amazon.avod.thirdpartyclient",
    )

    private val extraShoppingAndNews = setOf(
        "in.amazon.mShop.android.shopping",
        "com.flipkart.android",
        "in.swiggy.android",
        "com.application.zomato",
        "com.myntra.android",
    )

    private val neverBlockPackages = ScreenTimeTracker.neverBlockedPackages + setOf(
        "com.calt.focus",
        "com.android.settings",
        "com.android.systemui",
        "com.google.android.dialer",
        "com.android.dialer",
        "com.android.phone",
    )

    private fun defaultFor(profile: String): Set<String> = when (profile.lowercase()) {
        "focus" -> defaultSocialAndVideo
        "bible" -> defaultSocialAndVideo + extraShoppingAndNews
        "bedtime" -> defaultSocialAndVideo + extraShoppingAndNews
        "strict" -> defaultSocialAndVideo + extraShoppingAndNews
        "free" -> emptySet()
        else -> defaultSocialAndVideo
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ENABLED, false)

    fun setEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED, enabled).apply()
        reconcile(ctx)
        SharedRulesStore.touchBlocker(ctx)
    }

    fun blockedPackagesFor(ctx: Context, profile: String): Set<String> {
        val key = KEY_PROFILE_PREFIX + profile.lowercase()
        val p = prefs(ctx)
        val raw = p.getStringSet(key, null)
        if (raw != null) return raw
        if (profile.equals("focus", ignoreCase = true)) {
            val legacy = p.getStringSet(KEY_LEGACY_PACKAGES, null)
            if (legacy != null) return legacy
        }
        return defaultFor(profile)
    }

    fun setBlockedPackagesFor(ctx: Context, profile: String, pkgs: Set<String>) {
        val clean = pkgs.filterNot { it in neverBlockPackages }.toSet()
        prefs(ctx).edit().putStringSet(KEY_PROFILE_PREFIX + profile.lowercase(), clean).apply()
        SharedRulesStore.touchBlocker(ctx)
    }

    fun togglePackage(ctx: Context, profile: String, pkg: String): Set<String> {
        if (pkg in neverBlockPackages) return blockedPackagesFor(ctx, profile)
        val cur = blockedPackagesFor(ctx, profile).toMutableSet()
        if (!cur.add(pkg)) cur.remove(pkg)
        setBlockedPackagesFor(ctx, profile, cur)
        return cur
    }

    fun exportProfilesJson(ctx: Context): JSONObject {
        val profs = JSONObject()
        profileNames.forEach { name ->
            val arr = JSONArray()
            blockedPackagesFor(ctx, name).sorted().forEach { arr.put(it) }
            profs.put(name, arr)
        }
        return JSONObject()
            .put("enabled", isEnabled(ctx))
            .put("profiles", profs)
    }

    fun importProfilesJson(ctx: Context, root: JSONObject?) {
        if (root == null) return
        val profs = root.optJSONObject("profiles") ?: return
        var any = false
        profileNames.forEach { name ->
            val arr = profs.optJSONArray(name) ?: return@forEach
            val set = mutableSetOf<String>()
            for (i in 0 until arr.length()) {
                val p = arr.optString(i).trim()
                if (p.isNotBlank() && p !in neverBlockPackages) set += p
            }
            setBlockedPackagesFor(ctx, name, set)
            any = true
        }
        if (any && root.has("enabled") && !root.isNull("enabled")) {
            setEnabled(ctx, root.optBoolean("enabled", isEnabled(ctx)))
        }
    }

    fun updateFocusState(ctx: Context, focus: FocusNow?, blocks: List<PlanBlock>) {
        val ed = prefs(ctx).edit()
        if (focus != null) {
            val prof = focus.blockerProfile.ifBlank {
                when (focus.effective.lowercase()) {
                    "free", "open" -> "free"
                    "bible" -> "bible"
                    "bedtime" -> "bedtime"
                    else -> "focus"
                }
            }.lowercase()
            ed.putString(KEY_PROFILE, prof)
            ed.putString(KEY_TITLE, focus.blockTitle.orEmpty().ifBlank { focus.reason })
            ed.putString(KEY_UNTIL, focus.blockEndClock.orEmpty())
            ed.putLong(KEY_SYNC_MS, System.currentTimeMillis())
        }
        if (blocks.isNotEmpty()) {
            val arr = JSONArray()
            val today = LocalDate.now().toString()
            blocks.filter { it.date.isBlank() || it.date == today }.take(24).forEach { b ->
                arr.put(
                    JSONObject()
                        .put("title", b.title)
                        .put("start", b.startMinutes)
                        .put("end", b.endMinutes)
                        .put("tag", b.tag),
                )
            }
            ed.putString(KEY_BLOCKS, arr.toString())
            ed.putString(KEY_DAY, today)
            SharedRulesStore.touchPlanBlocks(ctx)
        }
        ed.apply()
    }

    fun exportOfflineBlocksJson(ctx: Context): JSONArray {
        if (prefs(ctx).getString(KEY_DAY, null) != LocalDate.now().toString()) return JSONArray()
        val raw = prefs(ctx).getString(KEY_BLOCKS, null) ?: return JSONArray()
        return runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
    }

    fun importOfflineBlocksJson(ctx: Context, arr: JSONArray) {
        prefs(ctx).edit().putString(KEY_BLOCKS, arr.toString())
            .putString(KEY_DAY, LocalDate.now().toString()).apply()
    }

    fun currentMode(ctx: Context): Triple<String, String, String> {
        val p = prefs(ctx)
        val syncMs = p.getLong(KEY_SYNC_MS, 0L)
        val ageMin = (System.currentTimeMillis() - syncMs) / 60_000L
        if (syncMs > 0L && ageMin in 0..20) {
            return Triple(
                p.getString(KEY_PROFILE, "free").orEmpty().ifBlank { "free" },
                p.getString(KEY_TITLE, "").orEmpty(),
                p.getString(KEY_UNTIL, "").orEmpty(),
            )
        }
        // Offline fallback: evaluate cached today's timetable blocks
        if (p.getString(KEY_DAY, null) != LocalDate.now().toString()) return Triple("free", "", "")
        val now = LocalTime.now()
        val nowMin = now.hour * 60 + now.minute
        val raw = p.getString(KEY_BLOCKS, null)
        if (!raw.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val s = o.optInt("start", -1)
                    val e = o.optInt("end", -1)
                    if (nowMin in s until e) {
                        val title = o.optString("title", "")
                        val tag = o.optString("tag", "").lowercase()
                        val low = "$title $tag".lowercase()
                        val allowGaming = SharedRulesStore.allowGamingBlocks(ctx)
                        val isGamingBlock = allowGaming &&
                            ("gaming" in low || "video game" in low || "game" in low || "play" in low)
                        val prof = when {
                            isGamingBlock || "lunch" in low || "free" in low || "break" in low || "relax" in low || "dinner" in low -> "free"
                            "bible" in low || "prayer" in low -> "bible"
                            "sleep" in low || "bed" in low -> "bedtime"
                            "strict" in low || "deep" in low || "exam" in low || "sprint" in low -> "strict"
                            else -> "focus"
                        }
                        val until = "%02d:%02d".format(e / 60, e % 60)
                        return Triple(prof, title, until)
                    }
                }
            }
        }
        return Triple("free", "", "")
    }

    fun evaluate(ctx: Context, packageName: String): BlockerDecision {
        if (!isEnabled(ctx)) return BlockerDecision(false)
        if (packageName.isBlank() || packageName in neverBlockPackages) return BlockerDecision(false)
        val (profile, title, until) = currentMode(ctx)
        val blockedSet = blockedPackagesFor(ctx, profile)
        val shouldBlock = profile != "free" && packageName in blockedSet
        return BlockerDecision(
            blocked = shouldBlock,
            mode = profile,
            title = title,
            until = until,
        )
    }

    val running = kotlinx.coroutines.flow.MutableStateFlow(false)

    fun ready(ctx: Context) = Settings.canDrawOverlays(ctx) && ScreenTimeTracker.hasUsagePermission(ctx)

    fun reconcile(ctx: Context) {
        val service = Intent(ctx, UsageBlockerService::class.java)
        if (!isEnabled(ctx) || !ready(ctx)) {
            ctx.stopService(service)
        } else if (!running.value) {
            // Background sync can update rules without permission to start a service.
            // MainActivity retries when the user returns.
            runCatching { ctx.startForegroundService(service) }
        }
    }

    fun setup(ctx: Context) {
        if (!ScreenTimeTracker.hasUsagePermission(ctx)) return ScreenTimeTracker.openUsageSettings(ctx)
        if (Settings.canDrawOverlays(ctx)) return reconcile(ctx)
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))
        runCatching { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { openAppInfo(ctx) }
    }

    fun openAppInfo(ctx: Context) {
        ctx.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    fun installedLaunchableApps(ctx: Context): List<InstalledAppItem> {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching {
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        }.getOrDefault(emptyList())
        return resolved
            .mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg in neverBlockPackages) return@mapNotNull null
                val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
                InstalledAppItem(pkg, label, pkg in defaultSocialAndVideo || pkg in extraShoppingAndNews)
            }
            .distinctBy { it.packageName }
            .sortedWith(compareByDescending<InstalledAppItem> { it.isCommonDistraction }.thenBy { it.label.lowercase() })
    }
}
