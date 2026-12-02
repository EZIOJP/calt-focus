package com.calt.focus.system

import android.content.Context
import android.util.Base64
import com.calt.focus.capture.EventCategory
import com.calt.focus.capture.IngestionSource
import com.calt.focus.capture.TimelineEvent
import com.calt.focus.capture.TimelineEventStore
import com.calt.focus.data.CaltHubClient
import com.calt.focus.data.HubConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypted backup of the phone's data, stored on the PC hub (no cloud account).
 *
 * The phone encrypts with the user's passphrase (PBKDF2-HMAC-SHA256 + AES-256-GCM, CALT-BK-1)
 * before anything leaves the device, then PUTs the envelope to the PC over Tailscale or Wi-Fi.
 * The PC keeps it under data/productivity/behavior/backup/ and decrypts it with its own copy of
 * the passphrase to refresh the Spend page and merge Break & Gaming rules.
 */
object DriveBackup {
    private const val FILE_NAME = "calt-focus-backup.enc"
    private const val FILE_RULES = "calt-focus-rules.enc"
    private const val PREF = "calt_drive_backup"
    private const val ITERATIONS = 120_000
    private const val MAGIC = "CALT-BK-1"
    private const val DAY_MS = 24L * 60 * 60 * 1000
    /** Backup window: spend/orders older than this stay on the phone only. */
    private const val EVENT_WINDOW_DAYS = 90L
    /** Backup window for location trail points. */
    private const val TRAIL_WINDOW_DAYS = 7L
    /** Hard cap on spend/order rows in one backup (keeps the envelope size bounded). */
    private const val MAX_EVENTS = 3000

    data class Result(val ok: Boolean, val message: String)

    /** Where the PC hub is reachable right now and the key to send. */
    data class Target(val base: String, val key: String)

    fun lastBackupMillis(ctx: Context): Long =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getLong("last_ms", 0L)

    fun lastBackupBytes(ctx: Context): Int =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getInt("last_bytes", 0)

    /**
     * First hub URL that answers right now: last good one, then Wi-Fi, then Tailscale.
     * Null when none answers or the key is hidden by a locked Personal Vault.
     * Blocking network call: run off the main thread.
     */
    fun target(config: HubConfig): Target? {
        val key = config.ingestKey.trim()
        if (key.isBlank()) return null
        val candidates = listOf(
            CaltHubClient.effectiveBase(config),
            config.localBaseUrl,
            config.baseUrl,
        ).map { it.trim().trimEnd('/') }.filter { it.isNotBlank() }.distinct()
        return candidates.firstOrNull { reachable(it, key) }?.let { Target(it, key) }
    }

    private fun reachable(base: String, key: String): Boolean = runCatching {
        val conn = (URL("$base/api/wearables/zepp/health").openConnection() as HttpURLConnection).apply {
            connectTimeout = 2500
            readTimeout = 3000
            setRequestProperty("X-CALT-Wearable-Key", key)
        }
        try {
            conn.responseCode in 200..299
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(false)

    private fun derive(passphrase: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, ITERATIONS, 256)
        val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(raw, "AES")
    }

    private fun gzip(text: String): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        return bos.toByteArray()
    }

    private fun gunzip(bytes: ByteArray): String =
        GZIPInputStream(ByteArrayInputStream(bytes)).bufferedReader(Charsets.UTF_8).use { it.readText() }

    private fun seal(passphrase: String, plainJson: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val key = derive(passphrase.toCharArray(), salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(gzip(plainJson))
        return JSONObject()
            .put("v", MAGIC)
            .put("s", Base64.encodeToString(salt, Base64.NO_WRAP))
            .put("i", Base64.encodeToString(iv, Base64.NO_WRAP))
            .put("c", Base64.encodeToString(ct, Base64.NO_WRAP))
            .toString()
    }

    private fun open(passphrase: String, envelope: String): String? = runCatching {
        val obj = JSONObject(envelope)
        if (obj.optString("v") != MAGIC) return null
        val salt = Base64.decode(obj.getString("s"), Base64.NO_WRAP)
        val iv = Base64.decode(obj.getString("i"), Base64.NO_WRAP)
        val ct = Base64.decode(obj.getString("c"), Base64.NO_WRAP)
        val key = derive(passphrase.toCharArray(), salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        gunzip(cipher.doFinal(ct))
    }.getOrNull()

    private fun collectSnapshot(ctx: Context): String {
        val root = JSONObject().put("created_at", System.currentTimeMillis())

        val nowMs = System.currentTimeMillis()
        val eventCutoff = nowMs - EVENT_WINDOW_DAYS * DAY_MS
        val trailCutoff = nowMs - TRAIL_WINDOW_DAYS * DAY_MS

        // 1. Spend & Orders: rolling window + row cap so the file stays a steady size.
        // Live totals reach the PC through the hub (/api/phone/day); this is the recovery copy.
        val events = TimelineEventStore.loadAll(ctx)
            .filter { it.startTimeMillis >= eventCutoff }
            .sortedByDescending { it.startTimeMillis }
            .take(MAX_EVENTS)
        val evArr = JSONArray()
        events.forEach { e ->
            evArr.put(
                JSONObject().apply {
                    put("id", e.id)
                    put("category", e.category.name)
                    put("title", e.title)
                    if (e.amountInr != null) put("amountInr", e.amountInr)
                    put("startTimeMillis", e.startTimeMillis)
                    if (e.endTimeMillis != null) put("endTimeMillis", e.endTimeMillis)
                    put("source", e.source.name)
                    put("metadata", JSONObject(e.metadata))
                }
            )
        }
        root.put("events", evArr)

        // 2. Main prefs: budget, journal, todos, hub_url
        val main = ctx.getSharedPreferences("calt_focus_prefs", Context.MODE_PRIVATE)
        val budgetObj = JSONObject().put("total", main.getFloat("budget_total_inr", 0f).toDouble())
        EventCategory.entries.forEach { c ->
            val v = main.getFloat("budget_cap_${c.name}", 0f).toDouble()
            if (v > 0) budgetObj.put(c.name, v)
        }
        root.put("budget", budgetObj)
        root.put("journal", main.getString("journal_text", "") ?: "")
        root.put("todos", main.getString("todos_json", "[]") ?: "[]")

        // 3. Bible reading pointers
        val bible = ctx.getSharedPreferences("calt_bible", Context.MODE_PRIVATE)
        root.put(
            "bible",
            JSONObject()
                .put("morning_book", bible.getInt("morning_book", 2))
                .put("morning_ch", bible.getInt("morning_ch", 4))
                .put("evening_ch", bible.getInt("evening_ch", 2))
                .put("font_sp", bible.getFloat("font_sp", 18f).toDouble()),
        )

        // 4. Location trail: keep only the last TRAIL_WINDOW_DAYS (older points are on-device only)
        DeviceBox.read(File(ctx.filesDir, "trail.box"))?.let { raw ->
            val trimmed = runCatching {
                val arr = JSONArray(raw)
                val kept = JSONArray()
                for (i in 0 until arr.length()) {
                    val p = arr.optJSONObject(i) ?: continue
                    if (p.optLong("t", 0L) >= trailCutoff) kept.put(p)
                }
                kept.toString()
            }.getOrDefault(raw)
            root.put("trail", trimmed)
        }

        return root.toString()
    }

    private fun applySnapshot(ctx: Context, plainJson: String): Int {
        val root = JSONObject(plainJson)
        var restoredEvents = 0

        // 1. Spend & Orders
        root.optJSONArray("events")?.let { arr ->
            val list = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val metaObj = o.optJSONObject("metadata")
                val meta = buildMap { metaObj?.keys()?.forEach { k -> put(k, metaObj.optString(k)) } }
                TimelineEvent(
                    id = o.optString("id"),
                    category = runCatching { EventCategory.valueOf(o.optString("category")) }.getOrDefault(EventCategory.PAYMENT),
                    title = o.optString("title", "Event"),
                    amountInr = if (o.has("amountInr") && !o.isNull("amountInr")) o.optDouble("amountInr") else null,
                    startTimeMillis = o.optLong("startTimeMillis"),
                    endTimeMillis = if (o.has("endTimeMillis") && !o.isNull("endTimeMillis")) o.optLong("endTimeMillis") else null,
                    source = runCatching { IngestionSource.valueOf(o.optString("source")) }.getOrDefault(IngestionSource.MANUAL),
                    metadata = meta,
                )
            }
            if (list.isNotEmpty()) {
                TimelineEventStore.recordAll(ctx, list)
                restoredEvents = list.size
            }
        }

        // 2. Budget, journal, todos
        val main = ctx.getSharedPreferences("calt_focus_prefs", Context.MODE_PRIVATE).edit()
        root.optJSONObject("budget")?.let { b ->
            main.putFloat("budget_total_inr", b.optDouble("total", 0.0).toFloat())
            EventCategory.entries.forEach { c ->
                main.putFloat("budget_cap_${c.name}", b.optDouble(c.name, 0.0).toFloat())
            }
        }
        if (root.has("journal")) main.putString("journal_text", root.optString("journal", ""))
        if (root.has("todos") && !PersonalVault.isEnabled(ctx)) {
            main.putString("todos_json", root.optString("todos", "[]"))
        }
        main.apply()

        // 3. Bible pointers
        root.optJSONObject("bible")?.let { b ->
            ctx.getSharedPreferences("calt_bible", Context.MODE_PRIVATE).edit()
                .putInt("morning_book", b.optInt("morning_book", 2))
                .putInt("morning_ch", b.optInt("morning_ch", 4))
                .putInt("evening_ch", b.optInt("evening_ch", 2))
                .putFloat("font_sp", b.optDouble("font_sp", 18.0).toFloat())
                .apply()
        }

        // 4. Location trail
        root.optString("trail", "").takeIf { it.isNotBlank() }?.let {
            DeviceBox.write(File(ctx.filesDir, "trail.box"), it)
        }
        return restoredEvents
    }

    /** One request to the PC hub's /api/backup/file. Returns (HTTP status, body bytes). */
    private fun hubCall(t: Target, method: String, name: String, body: ByteArray?): Pair<Int, ByteArray> {
        val url = URL("${t.base}/api/backup/file?name=${URLEncoder.encode(name, "UTF-8")}")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 8000
            readTimeout = 30000
            setRequestProperty("X-CALT-Wearable-Key", t.key)
            if (body != null) {
                doOutput = true
                setFixedLengthStreamingMode(body.size)
                setRequestProperty("Content-Type", "application/octet-stream")
            }
        }
        try {
            if (body != null) conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            return code to bytes
        } finally {
            conn.disconnect()
        }
    }

    /** Null when the PC has no such file yet (404). Other failures throw so the user sees them. */
    private fun hubGet(t: Target, name: String): ByteArray? {
        val (code, bytes) = hubCall(t, "GET", name, null)
        return when (code) {
            in 200..299 -> bytes
            404 -> null
            else -> throw IOException("PC hub answered $code")
        }
    }

    private fun hubPut(t: Target, name: String, payload: ByteArray) {
        val (code, _) = hubCall(t, "PUT", name, payload)
        if (code !in 200..299) throw IOException("PC hub answered $code")
    }

    fun syncRulesWithHub(ctx: Context, t: Target, passphrase: String): Result {
        if (passphrase.length < 6) return Result(false, "Use a passphrase of at least 6 characters.")
        return try {
            val remoteEnv = hubGet(t, FILE_RULES)?.toString(Charsets.UTF_8)
            val remoteObj = if (remoteEnv != null) {
                val plain = open(passphrase, remoteEnv)
                    ?: return Result(false, "Wrong passphrase for the shared rules on the PC.")
                JSONObject(plain)
            } else {
                null
            }
            val outcome = SharedRulesStore.mergeAndApply(ctx, remoteObj)
            val payload = seal(passphrase, outcome.mergedJson.toString()).toByteArray(Charsets.UTF_8)
            hubPut(t, FILE_RULES, payload)
            val pulled = buildList {
                if (outcome.breakFromRemote) add("break rules")
                if (outcome.gamingFromRemote) add("gaming rules")
                if (outcome.blocksFromRemote) add("timetable")
                if (outcome.blockerFromRemote) add("blocker profiles")
            }
            val detail = if (pulled.isEmpty()) "pushed to PC" else "updated ${pulled.joinToString(", ")} from PC"
            Result(true, "Break & gaming rules synced ($detail)")
        } catch (e: Exception) {
            Result(false, "Rules sync failed: ${e.message ?: "network error"}")
        }
    }

    fun backupToHub(ctx: Context, config: HubConfig, passphrase: String): Result {
        if (passphrase.length < 6) return Result(false, "Use a passphrase of at least 6 characters.")
        val t = target(config) ?: return Result(false, NO_TARGET)
        return try {
            val payload = seal(passphrase, collectSnapshot(ctx)).toByteArray(Charsets.UTF_8)
            hubPut(t, FILE_NAME, payload)
            ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putLong("last_ms", System.currentTimeMillis())
                .putInt("last_bytes", payload.size)
                .apply()
            val rulesRes = syncRulesWithHub(ctx, t, passphrase)
            val suffix = if (rulesRes.ok) " • ${rulesRes.message}" else ""
            Result(true, "Encrypted backup saved on PC (${(payload.size / 1024).coerceAtLeast(1)} KB)$suffix")
        } catch (e: Exception) {
            Result(false, "Backup to PC failed: ${e.message ?: "network error"}. Is the PC hub running and reachable?")
        }
    }

    fun restoreFromHub(ctx: Context, config: HubConfig, passphrase: String): Result {
        if (passphrase.length < 6) return Result(false, "Enter your backup passphrase.")
        val t = target(config) ?: return Result(false, NO_TARGET)
        return try {
            val rulesRes = syncRulesWithHub(ctx, t, passphrase)
            val envelope = hubGet(t, FILE_NAME)?.toString(Charsets.UTF_8)
            if (envelope == null) {
                return if (rulesRes.ok) {
                    Result(true, "No phone backup on PC yet, but ${rulesRes.message}")
                } else {
                    Result(false, "No backup found on the PC.")
                }
            }
            val plain = open(passphrase, envelope) ?: return Result(false, "Wrong passphrase or corrupted backup.")
            val n = applySnapshot(ctx, plain)
            val suffix = if (rulesRes.ok) " • ${rulesRes.message}" else ""
            Result(true, "Restored backup ($n spend/order events + budget, journal & trail)$suffix")
        } catch (e: Exception) {
            Result(false, "Restore failed: ${e.message ?: "network error"}")
        }
    }

    private const val NO_TARGET =
        "PC hub not reachable. Check Tailscale or Wi-Fi. Backup also needs the hub key, which Personal Vault hides."
}
