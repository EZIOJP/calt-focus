package com.calt.focus.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class HubBodyVitals(
    val hrLast: Int? = null,
    val restingHr: Int? = null,
    val hrvMs: Int? = null,
    val spo2Pct: Int? = null,
    val stressScore: Int? = null,
    val readinessScore: Int? = null,
    val paiScore: Int? = null,
    val sleepScore: Int? = null,
)

data class HubSyncResult(
    val reachable: Boolean,
    val statusMessage: String,
    val blocks: List<PlanBlock>,
    val todayLife: LifeDay?,
    val meals: List<NutriMeal>,
    val focusNow: FocusNow? = null,
    val pcBible: PcBible? = null,
    val screenSummary: ScreenSummary? = null,
    val combinedGoals: CombinedGoals? = null,
    val bodyVitals: HubBodyVitals? = null,
)

object CaltHubClient {
    private val clockFmt = DateTimeFormatter.ofPattern("HH:mm")

    /** Cap on spend rows per live push (~25 KB) so a busy month never bloats the hub POST. */
    private const val PHONE_PUSH_MAX_EVENTS = 150

    @Volatile
    private var activeBase: String? = null

    fun resetActiveBase() {
        activeBase = null
    }

    suspend fun syncScaleLog(config: HubConfig, readings: List<com.calt.focus.capture.WeightReading>): Boolean =
        withContext(Dispatchers.IO) {
            val endpoint = "${effectiveBase(config)}/api/health/scale"
            readings.chunked(100).all { batch ->
                val payload = JSONObject().put("readings", JSONArray(batch.map { it.toJson() }))
                postJsonResult(endpoint, config.ingestKey, payload)?.optBoolean("ok") == true
            }
        }

    /** Returns the last known reachable hub base URL (Local Wi-Fi or Tailscale), or primary baseUrl. */
    fun effectiveBase(config: HubConfig): String =
        activeBase
            ?: config.baseUrl.trim().trimEnd('/').takeIf { it.isNotBlank() }
            ?: config.localBaseUrl.trim().trimEnd('/')

    /** Probes Local Wi-Fi first (fast timeout, works without Tailscale), then falls back to Tailscale URL. */
    private fun resolveHealthyEndpoint(config: HubConfig): Pair<String, JSONObject>? {
        val candidates = listOfNotNull(
            config.localBaseUrl.trim().trimEnd('/').takeIf { it.isNotBlank() },
            config.baseUrl.trim().trimEnd('/').takeIf { it.isNotBlank() },
        ).distinct()
        for (url in candidates) {
            val fast = url == config.localBaseUrl.trim().trimEnd('/')
            val health = getJson(
                "$url/api/wearables/zepp/health",
                config.ingestKey,
                readMs = if (fast) 1500 else 3500,
                useCache = false,
            )
            if (health != null) {
                activeBase = url
                return url to health
            }
        }
        return null
    }

    suspend fun syncAll(config: HubConfig): HubSyncResult = withContext(Dispatchers.IO) {
        val resolved = resolveHealthyEndpoint(config)
        val base = resolved?.first ?: effectiveBase(config)
        val plansUrl = "$base/api/wearables/zepp/plans?horizon_hours=192&past_hours=36"
        val lifeUrl = "$base/api/life/daily/today"
        val nutriUrl = "$base/api/nutrition/today"
        val bibleUrl = "$base/api/focus/bible"
        val screenUrl = "$base/api/screen/summary?days=10"
        val goalsUrl = "$base/api/goals/today"
        val health = resolved?.second
        if (health == null) {
            val savedBlocks = parsePlans(readCache(plansUrl))
            val savedMeals = parseMeals(readCache(nutriUrl))
            val savedBible = parsePcBible(readCache(bibleUrl))
                ?.takeIf { it.day == LocalDate.now().toString() }
            return@withContext HubSyncResult(
                reachable = false,
                statusMessage = if (savedBlocks.isNotEmpty()) {
                    "Offline — showing the last synced plan"
                } else {
                    "Offline — sync with PC hub (Wi-Fi or Tailscale)"
                },
                blocks = savedBlocks,
                todayLife = parseLifeDay(readCache(lifeUrl)),
                meals = savedMeals,
                pcBible = savedBible,
                screenSummary = parseScreenSummary(readCache(screenUrl)),
                combinedGoals = parseCombinedGoals(readCache(goalsUrl)),
            )
        }

        val plansJson = getJson(plansUrl, config.ingestKey)
        val parsedBlocks = parsePlans(plansJson)

        val lifeJson = getJson(lifeUrl, config.ingestKey)
        val todayLife = parseLifeDay(lifeJson)
        val bodyVitals = parseBodyVitals(lifeJson)

        val nutriJson = getJson(nutriUrl, config.ingestKey)
        val meals = parseMeals(nutriJson)

        val focusNow = parseFocusNow(getJson("$base/api/focus/now", config.ingestKey, useCache = false))
        val pcBible = parsePcBible(getJson(bibleUrl, config.ingestKey))
        val screenSummary = parseScreenSummary(getJson(screenUrl, config.ingestKey))
        val combinedGoals = parseCombinedGoals(getJson(goalsUrl, config.ingestKey))

        val version = health.optString("version", "focus")
        val via = if (base == config.localBaseUrl.trim().trimEnd('/')) "Local Wi-Fi" else "Tailscale"
        HubSyncResult(
            reachable = true,
            statusMessage = "Connected via $via ($version)",
            blocks = parsedBlocks,
            todayLife = todayLife,
            meals = meals,
            focusNow = focusNow,
            pcBible = pcBible,
            screenSummary = screenSummary,
            combinedGoals = combinedGoals,
            bodyVitals = bodyVitals,
        )
    }

    suspend fun fetchFocusNow(config: HubConfig): FocusNow? = withContext(Dispatchers.IO) {
        val bases = listOf(config.baseUrl, config.localBaseUrl)
            .map { it.trim().trimEnd('/') }.filter { it.isNotEmpty() }.distinct()
        for (base in bases.sortedByDescending { it == activeBase }) {
            val snapshot = getJson("$base/api/focus/now", config.ingestKey, readMs = 2500, useCache = false)
            val focus = parseFocusNow(snapshot) ?: continue
            activeBase = base
            return@withContext focus
        }
        null
    }

    /** Marks a Bible slot on the PC. Returns null on success, else a short reason. */
    suspend fun markBibleOnPc(config: HubConfig, slot: String, done: Boolean): String? =
        withContext(Dispatchers.IO) {
            val res = postJsonResult(
                "${effectiveBase(config)}/api/focus/bible/done",
                config.ingestKey,
                JSONObject().put("slot", slot).put("done", done),
            ) ?: return@withContext "PC hub offline"
            if (res.optBoolean("ok", false)) null
            else res.optString("error", "PC refused").replace('_', ' ')
        }

    /** Sends today's phone totals so the PC Life view can show phone time and spend. */
    suspend fun pushPhoneDay(
        config: HubConfig,
        screenMinutes: Int,
        distractionMinutes: Int,
        unlocks: Int,
        topApps: List<Pair<String, Int>>,
        spendInr: Double,
        bible: Map<String, Boolean>,
        monthSpendInr: Double = 0.0,
        budgetTotalInr: Double = 0.0,
        spendByCategoryInr: Map<String, Double> = emptyMap(),
        /** Newest-first spend/order rows for the PC Spend page (capped; live over Tailscale/LAN). */
        recentEvents: List<com.calt.focus.capture.TimelineEvent> = emptyList(),
        /** null = do not send (e.g. Personal Vault is on). */
        todos: List<TodoItem>? = null,
        /** null = do not send (e.g. Personal Vault is on). */
        journal: String? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        val apps = JSONArray()
        topApps.take(8).forEach { (label, min) -> apps.put(JSONObject().put("label", label).put("minutes", min)) }
        val b = JSONObject()
        bible.forEach { (k, v) -> b.put(k, v) }
        val cats = JSONObject()
        spendByCategoryInr.entries.sortedByDescending { it.value }.take(12).forEach { (k, v) -> cats.put(k, v) }
        val evArr = JSONArray()
        recentEvents.take(PHONE_PUSH_MAX_EVENTS).forEach { e ->
            val amt = e.amountInr ?: return@forEach // spend/orders only; skip non-money rows
            if (amt <= 0.0) return@forEach
            evArr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("category", e.category.name)
                    .put("title", e.title.take(120))
                    .put("amount_inr", amt)
                    .put("start_ms", e.startTimeMillis)
                    .put("time", java.time.Instant.ofEpochMilli(e.startTimeMillis).toString())
                    .put("source", e.source.name),
            )
        }
        postJson(
            "${effectiveBase(config)}/api/phone/day",
            config.ingestKey,
            JSONObject()
                .apply {
                    put("recent_events", evArr)
                    if (todos != null) {
                        val t = JSONArray()
                        todos.take(60).forEach { x ->
                            t.put(JSONObject().put("id", x.id).put("title", x.title.take(200)).put("done", x.done))
                        }
                        put("todos", t)
                    }
                    if (journal != null) put("journal", journal.take(4000))
                }
                .put("date", LocalDate.now().toString())
                .put("screen_minutes", screenMinutes)
                .put("distraction_minutes", distractionMinutes)
                .put("unlocks", unlocks)
                .put("top_apps", apps)
                .put("spend_inr", spendInr)
                // Live month view for the PC Spend page (no Drive round-trip needed).
                .put("month_spend_inr", monthSpendInr)
                .put("budget_total_inr", budgetTotalInr)
                .put("spend_by_category_inr", cats)
                .put("bible", b),
        )
    }

    private fun parseScreenSummary(root: JSONObject?): ScreenSummary? {
        if (root == null || !root.optBoolean("ok", false)) return null
        val t = root.optJSONObject("today") ?: return null
        val pcAppsArr = t.optJSONArray("pc_top_apps")
        val pcApps = buildList {
            if (pcAppsArr != null) {
                for (i in 0 until pcAppsArr.length()) {
                    val o = pcAppsArr.optJSONObject(i) ?: continue
                    val lbl = o.optString("label", "")
                    val m = o.optInt("minutes", 0)
                    if (lbl.isNotBlank() && m > 0) add(PcAppUsage(lbl, m))
                }
            }
        }
        val histArr = root.optJSONArray("history")
        val hist = buildList {
            if (histArr != null) {
                for (i in 0 until histArr.length()) {
                    val o = histArr.optJSONObject(i) ?: continue
                    add(
                        ScreenDayPoint(
                            date = o.optString("date", ""),
                            pcHours = o.optDouble("pc_hours", 0.0).toFloat(),
                            phoneHours = o.optDouble("phone_hours", 0.0).toFloat(),
                        )
                    )
                }
            }
        }
        return ScreenSummary(
            pcMinutes = t.optInt("pc_minutes", 0),
            pcStudyMinutes = t.optInt("pc_study_minutes", 0),
            pcDistractionMinutes = t.optInt("pc_distraction_minutes", 0),
            phoneMinutes = t.optInt("phone_minutes", 0),
            phoneDistractionMinutes = t.optInt("phone_distraction_minutes", 0),
            combinedMinutes = t.optInt("combined_minutes", 0),
            pcTopApps = pcApps,
            history = hist,
        )
    }

    private fun parseCombinedGoals(root: JSONObject?): CombinedGoals? {
        if (root == null || !root.optBoolean("ok", false)) return null
        return CombinedGoals(
            score = root.optInt("score", 0),
            focusMinutes = root.optInt("focus_minutes", 0),
            focusGoalMinutes = root.optInt("focus_goal_minutes", 180),
            pcDistractionMinutes = root.optInt("pc_distraction_minutes", 0),
            phoneDistractionMinutes = root.optInt("phone_distraction_minutes", 0),
            combinedDistractionMinutes = root.optInt("combined_distraction_minutes", 0),
            distractionCapMinutes = root.optInt("distraction_cap_minutes", 90),
            distractionOver = root.optBoolean("distraction_over", false),
            combinedScreenMinutes = root.optInt("combined_screen_minutes", 0),
            screenCapMinutes = root.optInt("screen_cap_minutes", 480),
            bibleDone = root.optInt("bible_done", 0),
            bibleTotal = root.optInt("bible_total", 3),
        )
    }

    private fun localClock(iso: String?): String? {
        if (iso.isNullOrBlank()) return null
        return runCatching { Instant.parse(iso).atZone(ZoneId.systemDefault()).format(clockFmt) }.getOrNull()
    }

    private fun parseFocusNow(root: JSONObject?): FocusNow? {
        if (root == null || !root.optBoolean("ok", false)) return null
        val block = root.optJSONObject("block")
        val next = root.optJSONObject("next")
        val bible = root.optJSONObject("bible")
        return FocusNow(
            effective = root.optString("effective", "open"),
            reason = root.optString("reason", ""),
            blockTitle = block?.optString("title"),
            blockMode = block?.optString("mode"),
            blockEndClock = block?.let { localClock(it.optString("end_at")) ?: it.optString("end_clock") },
            nextTitle = next?.optString("title"),
            nextStartClock = next?.let { localClock(it.optString("start_at")) ?: it.optString("start_clock") },
            nextMode = next?.optString("mode"),
            planConfirmed = root.optBoolean("plan_confirmed", false),
            softlandOn = root.optBoolean("softland_enabled", false),
            bibleMorning = bible?.optBoolean("morning", false) ?: false,
            bibleAfternoon = bible?.optBoolean("afternoon", false) ?: false,
            bibleEvening = bible?.optBoolean("evening", false) ?: false,
            blockerProfile = root.optString("blocker_profile", ""),
            readingGoal = root.optJSONObject("reading_goal")?.let {
                ReadingGoal(
                    day = it.optString("day"),
                    minutes = it.optInt("minutes"),
                    targetMinutes = it.optInt("target_minutes"),
                    timerRunning = it.optLong("timer_started_at") > 0,
                    met = it.optBoolean("met"),
                )
            },
        )
    }

    suspend fun fetchBlockerProfiles(config: HubConfig): JSONObject? = withContext(Dispatchers.IO) {
        val base = effectiveBase(config)
        if (base.isBlank()) return@withContext null
        getJson("$base/api/blocker/profiles", config.ingestKey, useCache = false)
    }

    /** Asks the PC hub to open CALT Focus. Returns the hub's detail message, or null if unreachable. */
    suspend fun startPcDesktop(config: HubConfig): String? = withContext(Dispatchers.IO) {
        val base = effectiveBase(config)
        if (base.isBlank()) return@withContext null
        val res = postJsonResult("$base/api/pc/launch", config.ingestKey, JSONObject().put("action", "open_desktop"))
            ?: return@withContext null
        if (res.optBoolean("ok", false)) res.optString("detail", "Starting CALT Focus on the PC")
        else res.optString("detail", res.optString("error", "PC did not start CALT Focus"))
    }

    /** Sends a whitelisted PC control (lock, sleep, vol_up, vol_down, vol_mute, media_*). */
    suspend fun sendPcControl(config: HubConfig, action: String): String? = withContext(Dispatchers.IO) {
        val base = effectiveBase(config)
        if (base.isBlank()) return@withContext null
        val res = postJsonResult("$base/api/pc/control", config.ingestKey, JSONObject().put("action", action))
            ?: return@withContext null
        res.optString("detail", if (res.optBoolean("ok", false)) "Done" else res.optString("error", "PC control failed"))
    }

    /** Pulls text from the PC clipboard. Returns (text, errorMessage). */
    suspend fun pullPcClipboard(config: HubConfig): Pair<String?, String?> = withContext(Dispatchers.IO) {
        val base = effectiveBase(config)
        if (base.isBlank()) return@withContext null to "PC hub URL is not configured."
        val res = getJson("$base/api/pc/clipboard", config.ingestKey, useCache = false)
            ?: return@withContext null to "Could not reach PC hub. Check Tailscale."
        if (!res.optBoolean("ok", false)) return@withContext null to res.optString("detail", "Clipboard read failed")
        res.optString("text", "") to null
    }

    /** Pushes phone clipboard text to the PC clipboard. */
    suspend fun pushPcClipboard(config: HubConfig, text: String): String? = withContext(Dispatchers.IO) {
        val base = effectiveBase(config)
        if (base.isBlank()) return@withContext null
        val res = postJsonResult("$base/api/pc/clipboard", config.ingestKey, JSONObject().put("text", text))
            ?: return@withContext null
        res.optString("detail", if (res.optBoolean("ok", false)) "Sent to PC clipboard" else res.optString("error", "Failed"))
    }

    /** Pushes an image (JPEG/PNG bytes) to the PC's Windows clipboard so Ctrl+V pastes it. */
    suspend fun pushPcClipboardImage(
        config: HubConfig,
        imageBytes: ByteArray,
        mime: String = "image/jpeg",
    ): String? = withContext(Dispatchers.IO) {
        val base = effectiveBase(config)
        if (base.isBlank()) return@withContext null
        val b64 = android.util.Base64.encodeToString(imageBytes, android.util.Base64.NO_WRAP)
        val payload = JSONObject().put("image_b64", b64).put("mime", mime)
        val res = postJsonResult("$base/api/pc/clipboard/image", config.ingestKey, payload, readTimeoutMs = 20_000)
            ?: return@withContext null
        res.optString("detail", if (res.optBoolean("ok", false)) "Image copied to PC clipboard" else res.optString("error", "Failed"))
    }

    suspend fun pushBlockerProfiles(config: HubConfig, payload: JSONObject): Boolean = withContext(Dispatchers.IO) {
        val base = effectiveBase(config)
        if (base.isBlank()) return@withContext false
        postJson("$base/api/blocker/profiles", config.ingestKey, payload) != null
    }

    private fun parsePcBible(root: JSONObject?): PcBible? {
        if (root == null || !root.optBoolean("ok", false)) return null
        fun slot(name: String): PcBibleSlot? {
            val o = root.optJSONObject(name) ?: return null
            val book = o.optString("book", "")
            val ch = o.optInt("chapter", 0)
            if (book.isBlank() || ch <= 0) return null
            return PcBibleSlot(book, ch, o.optBoolean("done", false))
        }
        return PcBible(root.optString("day", ""), slot("morning"), slot("afternoon"), slot("evening"))
    }

    suspend fun searchFoods(config: HubConfig, query: String): List<FoodHit> = withContext(Dispatchers.IO) {
        val q = java.net.URLEncoder.encode(query.trim(), "UTF-8")
        val root = getJson("${effectiveBase(config)}/api/nutrition/foods/search?q=$q", config.ingestKey)
            ?: return@withContext emptyList()
        val arr = root.optJSONArray("results") ?: return@withContext emptyList()
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val per = o.optJSONObject("per_100g") ?: return@mapNotNull null
            FoodHit(
                id = o.optString("id", "f-$i"),
                name = o.optString("name", "Food"),
                defaultServingG = o.optDouble("default_serving_g", 100.0).toInt(),
                kcalPer100g = per.optDouble("kcal", 0.0).toFloat(),
                proteinPer100g = per.optDouble("protein_g", 0.0).toFloat(),
            )
        }
    }

    suspend fun deleteMeal(config: HubConfig, mealId: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val conn = (URL("${effectiveBase(config)}/api/nutrition/meals/$mealId").openConnection() as HttpURLConnection).apply {
                requestMethod = "DELETE"
                connectTimeout = 2500
                readTimeout = 3000
                setRequestProperty("X-CALT-Wearable-Key", config.ingestKey)
            }
            conn.responseCode in 200..299
        } catch (_: Exception) {
            false
        }
    }

    suspend fun postMeal(config: HubConfig, meal: NutriMeal): Boolean = withContext(Dispatchers.IO) {
        val base = effectiveBase(config)
        val payload = JSONObject().apply {
            put("meal_type", meal.mealType.lowercase())
            put("client", "calt_android")
            put("capture", "manual")
            put(
                "items",
                JSONArray().put(
                    JSONObject().apply {
                        put("food_name", meal.foodName)
                        put("weight_g", meal.grams)
                        put("kcal", meal.kcal)
                        put("protein_g", meal.proteinG)
                    }
                )
            )
        }
        postJson("$base/api/nutrition/meals", config.ingestKey, payload)
    }

    /** Set once at startup. Every successful GET is saved here so the app works offline. */
    @Volatile
    var cacheDir: java.io.File? = null

    /** Neural narration MP3 from the PC (same voice as desktop). Null when the PC is unreachable. */
    suspend fun fetchTtsAudio(config: HubConfig, text: String): ByteArray? = withContext(Dispatchers.IO) {
        val base = effectiveBase(config)
        if (base.isBlank() || text.isBlank()) return@withContext null
        try {
            val conn = (URL("$base/api/voice/tts").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 2500
                readTimeout = 25000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "audio/mpeg")
                setRequestProperty("X-CALT-Wearable-Key", config.ingestKey)
            }
            val payload = JSONObject()
                .put("text", text.take(1200))
                .put("voice", "en-US-AndrewMultilingualNeural")
                .put("rate", "+0%")
                .toString()
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) null
            else conn.inputStream.use { it.readBytes() }.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    private fun cacheFile(urlStr: String): java.io.File? {
        val dir = cacheDir ?: return null
        val u = runCatching { URL(urlStr) }.getOrNull()
        var key = if (u != null) u.path + "?" + (u.query ?: "") else urlStr
        // "today" payloads must not be replayed on a later day.
        if (key.contains("/today")) key += "#" + LocalDate.now()
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        val name = digest.joinToString("") { "%02x".format(it) }.take(32)
        return java.io.File(dir, "$name.json")
    }

    private fun writeCache(urlStr: String, body: String) {
        val f = cacheFile(urlStr) ?: return
        runCatching {
            f.parentFile?.mkdirs()
            val vault = com.calt.focus.system.PersonalVault
            val out = if (vault.isActive()) vault.seal(body) ?: return else body
            f.writeText(out)
        }
    }

    private fun readCache(urlStr: String): JSONObject? {
        val f = cacheFile(urlStr) ?: return null
        if (!f.exists()) return null
        return runCatching {
            val raw = f.readText()
            val plain = if (raw.trimStart().startsWith("{")) {
                raw
            } else {
                com.calt.focus.system.PersonalVault.open(raw) ?: return null
            }
            JSONObject(plain)
        }.getOrNull()
    }

    private fun getJson(urlStr: String, key: String, readMs: Int = 3000, useCache: Boolean = true): JSONObject? {
        val live = try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2500
                readTimeout = readMs
                setRequestProperty("X-CALT-Wearable-Key", key)
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode !in 200..299) {
                null
            } else {
                val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                val parsed = JSONObject(body)
                if (useCache) writeCache(urlStr, body)
                parsed
            }
        } catch (_: Exception) {
            null
        }
        return live ?: if (useCache) readCache(urlStr) else null
    }

    private fun postJsonResult(
        urlStr: String,
        key: String,
        payload: JSONObject,
        readTimeoutMs: Int = 5000,
    ): JSONObject? {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 3000
                readTimeout = readTimeoutMs
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("X-CALT-Wearable-Key", key)
            }
            OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            runCatching { JSONObject(text) }.getOrElse { JSONObject().put("ok", false).put("error", "HTTP ${conn.responseCode}") }
        } catch (_: Exception) {
            null
        }
    }

    private fun postJson(urlStr: String, key: String, payload: JSONObject): Boolean {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 2500
                readTimeout = 3000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("X-CALT-Wearable-Key", key)
            }
            OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
            conn.responseCode in 200..299
        } catch (_: Exception) {
            false
        }
    }

    suspend fun fetchTodos(config: HubConfig): List<TodoItem>? = withContext(Dispatchers.IO) {
        val root = getJson("${effectiveBase(config)}/api/assistant/todos", config.ingestKey, useCache = false)
            ?: return@withContext null
        val sealed = root.optString("sealed", "")
        val arr = if (sealed.isNotBlank()) {
            val plain = com.calt.focus.system.PersonalVault.open(sealed) ?: return@withContext null
            JSONArray(plain)
        } else {
            root.optJSONArray("items") ?: return@withContext emptyList()
        }
        return@withContext (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val title = o.optString("title", "").trim()
            if (title.isEmpty()) return@mapNotNull null
            TodoItem(
                id = o.optString("id", "todo-$i"),
                title = title,
                done = o.optBoolean("done", false),
                remindAtMillis = if (o.has("remindAtMillis") && !o.isNull("remindAtMillis")) {
                    o.optLong("remindAtMillis")
                } else {
                    null
                },
            )
        }
    }

    suspend fun pushTodos(config: HubConfig, items: List<TodoItem>): Boolean = withContext(Dispatchers.IO) {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("done", item.done)
                    if (item.remindAtMillis != null) put("remindAtMillis", item.remindAtMillis)
                }
            )
        }
        val payload = JSONObject()
        if (com.calt.focus.system.PersonalVault.isActive()) {
            val sealed = com.calt.focus.system.PersonalVault.seal(arr.toString()) ?: return@withContext false
            payload.put("sealed", sealed)
            payload.put("items", JSONArray())
        } else {
            payload.put("items", arr)
        }
        postJson(
            "${effectiveBase(config)}/api/assistant/todos",
            config.ingestKey,
            payload,
        )
    }

    suspend fun fetchNoteTree(config: HubConfig): List<NoteFile>? = withContext(Dispatchers.IO) {
        val root = getJson(
            "${effectiveBase(config)}/api/notes/tree",
            config.ingestKey,
            readMs = 8000,
        ) ?: return@withContext null
        val arr = root.optJSONArray("files") ?: return@withContext emptyList()
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val path = o.optString("path", "")
            if (path.isBlank()) return@mapNotNull null
            NoteFile(path = path, name = o.optString("name", path), ext = o.optString("ext", ""))
        }
    }

    fun isNoteCached(config: HubConfig, path: String): Boolean {
        val encoded = java.net.URLEncoder.encode(path, Charsets.UTF_8.name())
        val f = cacheFile("${effectiveBase(config)}/api/notes/file?path=$encoded")
        return f != null && f.exists() && f.length() > 16
    }

    suspend fun fetchNoteFile(config: HubConfig, path: String): JSONObject? = withContext(Dispatchers.IO) {
        val encoded = java.net.URLEncoder.encode(path, Charsets.UTF_8.name())
        getJson(
            "${effectiveBase(config)}/api/notes/file?path=$encoded",
            config.ingestKey,
            readMs = 20000,
        )
    }

    /**
     * Upload a phone-imported note into PC `data/notes/phone_imports/…`.
     * Returns the hub-relative path on success, else null.
     */
    suspend fun uploadNoteFile(
        config: HubConfig,
        hubPath: String,
        text: String? = null,
        base64: String? = null,
    ): String? = withContext(Dispatchers.IO) {
        val payload = JSONObject().put("path", hubPath)
        if (!base64.isNullOrBlank()) payload.put("base64", base64)
        else payload.put("text", text ?: "")
        val res = postJsonResult(
            "${effectiveBase(config)}/api/notes/file",
            config.ingestKey,
            payload,
            readTimeoutMs = 30_000,
        ) ?: return@withContext null
        if (!res.optBoolean("ok", false)) return@withContext null
        res.optString("path", hubPath).ifBlank { hubPath }
    }

    suspend fun fetchNoteDirs(config: HubConfig): List<String> = withContext(Dispatchers.IO) {
        val root = getJson(
            "${effectiveBase(config)}/api/notes/tree",
            config.ingestKey,
            readMs = 8000,
        ) ?: return@withContext emptyList()
        val arr = root.optJSONArray("dirs") ?: return@withContext emptyList()
        (0 until arr.length()).mapNotNull { i -> arr.optString(i, "").takeIf { it.isNotBlank() } }
    }

    suspend fun createNoteFolder(config: HubConfig, relPath: String): Boolean = withContext(Dispatchers.IO) {
        if (relPath.isBlank()) return@withContext false
        val res = postJsonResult(
            "${effectiveBase(config)}/api/notes/mkdir",
            config.ingestKey,
            JSONObject().put("path", relPath),
            readTimeoutMs = 10_000,
        )
        res?.optBoolean("ok", false) == true
    }

    suspend fun moveNoteItem(config: HubConfig, src: String, dst: String): Boolean = withContext(Dispatchers.IO) {
        if (src.isBlank() || dst.isBlank()) return@withContext false
        val res = postJsonResult(
            "${effectiveBase(config)}/api/notes/move",
            config.ingestKey,
            JSONObject().put("src", src).put("dst", dst),
            readTimeoutMs = 10_000,
        )
        res?.optBoolean("ok", false) == true
    }

    suspend fun deleteNoteFile(config: HubConfig, hubPath: String): Boolean = withContext(Dispatchers.IO) {
        if (hubPath.isBlank() || hubPath.startsWith("rules/")) return@withContext false
        try {
            val encoded = java.net.URLEncoder.encode(hubPath, Charsets.UTF_8.name())
            val conn = (URL("${effectiveBase(config)}/api/notes/file?path=$encoded").openConnection() as HttpURLConnection).apply {
                requestMethod = "DELETE"
                connectTimeout = 3000
                readTimeout = 8000
                setRequestProperty("X-CALT-Wearable-Key", config.ingestKey)
            }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val root = runCatching { JSONObject(text) }.getOrNull()
            root?.optBoolean("ok", false) == true
        } catch (_: Exception) {
            false
        }
    }

    private fun parsePlans(root: JSONObject?): List<PlanBlock> {
        val arr = root?.optJSONArray("plans") ?: return emptyList()
        val zone = ZoneId.systemDefault()
        val out = mutableListOf<PlanBlock>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val startIso = obj.optString("start_at", "")
            val endIso = obj.optString("end_at", "")
            val startZdt = runCatching { Instant.parse(startIso).atZone(zone) }.getOrNull() ?: continue
            val endZdt = runCatching { Instant.parse(endIso).atZone(zone) }.getOrNull()
                ?: startZdt.plusMinutes(45)
            val category = obj.optString("category", "focus")
            out.add(
                PlanBlock(
                    id = obj.optInt("id", i + 1),
                    title = obj.optString("title", "Focus block"),
                    category = category,
                    startClock = startZdt.format(clockFmt),
                    endClock = endZdt.format(clockFmt),
                    startMinutes = startZdt.hour * 60 + startZdt.minute,
                    endMinutes = endZdt.hour * 60 + endZdt.minute,
                    status = obj.optString("status", "scheduled"),
                    tag = tagForCategory(category),
                    date = startZdt.toLocalDate().toString(),
                )
            )
        }
        return out.sortedWith(compareBy({ it.date }, { it.startMinutes }))
    }

    private fun parseBodyVitals(obj: JSONObject?): HubBodyVitals? {
        if (obj == null) return null
        fun optPosInt(vararg keys: String): Int? =
            keys.firstNotNullOfOrNull { k -> obj.optInt(k, -1).takeIf { it > 0 } }
        val v = HubBodyVitals(
            hrLast = optPosInt("hr_last", "heart_rate", "hr"),
            restingHr = optPosInt("resting_hr", "rhr"),
            hrvMs = optPosInt("hrv", "hrv_ms", "rmssd"),
            spo2Pct = optPosInt("spo2", "spo2_pct"),
            stressScore = optPosInt("stress", "stress_score"),
            readinessScore = optPosInt("readiness", "readiness_score"),
            paiScore = optPosInt("pai", "pai_score"),
            sleepScore = optPosInt("sleep_score"),
        )
        return if (v == HubBodyVitals()) null else v
    }

    private fun parseLifeDay(obj: JSONObject?): LifeDay? {
        if (obj == null) return null
        val day = obj.optString("date", LocalDate.now().toString())
        return LifeDay(
            date = day,
            sleepHours = obj.optDouble("sleep_hours", 0.0).toFloat(),
            studyMinutes = obj.optInt("study_minutes", 0),
            steps = obj.optInt("steps", 0),
            screenHours = obj.optDouble("screen_time_hours", 0.0).toFloat(),
            mealsCount = obj.optInt("meals_healthy", 0),
            source = obj.optString("source", "calt_focus"),
        )
    }

    private fun parseMeals(root: JSONObject?): List<NutriMeal> {
        val arr = root?.optJSONArray("meals") ?: return emptyList()
        val out = mutableListOf<NutriMeal>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            out.add(
                NutriMeal(
                    id = obj.optString("meal_id", obj.optString("id", "m-$i")),
                    mealType = obj.optString("meal_type", "meal").replaceFirstChar { it.uppercase() },
                    foodName = obj.optString("food_item", obj.optString("name", "Meal")),
                    grams = obj.optDouble("weight_g", 100.0).toInt(),
                    kcal = obj.optDouble("total_kcal", obj.optDouble("kcal", 0.0)).toInt(),
                    proteinG = obj.optDouble("protein_g", 0.0).toFloat(),
                    loggedAt = obj.optString("local_clock", "Today"),
                )
            )
        }
        return out
    }

    private fun tagForCategory(category: String): String = when (category.lowercase()) {
        "study" -> "mechanisms"
        "food" -> "nutrition"
        "spiritual" -> "reflection"
        else -> "routine"
    }

    /** No dummy/default timetable blocks — real blocks come from the PC hub or device calendar. */
    fun fallbackTimetable(): List<PlanBlock> = emptyList()

    /** No dummy/default life history — real days come from Health Connect (Zepp) or PC hub. */
    fun fallbackLifeHistory(): List<LifeDay> = emptyList()

    val defaultNotes = listOf(
        StudyNoteCard(
            topic = "Chemistry",
            tag = "mechanisms",
            line = "A nucleophile gives an electron pair. An electrophile takes it.",
            question = "Which one donates the electron pair?",
            options = listOf("Electrophile", "Nucleophile", "Solvent"),
            correctIndex = 1,
        ),
        StudyNoteCard(
            topic = "Chemistry",
            tag = "mechanisms",
            line = "SN1 favors a stable carbocation. SN2 favors an open, uncrowded carbon.",
            question = "SN2 prefers which carbon?",
            options = listOf("Crowded tertiary", "Open primary", "Any carbon"),
            correctIndex = 1,
        ),
        StudyNoteCard(
            topic = "Polity",
            tag = "rights",
            line = "Article 14 guarantees equality before the law and equal protection of the laws.",
            question = "Article 14 protects?",
            options = listOf("Speech", "Equality", "Elections"),
            correctIndex = 1,
        ),
        StudyNoteCard(
            topic = "Calculus",
            tag = "limits",
            line = "A limit describes the value approached, not the value sitting on the point.",
            question = "A limit describes?",
            options = listOf("The approach", "Plug-in value only", "The area"),
            correctIndex = 0,
        ),
    )

    val quickFoods = listOf(
        QuickFood("Roti", 297, 9.0f),
        QuickFood("Rice", 130, 2.7f),
        QuickFood("Dal", 116, 7.5f),
        QuickFood("Boiled Egg", 155, 13.0f),
        QuickFood("Paneer", 265, 18.0f),
        QuickFood("Tea", 40, 1.0f),
    )
}
