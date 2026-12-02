package com.calt.focus.brain

import android.content.Context
import android.util.Log
import com.calt.focus.capture.BrainInbox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import kotlin.math.abs

/**
 * Accuracy test for the incoming-item brain. Runs a bundled labeled set (assets/brain_bench.json)
 * through the exact same prompt and parser the inbox uses.
 *
 * Sources: the public CC-BY-4.0 dataset Meowniece/tiny-aya-sms-extract-fire-data (hand-written challenge set
 * and unseen-template test set: Indian bank and UPI SMS in English, Hindi, Hinglish, with OTPs, promos, future
 * debits, bill dues, balance and money-request hard negatives), plus hand-written chat, email, and app cases.
 *
 * Expectations: SPEND = must say SPEND with the right amount. NOT_SPEND = must not say SPEND (a reminder or
 * ignore are both fine). REMINDER = must say REMINDER. IGNORE = must say IGNORE.
 */
object BrainBench {
    private const val TAG = "BrainBench"
    private const val ASSET = "brain_bench.json"

    private data class Case(
        val id: String,
        val source: String,
        val text: String,
        val expect: String,
        val amount: Double,
        val tag: String,
    )

    data class Report(val summary: String, val total: Int, val correct: Int)

    private fun load(ctx: Context): List<Case> {
        val raw = ctx.assets.open(ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
        val arr = JSONArray(raw)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Case(
                id = o.getString("id"),
                source = o.getString("source"),
                text = o.getString("text"),
                expect = o.getString("expect"),
                amount = o.optDouble("amount", 0.0),
                tag = o.optString("tag"),
            )
        }
    }

    private fun passed(c: Case, v: BrainInbox.Verdict): Boolean = when (c.expect) {
        "SPEND" -> v.kind == "SPEND" && v.amountInr != null &&
            abs(v.amountInr - c.amount) <= maxOf(1.0, c.amount * 0.01)
        "NOT_SPEND" -> v.kind != "SPEND"
        "REMINDER" -> v.kind == "REMINDER"
        "IGNORE" -> v.kind == "IGNORE"
        else -> false
    }

    /** Runs up to [limit] cases (spread across the whole set). [onProgress] gets "done/total". */
    suspend fun run(ctx: Context, limit: Int = Int.MAX_VALUE, onProgress: (String) -> Unit): Report =
        withContext(Dispatchers.IO) {
            val all = load(ctx)
            val cases = if (limit >= all.size) all else {
                val step = all.size.toDouble() / limit
                (0 until limit).map { all[(it * step).toInt()] }
            }

            var correct = 0
            var invalid = 0
            var totalMs = 0L
            val perExpect = linkedMapOf<String, IntArray>() // expect -> [correct, total]
            val misses = mutableListOf<String>()
            var falseSpend = 0
            var nonSpendCases = 0

            cases.forEachIndexed { i, c ->
                val t0 = System.currentTimeMillis()
                val reply = try {
                    CaltBrain.classify(ctx, BrainInbox.promptFor(c.source, c.text))
                } catch (e: Exception) {
                    Log.w(TAG, "model error on ${c.id}: ${e.message}")
                    return@withContext Report("Stopped at ${i + 1}/${cases.size}: model error ${e.message}", cases.size, correct)
                }
                totalMs += System.currentTimeMillis() - t0
                val v = BrainInbox.verdictOf(reply)
                if (v.kind == "INVALID") invalid++
                val ok = passed(c, v)
                if (ok) correct++
                val bucket = perExpect.getOrPut(c.expect) { IntArray(2) }
                bucket[1]++
                if (ok) bucket[0]++
                if (c.expect != "SPEND") {
                    nonSpendCases++
                    if (v.kind == "SPEND") falseSpend++
                }
                if (!ok) {
                    misses += "${c.id} [${c.tag}] want ${c.expect}${if (c.expect == "SPEND") " ₹${c.amount}" else ""} " +
                        "got ${v.kind}${v.amountInr?.let { " ₹$it" } ?: ""} | ${c.text.take(90)}"
                }
                Log.i(TAG, "${i + 1}/${cases.size} ${c.id} want=${c.expect} got=${v.kind} ok=$ok raw=${reply.replace('\n', ' ').take(80)}")
                if ((i + 1) % 3 == 0 || i + 1 == cases.size) onProgress("Testing ${i + 1}/${cases.size}…")
            }

            val n = cases.size
            val avgMs = if (n > 0) totalMs / n else 0L
            val summary = buildString {
                append("Accuracy $correct/$n (${correct * 100 / n.coerceAtLeast(1)}%). ")
                perExpect.forEach { (k, a) -> append("$k ${a[0]}/${a[1]}. ") }
                append("False SPEND $falseSpend/$nonSpendCases. ")
                append("Unreadable replies $invalid. ")
                append("Avg ${avgMs / 1000.0}s per item.")
            }
            Log.i(TAG, "RESULT $summary")
            misses.forEach { Log.i(TAG, "MISS $it") }
            Report(summary, n, correct)
        }
}
