package com.calt.focus.capture

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs

data class SubscriptionItem(
    val id: String,
    val name: String,
    val amountInr: Double,
    val cycle: String = "monthly", // "monthly" | "quarterly" | "yearly"
    val billingDay: Int = 1,
    val active: Boolean = true,
    val autoDetected: Boolean = false,
    val lastChargedMs: Long = 0L,
) {
    fun monthlyInr(): Double = when (cycle.lowercase(Locale.US)) {
        "yearly" -> amountInr / 12.0
        "quarterly" -> amountInr / 3.0
        else -> amountInr
    }
}

data class TrackedPurchaseItem(
    val name: String,
    val count: Int,
    val totalInr: Double,
    val lastBoughtMs: Long,
    val lastMerchant: String,
)

object SubscriptionStore {
    private const val PREF = "calt_subscriptions"
    private const val KEY_ITEMS = "manual_subs_json"
    private const val KEY_DISMISSED = "dismissed_keys"

    private val knownSubPatterns = listOf(
        "netflix", "spotify", "youtube", "amazon prime", "prime video", "google one",
        "google play", "icloud", "apple.com", "apple services", "hotstar", "disney",
        "sonyliv", "zee5", "jio", "airtel", "act fibernet", "hathway", "bsnl",
        "chatgpt", "openai", "claude", "anthropic", "cursor", "github", "notion",
        "swiggy one", "zomato gold", "cult.fit", "cultfit", "gym", "autopay",
        "mandate", "subscription", "audible", "kindle", "linkedin", "microsoft 365",
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun loadManual(ctx: Context): List<SubscriptionItem> {
        val raw = prefs(ctx).getString(KEY_ITEMS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val name = o.optString("name").trim()
                if (name.isBlank()) return@mapNotNull null
                SubscriptionItem(
                    id = o.optString("id").ifBlank { "sub_$i" },
                    name = name,
                    amountInr = o.optDouble("amountInr", 0.0),
                    cycle = o.optString("cycle", "monthly"),
                    billingDay = o.optInt("billingDay", 1).coerceIn(1, 31),
                    active = o.optBoolean("active", true),
                    autoDetected = false,
                    lastChargedMs = o.optLong("lastChargedMs", 0L),
                )
            }
        }.getOrDefault(emptyList())
    }

    fun saveManual(ctx: Context, list: List<SubscriptionItem>) {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("name", s.name)
                    .put("amountInr", s.amountInr)
                    .put("cycle", s.cycle)
                    .put("billingDay", s.billingDay)
                    .put("active", s.active)
                    .put("lastChargedMs", s.lastChargedMs),
            )
        }
        prefs(ctx).edit().putString(KEY_ITEMS, arr.toString()).apply()
        com.calt.focus.system.SubReminderReceiver.scheduleAll(ctx, list)
    }

    fun addOrUpdate(ctx: Context, item: SubscriptionItem) {
        val cur = loadManual(ctx).filterNot { it.id == item.id }.toMutableList()
        cur.add(0, item.copy(autoDetected = false))
        saveManual(ctx, cur)
    }

    fun remove(ctx: Context, item: SubscriptionItem) {
        if (item.autoDetected) {
            val set = prefs(ctx).getStringSet(KEY_DISMISSED, emptySet()).orEmpty().toMutableSet()
            set.add(item.name.lowercase(Locale.US))
            prefs(ctx).edit().putStringSet(KEY_DISMISSED, set).apply()
        } else {
            saveManual(ctx, loadManual(ctx).filterNot { it.id == item.id })
        }
    }

    fun toggleActive(ctx: Context, item: SubscriptionItem) {
        if (item.autoDetected) {
            addOrUpdate(ctx, item.copy(id = "sub_${System.currentTimeMillis()}", active = !item.active, autoDetected = false))
        } else {
            val updated = loadManual(ctx).map { if (it.id == item.id) it.copy(active = !it.active) else it }
            saveManual(ctx, updated)
        }
    }

    /** Merges user-managed subscriptions with auto-detected recurring payments from spend history. */
    fun merged(ctx: Context, spendItems: List<SpendItem>): List<SubscriptionItem> {
        val manual = loadManual(ctx)
        val manualKeys = manual.map { it.name.lowercase(Locale.US) }.toSet()
        val dismissed = prefs(ctx).getStringSet(KEY_DISMISSED, emptySet()).orEmpty()

        val byMerchant = spendItems
            .filter { it.amount > 0 }
            .groupBy { it.title.trim().lowercase(Locale.US) }

        val detected = mutableListOf<SubscriptionItem>()
        byMerchant.forEach { (key, rows) ->
            if (key.isBlank() || key in manualKeys || key in dismissed) return@forEach
            val sorted = rows.sortedByDescending { it.atMillis }
            val latest = sorted.first()
            val isKnown = knownSubPatterns.any { it in key } ||
                latest.category == EventCategory.BILLS
            val isRecurring = if (sorted.size >= 2) {
                val gapDays = (sorted[0].atMillis - sorted[1].atMillis) / (24L * 3600 * 1000)
                val sameAmt = abs(sorted[0].amount - sorted[1].amount) <= (sorted[0].amount * 0.15 + 10.0)
                gapDays in 20L..40L && sameAmt
            } else {
                false
            }
            if (isKnown || isRecurring) {
                val day = java.time.Instant.ofEpochMilli(latest.atMillis)
                    .atZone(java.time.ZoneId.systemDefault()).dayOfMonth
                detected.add(
                    SubscriptionItem(
                        id = "auto_$key",
                        name = latest.title.trim(),
                        amountInr = latest.amount,
                        cycle = "monthly",
                        billingDay = day,
                        active = true,
                        autoDetected = true,
                        lastChargedMs = latest.atMillis,
                    ),
                )
            }
        }
        return (manual + detected.sortedByDescending { it.amountInr })
    }
}

data class ItemInsights(
    val topRepeatName: String = "",
    val topRepeatCount: Int = 0,
    val lateNightOrders: Int = 0,
    val lateNightInr: Double = 0.0,
)

object ItemLedger {
    private val qtyPrefix = Regex("""^(\d{1,2})\s*[xX×]\s+""")
    private val priceSuffix = Regex("""\s*[·—–-]\s*(?:₹|Rs\.?)\s*([\d,]+(?:\.\d{1,2})?)\s*$""")

    fun insights(orders: List<TimelineEvent>, items: List<TrackedPurchaseItem>): ItemInsights {
        val top = items.maxByOrNull { it.count }
        val zone = java.time.ZoneId.systemDefault()
        val late = orders.filter { o ->
            val hr = java.time.Instant.ofEpochMilli(o.startTimeMillis).atZone(zone).hour
            (o.category == EventCategory.FOOD_ORDER) && (hr >= 21 || hr < 4)
        }
        return ItemInsights(
            topRepeatName = if ((top?.count ?: 0) >= 2) top!!.name else "",
            topRepeatCount = top?.count ?: 0,
            lateNightOrders = late.size,
            lateNightInr = late.sumOf { it.amountInr ?: 0.0 },
        )
    }

    /** Aggregates every parsed line item across all orders (Gmail receipts & order notifications). */
    fun summarize(orders: List<TimelineEvent>): List<TrackedPurchaseItem> {
        data class Acc(
            var displayName: String,
            var count: Int = 0,
            var totalInr: Double = 0.0,
            var lastMs: Long = 0L,
            var lastMerchant: String = "",
        )
        val map = linkedMapOf<String, Acc>()
        orders.forEach { order ->
            val brand = order.metadata["brand"].orEmpty()
            val place = order.metadata["place"].orEmpty()
            val merchant = listOf(brand, place).filter { it.isNotBlank() }.joinToString(" · ")
                .ifBlank { order.title }
            val itemsList = order.metadata["items"].orEmpty()
                .split(';')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            itemsList.forEach { rawLine ->
                var qty = 1
                var price = 0.0
                var line = rawLine.trim()
                qtyPrefix.find(line)?.let { m ->
                    qty = m.groupValues[1].toIntOrNull()?.coerceAtLeast(1) ?: 1
                    line = line.removeRange(m.range).trim()
                }
                priceSuffix.find(line)?.let { m ->
                    price = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: 0.0
                    line = line.removeRange(m.range).trim()
                }
                if (line.length < 2) return@forEach
                val key = line.lowercase(Locale.US)
                val acc = map.getOrPut(key) { Acc(displayName = line) }
                acc.count += qty
                acc.totalInr += price
                if (order.startTimeMillis >= acc.lastMs) {
                    acc.lastMs = order.startTimeMillis
                    acc.lastMerchant = merchant
                }
            }
        }
        return map.values
            .map { TrackedPurchaseItem(it.displayName, it.count, it.totalInr, it.lastMs, it.lastMerchant) }
            .sortedWith(compareByDescending<TrackedPurchaseItem> { it.lastBoughtMs }.thenByDescending { it.count })
    }
}
