package com.calt.focus.capture

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/** One real spend, after folding together the bank SMS, payment-app and order notices for it. */
data class SpendItem(
    val id: String,
    val title: String,
    val amount: Double,
    val category: EventCategory,
    val atMillis: Long,
    val sources: List<IngestionSource>,
    val eventIds: List<String>,
    val detail: String,
    val excluded: Boolean = false,
) {
    val day: LocalDate
        get() = Instant.ofEpochMilli(atMillis).atZone(ZoneId.systemDefault()).toLocalDate()
}

object SpendLedger {
    private const val SAME_PAYMENT_MS = 15 * 60 * 1000L
    private const val ORDER_PAYMENT_MS = 45 * 60 * 1000L

    private fun sameAmount(a: Double, b: Double) = abs(a - b) < 0.51

    fun items(events: List<TimelineEvent>): List<SpendItem> {
        val paid = events.filter { (it.amountInr ?: 0.0) > 0 }.sortedBy { it.startTimeMillis }
        val out = mutableListOf<SpendItem>()

        // Payments (UPI / bank SMS): an SMS debit and the GPay/PhonePe notice for the same payment become one item.
        val isOrder: (TimelineEvent) -> Boolean = { it.metadata["brand"] != null || it.metadata["pnr"] != null }
        val payments = paid.filter { !isOrder(it) && it.source != IngestionSource.MANUAL }
        val groups = mutableListOf<MutableList<TimelineEvent>>()
        payments.forEach { p ->
            val g = groups.lastOrNull { grp ->
                grp.none { it.source == p.source } &&
                    grp.any { sameAmount(it.amountInr!!, p.amountInr!!) && abs(it.startTimeMillis - p.startTimeMillis) <= SAME_PAYMENT_MS }
            }
            if (g != null) g += p else groups += mutableListOf(p)
        }

        // Orders and tickets: counted through their payment when one matches, else on their own.
        val linked = mutableMapOf<Int, TimelineEvent>()
        paid.filter { isOrder(it) && it.source != IngestionSource.MANUAL }.forEach { o ->
            val gi = groups.indices.firstOrNull { i ->
                i !in linked && groups[i].any {
                    sameAmount(it.amountInr!!, o.amountInr!!) && abs(it.startTimeMillis - o.startTimeMillis) <= ORDER_PAYMENT_MS
                }
            }
            if (gi != null) {
                linked[gi] = o
            } else {
                out += SpendItem(
                    o.id, o.title, o.amountInr!!, o.category, o.startTimeMillis,
                    listOf(o.source), listOf(o.id),
                    o.metadata["items"]?.takeIf { it.isNotBlank() } ?: o.metadata["brand"] ?: o.category.label,
                    excluded = o.metadata["excluded"] == "true",
                )
            }
        }

        groups.forEachIndexed { i, grp ->
            val order = linked[i]
            val best = grp.firstOrNull { it.metadata["merchant"] != null && it.source == IngestionSource.NOTIFICATION }
                ?: grp.firstOrNull { it.metadata["merchant"] != null } ?: grp.first()
            val bank = grp.firstNotNullOfOrNull { it.metadata["bank"] }
            val via = grp.firstNotNullOfOrNull { it.metadata["via"] }
            val bestCat = order?.category
                ?: grp.firstOrNull { it.category != EventCategory.PAYMENT }?.category
                ?: best.category
            out += SpendItem(
                id = best.id,
                title = order?.title ?: best.title,
                amount = best.amountInr!!,
                category = bestCat,
                atMillis = grp.minOf { it.startTimeMillis },
                sources = (grp + listOfNotNull(order)).map { it.source }.distinct(),
                eventIds = (grp + listOfNotNull(order)).map { it.id },
                detail = order?.metadata?.get("items")?.takeIf { it.isNotBlank() }
                    ?: listOfNotNull(via, bank).joinToString(" · ").ifBlank { bestCat.label },
                excluded = (grp + listOfNotNull(order)).any { it.metadata["excluded"] == "true" },
            )
        }

        paid.filter { it.source == IngestionSource.MANUAL }.forEach { m ->
            out += SpendItem(
                m.id, m.title, m.amountInr!!, m.category, m.startTimeMillis,
                listOf(m.source), listOf(m.id), "Added by you",
                excluded = m.metadata["excluded"] == "true",
            )
        }
        return out.sortedByDescending { it.atMillis }
    }

    fun total(events: List<TimelineEvent>, from: LocalDate, to: LocalDate = LocalDate.now()): Double =
        items(events).filter { !it.excluded && !it.day.isBefore(from) && !it.day.isAfter(to) }.sumOf { it.amount }
}
