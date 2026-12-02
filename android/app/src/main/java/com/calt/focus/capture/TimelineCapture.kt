package com.calt.focus.capture

import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.calt.focus.system.PersonalVault
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToLong

enum class EventCategory(val label: String) {
    PAYMENT("Other / UPI"),
    FOOD_ORDER("Food & Dining"),
    GROCERIES("Groceries"),
    SHOPPING("Shopping"),
    TRAIN_JOURNEY("Travel & Transit"),
    BILLS("Bills & Subs"),
    HEALTH("Health"),
    ENTERTAINMENT("Entertainment"),
}

enum class IngestionSource(val label: String) {
    NOTIFICATION("Notification"),
    SMS("SMS"),
    GMAIL("Gmail"),
    WEBHOOK("Webhook"),
    MANUAL("Manual"),
}

data class TimelineEvent(
    val id: String = UUID.randomUUID().toString(),
    val category: EventCategory,
    val title: String,
    val amountInr: Double? = null,
    val startTimeMillis: Long = System.currentTimeMillis(),
    val endTimeMillis: Long? = null,
    val source: IngestionSource = IngestionSource.NOTIFICATION,
    val metadata: Map<String, String> = emptyMap(),
) {
    fun clockLabel(): String =
        Instant.ofEpochMilli(startTimeMillis)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("dd MMM · HH:mm", Locale.US))

    fun dedupKey(): String {
        val window10Min = startTimeMillis / (10 * 60 * 1000L)
        val amt = ((amountInr ?: 0.0) * 100).roundToLong()
        val pnr = metadata["pnr"].orEmpty()
        val ref = metadata["ref"].orEmpty()
        return when {
            ref.isNotEmpty() -> "REF:$ref"
            pnr.isNotEmpty() -> "${category.name}:$pnr"
            else -> "${category.name}:${source.name}:$amt:$window10Min"
        }
    }
}

enum class OrderStatus(val key: String, val label: String, val rank: Int) {
    PLACED("placed", "Placed", 0),
    PREPARING("preparing", "Preparing", 1),
    ON_THE_WAY("on_the_way", "On the way", 2),
    DELIVERED("delivered", "Delivered", 3),
    CANCELLED("cancelled", "Cancelled", 3);

    val finished: Boolean get() = this == DELIVERED || this == CANCELLED

    companion object {
        fun of(key: String?): OrderStatus? = entries.firstOrNull { it.key == key }

        fun detect(text: String): OrderStatus? {
            val t = text.lowercase()
            return when {
                "cancel" in t -> CANCELLED
                "delivered" in t || "enjoy your meal" in t || "enjoy your food" in t -> DELIVERED
                listOf("on the way", "picked up", "out for delivery", "arriving", "reached your", "is nearby", "on its way")
                    .any { it in t } -> ON_THE_WAY
                listOf("preparing", "being prepared", "accepted", "is confirmed", "order confirmed")
                    .any { it in t } -> PREPARING
                listOf("order placed", "placed successfully", "order received", "thank you for ordering", "order has been placed")
                    .any { it in t } -> PLACED
                else -> null
            }
        }
    }
}

object EventCaptureParser {
    private val swiggyPackages = setOf("in.swiggy.android", "com.application.zomato")
    private val upiPackages = setOf(
        "com.google.android.apps.nbu.paisa.user",
        "com.phonepe.app",
        "net.one97.paytm",
        "in.org.npci.upiapp",
    )
    private val trainPackages = setOf(
        "cris.org.in.prs.ima",
        "com.ixigo.train.ixitrain",
        "com.confirmtkt.lite",
    )

    val allowedPackages: Set<String> = swiggyPackages + upiPackages + trainPackages

    private val amountRegex = Regex("""(?i)(?:rs\.?|inr|₹)\s*([\d,]+(?:\.\d{1,2})?)""")
    private val pnrRegex = Regex("""(?i)PNR[:\s-]*(\d{10})""")
    private val trainRegex = Regex("""(?i)Train[:\s#-]*(\d{5})""")
    private val paidToRegex = Regex("""(?i)(?:paid|sent|debited)\s+(?:to\s+|at\s+)?([A-Za-z0-9@._ -]{2,32})""")
    private val paidWords = Regex("""(?i)\b(paid|sent|debited|payment (?:of|to|successful|done|completed))\b""")
    /** "Payment of ₹250 to Blinkit successful" style wording. */
    private val payToRegex = Regex("""(?i)\bto\s+([A-Za-z0-9@._&' -]{2,32}?)(?=\s+(?:is\s+|was\s+)?successful|\s+on\b|\s+via\b|\s+ref\b|[.,;]|$)""")
    /** Money coming in, requests, reminders and promos are never spend. */
    private val upiNotPayment = Regex(
        """(?i)\b(received|credited|you got|requested|request|reminder|due|cashback|reward|scratch|offer|refund|reversed|failed|declined|pending|paid you|sent you|collect)\b""",
    )
    private val ticketWords = Regex("""(?i)\b(ticket|booked|booking|chart prepared|journey|boarding)\b""")

    fun parseNotification(
        packageName: String,
        title: String,
        text: String,
        postedAtMillis: Long = System.currentTimeMillis(),
    ): TimelineEvent? {
        val combined = "$title $text".trim()
        if (combined.isBlank()) return null

        val amount = amountRegex.find(combined)?.groupValues?.get(1)
            ?.replace(",", "")?.toDoubleOrNull()

        if (packageName !in allowedPackages) return null

        return when {
            packageName in swiggyPackages -> {
                val brand = if (packageName == "com.application.zomato") "Zomato" else "Swiggy"
                // Promos ("50% off tonight") carry no order status and are ignored.
                val status = OrderStatus.detect(combined) ?: return null
                TimelineEvent(
                    category = EventCategory.FOOD_ORDER,
                    title = "$brand order",
                    amountInr = amount.takeIf { status == OrderStatus.PLACED || status == OrderStatus.PREPARING },
                    startTimeMillis = postedAtMillis,
                    source = IngestionSource.NOTIFICATION,
                    metadata = buildMap {
                        put("app", packageName)
                        put("brand", brand)
                        put("status", status.key)
                        put("steps", "${status.key}@$postedAtMillis")
                        put("summary", text.take(120))
                    },
                )
            }

            packageName in trainPackages -> {
                val pnr = pnrRegex.find(combined)?.groupValues?.get(1).orEmpty()
                val trainNo = trainRegex.find(combined)?.groupValues?.get(1).orEmpty()
                if (pnr.isEmpty() && trainNo.isEmpty() && !ticketWords.containsMatchIn(combined)) return null
                TimelineEvent(
                    category = EventCategory.TRAIN_JOURNEY,
                    title = if (trainNo.isNotEmpty()) "Train $trainNo" else title.ifBlank { "Train Booking" },
                    amountInr = amount,
                    startTimeMillis = postedAtMillis,
                    source = IngestionSource.NOTIFICATION,
                    metadata = buildMap {
                        if (pnr.isNotEmpty()) put("pnr", pnr)
                        if (trainNo.isNotEmpty()) put("train", trainNo)
                        put("summary", text.take(120))
                    },
                )
            }

            packageName in upiPackages -> {
                if (amount == null || !paidWords.containsMatchIn(combined)) return null
                if (upiNotPayment.containsMatchIn(combined)) return null
                val merchant = (paidToRegex.find(combined)?.groupValues?.get(1)
                    ?: payToRegex.find(combined)?.groupValues?.get(1))
                    ?.trim()?.trimEnd('.', ',')?.trim().orEmpty()
                val cat = SpendCategorizer.classify("$merchant $combined", EventCategory.PAYMENT)
                TimelineEvent(
                    category = cat,
                    title = if (merchant.isNotEmpty()) "Paid $merchant" else title.ifBlank { "UPI Payment" },
                    amountInr = amount,
                    startTimeMillis = postedAtMillis,
                    source = IngestionSource.NOTIFICATION,
                    metadata = buildMap {
                        put("app", packageName)
                        if (merchant.isNotEmpty()) put("merchant", merchant)
                        put("summary", text.take(120))
                    },
                )
            }

            else -> null
        }
    }
}

object TimelineEventStore {
    private const val PREF = "calt_timeline_events"
    private const val KEY = "events_json"
    private const val SEALED = "events_sealed"
    private const val REMOVED = "removed_keys"

    fun hasNotificationListenerAccess(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners",
        ) ?: return false
        return enabled.contains(context.packageName)
    }

    fun openNotificationListenerSettings(context: Context) {
        val list = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            val component = android.content.ComponentName(context, CaltNotificationListener::class.java).flattenToString()
            val direct = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(direct) }.isSuccess) return
        }
        context.startActivity(list)
    }

    fun loadAll(context: Context): List<TimelineEvent> {
        val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val sealed = prefs.getString(SEALED, null)
        val raw = if (!sealed.isNullOrBlank()) {
            PersonalVault.open(sealed) ?: return emptyList()
        } else {
            prefs.getString(KEY, null) ?: return emptyList()
        }
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val metaObj = o.optJSONObject("metadata")
                val meta = buildMap {
                    metaObj?.keys()?.forEach { k -> put(k, metaObj.optString(k)) }
                }
                TimelineEvent(
                    id = o.optString("id", UUID.randomUUID().toString()),
                    category = runCatching { EventCategory.valueOf(o.optString("category")) }
                        .getOrDefault(EventCategory.PAYMENT),
                    title = o.optString("title", "Event"),
                    amountInr = if (o.has("amountInr") && !o.isNull("amountInr")) o.optDouble("amountInr") else null,
                    startTimeMillis = o.optLong("startTimeMillis", System.currentTimeMillis()),
                    endTimeMillis = if (o.has("endTimeMillis") && !o.isNull("endTimeMillis")) o.optLong("endTimeMillis") else null,
                    source = runCatching { IngestionSource.valueOf(o.optString("source")) }
                        .getOrDefault(IngestionSource.NOTIFICATION),
                    metadata = meta,
                )
            }.sortedByDescending { it.startTimeMillis }
        }.getOrDefault(emptyList())
    }

    /** Deduplicates by composite key (category + amount + 10-min window, or PNR) and merges metadata. */
    fun record(context: Context, event: TimelineEvent): List<TimelineEvent> = recordAll(context, listOf(event))

    @Synchronized
    fun recordAll(context: Context, events: List<TimelineEvent>): List<TimelineEvent> {
        val existing = loadAll(context).toMutableList()
        val removed = removedKeys(context)
        events.sortedBy { it.startTimeMillis }.forEach { event ->
            val key = event.dedupKey()
            if (key in removed) return@forEach
            if (event.metadata["brand"] != null && mergeOrderUpdate(existing, event)) return@forEach
            val idx = existing.indexOfFirst { it.dedupKey() == key }
            if (idx >= 0) {
                val old = existing[idx]
                existing[idx] = old.copy(
                    title = if (event.title.length >= old.title.length) event.title else old.title,
                    amountInr = event.amountInr ?: old.amountInr,
                    endTimeMillis = event.endTimeMillis ?: old.endTimeMillis,
                    metadata = old.metadata + event.metadata,
                )
            } else {
                existing.add(0, event)
            }
        }
        val trimmed = existing.sortedByDescending { it.startTimeMillis }.take(3000)
        saveAll(context, trimmed)
        return trimmed
    }

    /** Folds a status update into the open order from the same app (one card per order). */
    private fun mergeOrderUpdate(existing: MutableList<TimelineEvent>, update: TimelineEvent): Boolean {
        val brand = update.metadata["brand"] ?: return false
        val status = OrderStatus.of(update.metadata["status"]) ?: return false
        val ref = update.metadata["ref"].orEmpty()
        val sameBrand = existing.withIndex().filter { (_, it) ->
            it.category == update.category && it.metadata["brand"] == brand &&
                abs(update.startTimeMillis - it.startTimeMillis) <= ORDER_WINDOW_MS
        }
        // An order ID always wins; without one, only fold into an open order that has no ID of its own.
        val idx = sameBrand.firstOrNull { ref.isNotEmpty() && it.value.metadata["ref"] == ref }?.index
            ?: sameBrand.firstOrNull {
                (ref.isEmpty() || it.value.metadata["ref"].isNullOrEmpty()) &&
                    OrderStatus.of(it.value.metadata["status"])?.finished != true
            }?.index
            ?: return false
        val order = existing[idx]
        val current = OrderStatus.of(order.metadata["status"]) ?: OrderStatus.PLACED
        val steps = order.metadata["steps"].orEmpty()
        val newSteps = if (steps.split(';').any { it.startsWith("${status.key}@") }) steps
        else listOf(steps, "${status.key}@${update.startTimeMillis}").filter { it.isNotBlank() }.joinToString(";")
        val next = if (status.rank >= current.rank) status else current
        existing[idx] = order.copy(
            title = if (update.metadata["restaurant"] != null) update.title else order.title,
            amountInr = order.amountInr ?: update.amountInr,
            endTimeMillis = if (next.finished) update.startTimeMillis else order.endTimeMillis,
            metadata = order.metadata + mapOf(
                "status" to next.key,
                "steps" to newSteps,
                "summary" to (update.metadata["summary"] ?: order.metadata["summary"].orEmpty()),
            ) + listOfNotNull(
                update.metadata["items"]?.takeIf { it.isNotBlank() }?.let { "items" to it },
                update.metadata["restaurant"]?.takeIf { it.isNotBlank() }?.let { "restaurant" to it },
                update.metadata["subtotal"]?.takeIf { it.isNotBlank() }?.let { "subtotal" to it },
                update.metadata["delivery_fee"]?.takeIf { it.isNotBlank() }?.let { "delivery_fee" to it },
                update.metadata["tax"]?.takeIf { it.isNotBlank() }?.let { "tax" to it },
                update.metadata["discount"]?.takeIf { it.isNotBlank() }?.let { "discount" to it },
                ref.takeIf { it.isNotEmpty() }?.let { "ref" to it },
            ),
        )
        return true
    }

    private const val ORDER_WINDOW_MS = 4 * 60 * 60 * 1000L

    @Synchronized
    fun updateCategory(context: Context, ids: List<String>, category: EventCategory): List<TimelineEvent> {
        val idSet = ids.toSet()
        val updated = loadAll(context).map { ev ->
            if (ev.id in idSet) ev.copy(category = category) else ev
        }
        saveAll(context, updated)
        return updated
    }

    @Synchronized
    fun rename(context: Context, id: String, title: String, amountInr: Double?): List<TimelineEvent> {
        val clean = title.trim().take(80)
        val updated = loadAll(context).map { ev ->
            if (ev.id == id) {
                ev.copy(
                    title = clean.ifBlank { ev.title },
                    amountInr = amountInr?.takeIf { it >= 0.0 },
                    metadata = ev.metadata + ("edited" to "true"),
                )
            } else ev
        }
        saveAll(context, updated)
        return updated
    }

    @Synchronized
    fun setExcluded(context: Context, ids: List<String>, excluded: Boolean): List<TimelineEvent> {
        val idSet = ids.toSet()
        val updated = loadAll(context).map { ev ->
            if (ev.id in idSet) {
                val meta = ev.metadata.toMutableMap()
                if (excluded) meta["excluded"] = "true" else meta.remove("excluded")
                ev.copy(metadata = meta)
            } else ev
        }
        saveAll(context, updated)
        return updated
    }

    @Synchronized
    fun remove(context: Context, id: String): List<TimelineEvent> {
        val all = loadAll(context)
        all.firstOrNull { it.id == id && it.source != IngestionSource.MANUAL }?.let { gone ->
            val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val keys = (removedKeys(context) + gone.dedupKey()).toList().takeLast(500).toSet()
            prefs.edit().putStringSet(REMOVED, keys).apply()
        }
        val kept = all.filterNot { it.id == id }
        saveAll(context, kept)
        return kept
    }

    /** Keys of entries you deleted, so a later SMS rescan does not bring them back. */
    private fun removedKeys(context: Context): Set<String> =
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getStringSet(REMOVED, emptySet()).orEmpty()

    private fun saveAll(context: Context, events: List<TimelineEvent>) {
        val arr = JSONArray()
        events.forEach { e ->
            arr.put(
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
        val json = arr.toString()
        val edit = context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
        if (PersonalVault.isEnabled(context)) {
            val sealed = PersonalVault.seal(json) ?: return
            edit.putString(SEALED, sealed).remove(KEY)
        } else {
            edit.putString(KEY, json).remove(SEALED)
        }
        edit.apply()
    }

    fun reseal(context: Context) {
        saveAll(context, loadAll(context))
    }

    fun releaseToPlain(context: Context) {
        val events = loadAll(context)
        val arr = JSONArray()
        events.forEach { e ->
            arr.put(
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
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString(KEY, arr.toString())
            .remove(SEALED)
            .apply()
    }
}
