package com.calt.focus.capture

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Telephony
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Bank and UPI debit SMS → spend events. Only messages from business sender IDs
 * (e.g. "AX-HDFCBK") are looked at; personal numbers are skipped. Only the parsed
 * amount, merchant, bank and reference are kept, never the message text.
 */
object BankSms {
    private const val PREF = "calt_bank_sms"
    private const val KEY_LAST_SCAN = "last_scan_ms"

    private val businessSender = Regex("""^(?:[A-Z]{2}-)?[A-Z0-9]{5,9}(?:-[A-Z])?$""", RegexOption.IGNORE_CASE)
    private val amountRegexes = listOf(
        Regex("""(?i)(?:rs\.?|inr|₹)\s*([\d,]+(?:\.\d{1,2})?)"""),
        Regex("""(?i)debited\s+(?:by|for|with)\s+([\d,]+(?:\.\d{1,2})?)"""),
    )
    private val debitWords = Regex(
        """(?i)\b(debited|debit of|spent|paid|sent|withdrawn|withdrawal|purchase|txn of|transaction of|used at|dr\b)""",
    )
    private val skipWords = Regex(
        """(?i)(\botp\b|one time password|verification code|will be debited|to be debited|is due|due on|due date|""" +
            """requested|collect request|reminder|statement|min(?:imum)? amount due|refund|reversed|cashback|""" +
            """declined|failed|insufficient|pre-?approved|apply now|offer|congratulations|eligible|t&c)""",
    )
    private val merchantRegexes = listOf(
        Regex("""(?i)\b(?:trf to|transfer to|paid to|sent to|towards|to vpa|to)\s+([A-Za-z0-9@._&'* -]{2,40}?)(?=\s+(?:on|ref|refno|upi|avl|via|from|for|is|has|dated|at)\b|[.,;:(]|$)"""),
        Regex("""(?i)\b(?:at|@)\s+([A-Za-z0-9._&'* -]{2,40}?)(?=\s+(?:on|ref|txn|avl|via|for|is|dated)\b|[.,;:(]|$)"""),
        Regex("""(?i)\binfo[:\s-]+([A-Za-z0-9@/._ -]{2,40})"""),
        Regex("""(?i)[;,.]\s*([A-Za-z0-9@._&' -]{2,40}?)\s+credited\b"""),
    )
    private val refRegex = Regex("""(?i)(?:upi\s*ref(?:\s*no)?|ref(?:erence)?\s*(?:no|number|id)?|rrn|txn\s*id|utr|upi)[:\s.#-]*([0-9]{6,})""")
    private val cardRegex = Regex("""(?i)\bcard\b""")

    private val banks = mapOf(
        "HDFC" to "HDFC Bank", "SBI" to "SBI", "ICICI" to "ICICI Bank", "AXIS" to "Axis Bank",
        "KOTAK" to "Kotak", "YESB" to "Yes Bank", "PNB" to "PNB", "BOI" to "Bank of India",
        "BOB" to "Bank of Baroda", "CANB" to "Canara Bank", "IDFC" to "IDFC First", "INDB" to "Indian Bank",
        "UNION" to "Union Bank", "FEDB" to "Federal Bank", "AUBANK" to "AU Bank", "SCB" to "Standard Chartered",
        "PAYTM" to "Paytm", "AIRBNK" to "Airtel Payments", "JUPI" to "Jupiter", "FIMONY" to "Fi",
        "IDBI" to "IDBI", "CENTBK" to "Central Bank", "UCO" to "UCO Bank", "IOB" to "IOB",
        "AMEX" to "Amex", "ONECRD" to "OneCard", "SLICE" to "slice", "INDUS" to "IndusInd",
    )

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    private fun bankFor(sender: String): String {
        val code = sender.substringAfter('-').substringBefore('-').uppercase()
        return banks.entries.firstOrNull { code.contains(it.key) }?.value ?: code
    }

    fun parse(sender: String, body: String, atMillis: Long): TimelineEvent? {
        val from = sender.trim()
        if (!businessSender.matches(from) || from.count { it.isDigit() } > 6) return null
        val text = body.replace('\n', ' ')
        if (skipWords.containsMatchIn(text) || !debitWords.containsMatchIn(text)) return null
        val amount = amountRegexes.firstNotNullOfOrNull { r ->
            r.find(text)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull()
        }?.takeIf { it > 0 } ?: return null
        val merchant = merchantRegexes.firstNotNullOfOrNull { r ->
            r.find(text)?.groupValues?.get(1)?.trim()?.trim('-', '.', '*')?.takeIf { m ->
                m.length >= 2 && !m.matches(Regex("""(?i)(a/?c|ac|account|your|xx\w*|\d+)"""))
            }
        }.orEmpty()
        val bank = bankFor(from)
        val ref = refRegex.find(text)?.groupValues?.get(1).orEmpty()
        val via = when {
            cardRegex.containsMatchIn(text) -> "Card"
            text.contains("upi", true) || text.contains("vpa", true) -> "UPI"
            text.contains("atm", true) || text.contains("withdraw", true) -> "Cash"
            else -> "Bank"
        }
        val cat = SpendCategorizer.classify("$merchant $text", EventCategory.PAYMENT)
        return TimelineEvent(
            category = cat,
            title = if (merchant.isNotEmpty()) "Paid $merchant" else "$bank $via debit",
            amountInr = amount,
            startTimeMillis = atMillis,
            source = IngestionSource.SMS,
            metadata = buildMap {
                put("bank", bank)
                put("via", via)
                if (merchant.isNotEmpty()) put("merchant", merchant)
                if (ref.isNotEmpty()) put("ref", ref)
            },
        )
    }

    /** Reads the inbox since the last scan (first run: [days] back) and records debits. */
    fun backfill(context: Context, days: Int = 90): Int {
        if (!hasPermission(context)) return 0
        val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val floor = now - days * 24L * 60 * 60 * 1000
        val since = maxOf(floor, prefs.getLong(KEY_LAST_SCAN, 0L) - 24L * 60 * 60 * 1000)
        val found = mutableListOf<TimelineEvent>()
        val logged = mutableListOf<InputEntry>()
        runCatching {
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                "${Telephony.Sms.DATE} >= ?",
                arrayOf(since.toString()),
                "${Telephony.Sms.DATE} ASC",
            )?.use { c ->
                val iAddr = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val iBody = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val iDate = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
                while (c.moveToNext()) {
                    val sender = c.getString(iAddr).orEmpty()
                    val body = c.getString(iBody).orEmpty()
                    val date = c.getLong(iDate)
                    val ev = parse(sender, body, date)
                    if (ev != null) found += ev
                    logged += InputLog.entry(
                        channel = "SMS",
                        sender = sender,
                        text = body,
                        atMillis = date,
                        kinds = if (ev != null) listOf("SPEND") else emptyList(),
                        reason = InputLog.reasonFor(spend = if (ev != null) "Bank debit rule" else null, reminder = null),
                    )
                }
            }
        }
        if (found.isNotEmpty()) TimelineEventStore.recordAll(context, found)
        InputLog.recordAll(context, logged)
        prefs.edit().putLong(KEY_LAST_SCAN, now).apply()
        return found.size
    }

    fun lastScanMillis(context: Context): Long =
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getLong(KEY_LAST_SCAN, 0L)
}

class BankSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val grouped = parts.groupBy { it.displayOriginatingAddress.orEmpty() }
            .map { (sender, msgs) -> Triple(sender, msgs.joinToString("") { it.displayMessageBody.orEmpty() }, msgs.first().timestampMillis) }
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val logged = mutableListOf<InputEntry>()
                val events = mutableListOf<TimelineEvent>()
                grouped.forEach { (sender, body, ts) ->
                    val event = BankSms.parse(sender, body, ts)
                    if (event != null) events += event
                    val reminder = MessageReminders.inspectSms(app, sender, body, ts)
                    val kinds = buildList {
                        if (event != null) add("SPEND")
                        if (reminder != null) add(MessageReminders.kindOf(reminder))
                    }
                    logged += InputLog.entry(
                        channel = "SMS",
                        sender = sender,
                        text = body,
                        atMillis = ts,
                        kinds = kinds,
                        reason = InputLog.reasonFor(
                            spend = if (event != null) "Bank debit rule" else null,
                            reminder = if (reminder != null) "Reminder rule" else null,
                        ),
                    )
                }
                if (events.isNotEmpty()) {
                    TimelineEventStore.recordAll(app, events)
                    events.forEach { ReviewFeed.fromEvent(app, it, "SMS") }
                }
                InputLog.recordAll(app, logged)
            } finally {
                pending.finish()
            }
        }
    }
}
