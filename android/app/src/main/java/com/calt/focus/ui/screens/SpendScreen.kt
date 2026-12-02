package com.calt.focus.ui.screens

import android.Manifest
import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calt.focus.capture.EventCategory
import com.calt.focus.capture.GmailReceipts
import com.calt.focus.capture.ItemLedger
import com.calt.focus.capture.OrderStatus
import com.calt.focus.capture.SpendItem
import com.calt.focus.capture.SpendLedger
import com.calt.focus.capture.SubscriptionItem
import com.calt.focus.capture.SubscriptionStore
import com.calt.focus.capture.TimelineEvent
import com.calt.focus.data.MonthlyBudget
import com.calt.focus.ui.CaltUiState
import com.calt.focus.ui.theme.FocusLine
import com.calt.focus.ui.theme.FocusTeal
import com.calt.focus.ui.theme.InkBg
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.PaperNote
import com.calt.focus.ui.theme.SurfaceCard
import com.calt.focus.ui.theme.SurfaceElevated
import com.calt.focus.ui.theme.WarmSand
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class SpendTab(val label: String) {
    OVERVIEW("Overview"),
    HISTORY("History"),
    ORDERS("Orders"),
    SUBS("Subs"),
}

private val OverRed = Color(0xFFE05252)
private val clockFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
private val monthFmt = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)
private val shortDayFmt = DateTimeFormatter.ofPattern("d MMM", Locale.US)

private fun rupees(v: Double): String = "₹" + "%,.0f".format(Locale.US, v)

private fun clock(ms: Long): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(clockFmt)

private fun categoryDotColor(cat: EventCategory): Color = when (cat) {
    EventCategory.FOOD_ORDER -> Color(0xFFF59E0B)
    EventCategory.GROCERIES -> Color(0xFF34D399)
    EventCategory.SHOPPING -> Color(0xFFA78BFA)
    EventCategory.TRAIN_JOURNEY -> Color(0xFF38BDF8)
    EventCategory.BILLS -> Color(0xFFF87171)
    EventCategory.HEALTH -> Color(0xFFFB7185)
    EventCategory.ENTERTAINMENT -> Color(0xFFC084FC)
    EventCategory.PAYMENT -> LimeAccent
}

/** Turns a Google sign-in failure into a message the user can act on. */
private fun gmailSignInError(e: Throwable?, fallback: String?): String {
    val api = e as? com.google.android.gms.common.api.ApiException
    val code = api?.statusCode
    val detail = when (code) {
        10 -> "Google sign-in setup error (code 10). In Google Cloud, add an Android OAuth client for package com.calt.focus with SHA-1 3E:4D:11:9F:E6:7B:1C:4E:F4:36:51:E8:6C:7D:91:6D:71:E4:96:66, and enable the Gmail API."
        12501, 16 -> "Gmail sign-in was cancelled. Tap Connect again to retry."
        7 -> "No network while contacting Google. Check internet and retry."
        else -> fallback ?: e?.localizedMessage?.takeIf { it.isNotBlank() } ?: "Gmail sign-in failed."
    }
    val full = if (code != null && code != 12501 && code != 16) "$detail (status $code)" else detail
    android.util.Log.e("CaltGmail", "sign-in failed: code=$code msg=${e?.message} fallback=$fallback")
    return full
}

@Composable
fun SpendScreen(
    state: CaltUiState,
    contentPadding: PaddingValues,
    onOpenAccess: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onAdd: (String, Double, EventCategory) -> Unit,
    onRemove: (List<String>) -> Unit,
    onSmsResult: (Boolean) -> Unit,
    onGmailToken: (String?) -> Unit,
    onGmailFailure: (String) -> Unit,
    onClearUnmatched: () -> Unit,
    onSaveBudget: (MonthlyBudget) -> Unit,
    onRecategorize: (List<String>, EventCategory) -> Unit,
    onToggleExcluded: (List<String>, Boolean) -> Unit = { _, _ -> },
    onOpenRules: () -> Unit = {},
) {
    val events = state.timelineEvents
    val today = LocalDate.now()
    val ctx = LocalContext.current
    val activity = ctx as? Activity

    val smsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        onSmsResult(res[Manifest.permission.READ_SMS] == true)
    }
    val gmailLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val act = activity
        if (act == null) {
            onGmailFailure("Gmail: screen has no activity. Reopen the app and try again.")
            return@rememberLauncherForActivityResult
        }
        runCatching {
            Identity.getAuthorizationClient(act).getAuthorizationResultFromIntent(res.data).accessToken
        }.onSuccess { token ->
            if (token.isNullOrBlank()) onGmailFailure(gmailSignInError(null, "Google returned no access token."))
            else onGmailToken(token)
        }.onFailure { e -> onGmailFailure(gmailSignInError(e, null)) }
    }
    fun connectGmail() {
        val act = activity
        if (act == null) {
            onGmailFailure("Gmail: screen has no activity. Reopen the app and try again.")
            return
        }
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(GmailReceipts.SCOPE)))
            .build()
        Identity.getAuthorizationClient(act).authorize(request)
            .addOnSuccessListener { r ->
                val pending = r.pendingIntent
                if (r.hasResolution() && pending != null) {
                    gmailLauncher.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                } else {
                    val token = r.accessToken
                    if (token.isNullOrBlank()) onGmailFailure(gmailSignInError(null, "Google returned no access token."))
                    else onGmailToken(token)
                }
            }
            .addOnFailureListener { e -> onGmailFailure(gmailSignInError(e, null)) }
    }

    val summary = remember(events) {
        val paid = SpendLedger.items(events)
        val counted = paid.filterNot { it.excluded }
        val weekStart = today.minusDays(6)
        val monthStart = today.withDayOfMonth(1)
        val now = System.currentTimeMillis()
        val monthCounted = counted.filter { !it.day.isBefore(monthStart) }
        object {
            val allPaid = paid
            val todayTotal = counted.filter { it.day == today }.sumOf { it.amount }
            val weekTotal = counted.filter { !it.day.isBefore(weekStart) }.sumOf { it.amount }
            val monthTotal = monthCounted.sumOf { it.amount }
            val monthExcludedTotal = paid.filter { it.excluded && !it.day.isBefore(monthStart) }.sumOf { it.amount }
            val monthAvgPerDay = monthTotal / today.dayOfMonth.coerceAtLeast(1)
            val largestMonthSpend = monthCounted.maxByOrNull { it.amount }
            val byCategory = monthCounted
                .groupBy { it.category }
                .mapValues { (_, v) -> v.sumOf { it.amount } }
                .toList()
                .sortedByDescending { it.second }
            val last14 = (13 downTo 0).map { back ->
                val d = today.minusDays(back.toLong())
                d to counted.filter { it.day == d }.sumOf { it.amount }
            }
            val orders = events.filter {
                (it.category == EventCategory.FOOD_ORDER || it.category == EventCategory.SHOPPING) &&
                    it.metadata["brand"] != null
            }
            val liveOrders = orders.filter {
                OrderStatus.of(it.metadata["status"])?.finished != true &&
                    now - it.startTimeMillis < 4 * 60 * 60 * 1000L
            }
            val recentOrders = orders.filterNot { o -> liveOrders.any { it.id == o.id } }.take(30)
            val monthOrders = orders.filter {
                val d = Instant.ofEpochMilli(it.startTimeMillis).atZone(ZoneId.systemDefault()).toLocalDate()
                !d.isBefore(monthStart)
            }
            val monthOrdersTotal = monthOrders.sumOf { it.amountInr ?: 0.0 }
            val monthOrdersByBrand = monthOrders
                .groupBy { it.metadata["brand"] ?: "Other" }
                .mapValues { (_, list) -> list.size to list.sumOf { it.amountInr ?: 0.0 } }
                .toList()
                .sortedByDescending { it.second.second }
        }
    }

    var activeTab by remember { mutableStateOf(SpendTab.OVERVIEW) }
    var selectedChartDay by remember { mutableStateOf<LocalDate?>(null) }
    var historyQuery by remember { mutableStateOf("") }
    var historyCategory by remember { mutableStateOf<EventCategory?>(null) }
    var showExcludedOnly by remember { mutableStateOf(false) }
    var brandFilter by remember { mutableStateOf<String?>(null) }
    var itemQuery by remember { mutableStateOf("") }
    var showAddSpendDialog by remember { mutableStateOf(false) }
    var showBudgetDialog by remember { mutableStateOf(false) }
    var showSourcesDialog by remember { mutableStateOf(false) }
    var showAddSubDialog by remember { mutableStateOf(false) }
    var selectedOrder by remember { mutableStateOf<TimelineEvent?>(null) }
    var selectedSpend by remember { mutableStateOf<SpendItem?>(null) }
    var subsTick by remember { mutableStateOf(0) }

    val subscriptions = remember(events, subsTick) { SubscriptionStore.merged(ctx, summary.allPaid) }
    val activeSubs = remember(subscriptions) { subscriptions.filter { it.active } }
    val monthlySubsTotal = remember(activeSubs) { activeSubs.sumOf { it.monthlyInr() } }
    val trackedItems = remember(summary.liveOrders, summary.recentOrders) {
        ItemLedger.summarize(summary.liveOrders + summary.recentOrders)
    }
    val dayFmt = remember { DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()) }
    val budget = state.monthlyBudget
    val daysInMonth = today.lengthOfMonth()
    val daysLeft = (daysInMonth - today.dayOfMonth + 1).coerceAtLeast(1)

    val sourcesReadyCount = listOf(
        state.hasNotificationListenerAccess,
        state.hasSmsAccess,
        state.gmailEmail.isNotBlank(),
    ).count { it }
    val sourcesHaveWarning = !state.hasNotificationListenerAccess || !state.hasSmsAccess || state.gmailError.isNotBlank()

    if (showAddSpendDialog) {
        AddSpendDialog(
            onDismiss = { showAddSpendDialog = false },
            onSave = { title, amt, category ->
                onAdd(title, amt, category)
                showAddSpendDialog = false
            },
        )
    }

    if (showBudgetDialog) {
        BudgetDialog(
            current = budget,
            onDismiss = { showBudgetDialog = false },
            onSave = {
                onSaveBudget(it)
                showBudgetDialog = false
            },
        )
    }

    if (showSourcesDialog) {
        SourcesDialog(
            state = state,
            onDismiss = { showSourcesDialog = false },
            onOpenAccess = onOpenAccess,
            onOpenAppInfo = onOpenAppInfo,
            onRequestSms = {
                smsLauncher.launch(arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS))
            },
            onConnectGmail = { connectGmail() },
            onClearUnmatched = onClearUnmatched,
            onOpenRules = {
                showSourcesDialog = false
                onOpenRules()
            },
        )
    }

    selectedOrder?.let { order ->
        OrderDetailDialog(
            order = order,
            onDismiss = { selectedOrder = null },
            onDelete = {
                onRemove(listOf(order.id))
                selectedOrder = null
            },
        )
    }

    selectedSpend?.let { item ->
        SpendDetailDialog(
            item = item,
            onDismiss = { selectedSpend = null },
            onRecategorize = { newCat ->
                onRecategorize(item.eventIds, newCat)
                selectedSpend = null
            },
            onToggleExcluded = { ex ->
                onToggleExcluded(item.eventIds, ex)
                selectedSpend = null
            },
            onDelete = {
                onRemove(item.eventIds)
                selectedSpend = null
            },
        )
    }

    if (showAddSubDialog) {
        AddSubscriptionDialog(
            onDismiss = { showAddSubDialog = false },
            onSave = { sub ->
                SubscriptionStore.addOrUpdate(ctx, sub)
                subsTick++
                showAddSubDialog = false
            },
        )
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = contentPadding.calculateTopPadding()),
            contentPadding = PaddingValues(
                start = 14.dp,
                end = 14.dp,
                top = 2.dp,
                bottom = contentPadding.calculateBottomPadding() + 84.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Hero Dashboard Card
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                today.format(monthFmt).uppercase(Locale.US),
                                color = MutedText,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 1.1.sp,
                                modifier = Modifier.weight(1f),
                            )
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(SurfaceElevated)
                                    .clickable { showSourcesDialog = true }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                state.gmailError.isNotBlank() -> OverRed
                                                sourcesHaveWarning -> WarmSand
                                                else -> LimeAccent
                                            },
                                        ),
                                )
                                Text(
                                    "Sources $sourcesReadyCount/3",
                                    color = PaperNote,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                Icon(
                                    Icons.Default.Tune,
                                    contentDescription = "Manage sources",
                                    tint = MutedText,
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                rupees(summary.monthTotal),
                                color = PaperNote,
                                fontSize = 36.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                buildString {
                                    append("spent this month")
                                    if (summary.monthExcludedTotal > 0) {
                                        append(" · ${rupees(summary.monthExcludedTotal)} split/excluded")
                                    }
                                },
                                color = MutedText,
                                fontSize = 12.sp,
                            )
                        }

                        // Compact KPI strip: Today · 7 Days · Avg/Day
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(SurfaceElevated)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            KpiCell("Today", rupees(summary.todayTotal), PaperNote)
                            KpiCell("Last 7d", rupees(summary.weekTotal), LimeAccent)
                            KpiCell("Avg / day", rupees(summary.monthAvgPerDay), PaperNote)
                        }

                        // Integrated Budget Bar
                        if (budget.totalInr > 0) {
                            val ratio = (summary.monthTotal / budget.totalInr).toFloat()
                            val barColor = when {
                                ratio >= 1f -> OverRed
                                ratio >= 0.8f -> WarmSand
                                else -> LimeAccent
                            }
                            val remaining = budget.totalInr - summary.monthTotal
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "Budget · ${(ratio * 100).toInt()}% of ${rupees(budget.totalInr)}",
                                        color = PaperNote,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        "Edit",
                                        color = LimeAccent,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.clickable { showBudgetDialog = true },
                                    )
                                }
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(FocusLine),
                                ) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth(ratio.coerceIn(0.02f, 1f))
                                            .height(8.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(barColor),
                                    )
                                }
                                Text(
                                    if (remaining >= 0) {
                                        "${rupees(remaining)} left · ${rupees(remaining / daysLeft)}/day safe for $daysLeft days"
                                    } else {
                                        "Over budget by ${rupees(-remaining)} · $daysLeft days left"
                                    },
                                    color = if (remaining >= 0) MutedText else OverRed,
                                    fontSize = 11.sp,
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .border(1.dp, FocusLine, RoundedCornerShape(12.dp))
                                    .clickable { showBudgetDialog = true }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "Set a monthly budget to track daily safe spend",
                                    color = MutedText,
                                    fontSize = 12.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                Text("Set", color = LimeAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            // 2. Compact warning banner only when a source needs attention
            if (sourcesHaveWarning) {
                item {
                    val missing = buildList {
                        if (!state.hasNotificationListenerAccess) add("Notifications off")
                        if (!state.hasSmsAccess) add("SMS off")
                        if (state.gmailError.isNotBlank()) add("Gmail error")
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(SurfaceCard)
                            .border(
                                1.dp,
                                if (state.gmailError.isNotBlank()) OverRed.copy(alpha = 0.5f) else WarmSand.copy(alpha = 0.45f),
                                RoundedCornerShape(14.dp),
                            )
                            .clickable { showSourcesDialog = true }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                missing.joinToString(" · "),
                                color = if (state.gmailError.isNotBlank()) OverRed else WarmSand,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                "Tap to manage auto-tracking sources",
                                color = MutedText,
                                fontSize = 11.sp,
                            )
                        }
                        Text("Fix", color = LimeAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // 3. Segmented Tab Bar
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(SurfaceCard)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SpendTab.entries.forEach { tab ->
                        val selected = activeTab == tab
                        val badge = when (tab) {
                            SpendTab.ORDERS -> if (summary.liveOrders.isNotEmpty()) " (${summary.liveOrders.size})" else ""
                            SpendTab.SUBS -> if (activeSubs.isNotEmpty()) " (${activeSubs.size})" else ""
                            else -> ""
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) SurfaceElevated else Color.Transparent)
                                .clickable { activeTab = tab }
                                .padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                tab.label + badge,
                                color = if (selected) PaperNote else MutedText,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            // 4. Tab Content
            when (activeTab) {
                SpendTab.OVERVIEW -> {
                    // Live order alert banner if an order is currently in transit
                    if (summary.liveOrders.isNotEmpty()) {
                        item {
                            val first = summary.liveOrders.first()
                            val brand = first.metadata["brand"] ?: first.title
                            val st = OrderStatus.of(first.metadata["status"])?.label ?: "Active"
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(SurfaceCard)
                                    .border(1.dp, LimeAccent.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                                    .clickable { activeTab = SpendTab.ORDERS }
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(LimeAccent))
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "Live order · $brand",
                                        color = PaperNote,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        "$st${if (summary.liveOrders.size > 1) " (+${summary.liveOrders.size - 1} more)" else ""}",
                                        color = LimeAccent,
                                        fontSize = 11.sp,
                                    )
                                }
                                Text("Track →", color = LimeAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    // Interactive 14-day Trend Chart
                    item {
                        DailyTrendCard(
                            last14 = summary.last14,
                            today = today,
                            selectedDay = selectedChartDay,
                            onSelectDay = { d -> selectedChartDay = if (selectedChartDay == d) null else d },
                        )
                    }

                    // Category Breakdown Card
                    item {
                        CategoryBreakdownCard(
                            byCategory = summary.byCategory,
                            monthTotal = summary.monthTotal,
                            caps = budget.categoryCaps,
                            onSelectCategory = { cat ->
                                historyCategory = cat
                                showExcludedOnly = false
                                activeTab = SpendTab.HISTORY
                            },
                        )
                    }

                    // Quick Monthly Snapshot 2x2 Grid
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                StatTile(
                                    label = "LARGEST SPEND",
                                    value = summary.largestMonthSpend?.let { rupees(it.amount) } ?: "—",
                                    sub = summary.largestMonthSpend?.title ?: "No spends this month",
                                    modifier = Modifier.weight(1f),
                                    onClick = { summary.largestMonthSpend?.let { selectedSpend = it } },
                                )
                                StatTile(
                                    label = "ORDERS THIS MONTH",
                                    value = "${summary.monthOrders.size}",
                                    sub = if (summary.monthOrdersTotal > 0) rupees(summary.monthOrdersTotal) else "Swiggy, Zomato, Amazon...",
                                    modifier = Modifier.weight(1f),
                                    onClick = { activeTab = SpendTab.ORDERS },
                                )
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                StatTile(
                                    label = "SUBSCRIPTIONS",
                                    value = if (monthlySubsTotal > 0) "${rupees(monthlySubsTotal)}/mo" else "${activeSubs.size}",
                                    sub = if (monthlySubsTotal > 0) "${activeSubs.size} active · ${rupees(monthlySubsTotal * 12)}/yr" else "Tap to add recurring bills",
                                    modifier = Modifier.weight(1f),
                                    onClick = { activeTab = SpendTab.SUBS },
                                )
                                StatTile(
                                    label = "ALL TRANSACTIONS",
                                    value = "${summary.allPaid.size}",
                                    sub = "Tap to search & filter",
                                    modifier = Modifier.weight(1f),
                                    onClick = { activeTab = SpendTab.HISTORY },
                                )
                            }
                        }
                    }
                }

                SpendTab.HISTORY -> {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = historyQuery,
                                onValueChange = { historyQuery = it },
                                placeholder = { Text("Search merchant, bank, or note…", fontSize = 13.sp) },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                FilterChip(
                                    selected = historyCategory == null && !showExcludedOnly,
                                    onClick = {
                                        historyCategory = null
                                        showExcludedOnly = false
                                    },
                                    label = { Text("All", fontSize = 12.sp) },
                                )
                                if (summary.allPaid.any { it.excluded }) {
                                    FilterChip(
                                        selected = showExcludedOnly,
                                        onClick = {
                                            showExcludedOnly = !showExcludedOnly
                                            if (showExcludedOnly) historyCategory = null
                                        },
                                        label = { Text("Excluded", fontSize = 12.sp) },
                                    )
                                }
                                EventCategory.entries.forEach { c ->
                                    FilterChip(
                                        selected = historyCategory == c,
                                        onClick = {
                                            historyCategory = if (historyCategory == c) null else c
                                            showExcludedOnly = false
                                        },
                                        label = { Text(c.label, fontSize = 12.sp) },
                                    )
                                }
                            }
                        }
                    }

                    val q = historyQuery.trim().lowercase(Locale.US)
                    val filtered = summary.allPaid.filter { item ->
                        (historyCategory == null || item.category == historyCategory) &&
                            (!showExcludedOnly || item.excluded) &&
                            (q.isEmpty() ||
                                item.title.lowercase(Locale.US).contains(q) ||
                                item.detail.lowercase(Locale.US).contains(q) ||
                                item.category.label.lowercase(Locale.US).contains(q))
                    }
                    val grouped = filtered.groupBy { it.day }.toSortedMap(compareByDescending { it })

                    if (grouped.isEmpty()) {
                        item {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        if (summary.allPaid.isEmpty()) "No spends captured yet" else "No matching transactions",
                                        color = PaperNote,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        if (summary.allPaid.isEmpty()) {
                                            "Bank SMS, UPI notifications, and Gmail receipts land here automatically, or tap + to add cash."
                                        } else {
                                            "Try clearing your search or category filter."
                                        },
                                        color = MutedText,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        }
                    } else {
                        grouped.forEach { (day, list) ->
                            item(key = "h-$day") {
                                val dayTotal = list.filterNot { it.excluded }.sumOf { it.amount }
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp, start = 2.dp, end = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        if (day == today) "Today" else day.format(dayFmt),
                                        color = PaperNote,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(rupees(dayTotal), color = MutedText, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                            items(list, key = { it.id }) { item ->
                                SpendHistoryRow(
                                    item = item,
                                    onClick = { selectedSpend = item },
                                )
                            }
                        }
                    }
                }

                SpendTab.ORDERS -> {
                    val allOrders = summary.liveOrders + summary.recentOrders
                    if (allOrders.isEmpty()) {
                        item {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("No orders captured yet", color = PaperNote, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "Live Swiggy & Zomato order notifications track delivery status in real time. " +
                                            "Linking Gmail also pulls itemized order receipts from Swiggy, Zomato, Amazon, and Flipkart.",
                                        color = MutedText,
                                        fontSize = 12.sp,
                                    )
                                    OutlinedButton(
                                        onClick = { showSourcesDialog = true },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text("Check Notification & Gmail sources")
                                    }
                                }
                            }
                        }
                    } else {
                        item {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            "Orders (${allOrders.size})",
                                            color = PaperNote,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text("Tap for items & bill", color = MutedText, fontSize = 11.sp)
                                    }
                                    if (summary.monthOrdersByBrand.isNotEmpty()) {
                                        Row(
                                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            FilterChip(
                                                selected = brandFilter == null,
                                                onClick = { brandFilter = null },
                                                label = { Text("All (${allOrders.size})", fontSize = 12.sp) },
                                            )
                                            summary.monthOrdersByBrand.forEach { (brand, pair) ->
                                                val (cnt, tot) = pair
                                                FilterChip(
                                                    selected = brandFilter == brand,
                                                    onClick = { brandFilter = if (brandFilter == brand) null else brand },
                                                    label = { Text("$brand · $cnt · ${rupees(tot)}", fontSize = 12.sp) },
                                                )
                                            }
                                        }
                                    }
                                    val filteredLive = summary.liveOrders.filter { brandFilter == null || it.metadata["brand"] == brandFilter }
                                    val filteredRecent = summary.recentOrders.filter { brandFilter == null || it.metadata["brand"] == brandFilter }
                                    if (filteredLive.isNotEmpty()) {
                                        Text("ON THE WAY", color = LimeAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                        filteredLive.forEach { order ->
                                            OrderRow(order, live = true, onClick = { selectedOrder = order })
                                        }
                                    }
                                    if (filteredRecent.isNotEmpty()) {
                                        Text("RECENT", color = MutedText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                        filteredRecent.forEach { order ->
                                            OrderRow(order, live = false, onClick = { selectedOrder = order })
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Tracked items inside Orders tab (since items come from order receipts)
                    if (trackedItems.isNotEmpty()) {
                        item {
                            val insights = remember(summary.liveOrders, summary.recentOrders, trackedItems) {
                                ItemLedger.insights(summary.liveOrders + summary.recentOrders, trackedItems)
                            }
                            val q = itemQuery.trim().lowercase(Locale.US)
                            val shown = trackedItems.filter {
                                q.isEmpty() || it.name.lowercase(Locale.US).contains(q) || it.lastMerchant.lowercase(Locale.US).contains(q)
                            }
                            Card(
                                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Items bought (${trackedItems.size})", color = PaperNote, fontWeight = FontWeight.SemiBold)
                                    if (insights.topRepeatName.isNotBlank() || insights.lateNightOrders > 0) {
                                        val parts = buildList {
                                            if (insights.topRepeatName.isNotBlank()) add("Most repeated: ${insights.topRepeatName} (×${insights.topRepeatCount})")
                                            if (insights.lateNightOrders > 0) add("Late-night (9PM+): ${insights.lateNightOrders}× (${rupees(insights.lateNightInr)})")
                                        }
                                        Text(parts.joinToString(" · "), color = WarmSand, fontSize = 11.sp)
                                    }
                                    OutlinedTextField(
                                        value = itemQuery,
                                        onValueChange = { itemQuery = it },
                                        placeholder = { Text("Search items (milk, biryani, cable…)", fontSize = 13.sp) },
                                        singleLine = true,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    shown.take(20).forEach { itRow ->
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(SurfaceElevated)
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(itRow.name, color = PaperNote, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                                val whenStr = Instant.ofEpochMilli(itRow.lastBoughtMs)
                                                    .atZone(ZoneId.systemDefault())
                                                    .format(shortDayFmt)
                                                Text(
                                                    "${itRow.lastMerchant} · last $whenStr",
                                                    color = MutedText,
                                                    fontSize = 11.sp,
                                                )
                                            }
                                            Column(horizontalAlignment = Alignment.End) {
                                                Text("×${itRow.count}", color = LimeAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                                if (itRow.totalInr > 0) {
                                                    Text(rupees(itRow.totalInr), color = MutedText, fontSize = 11.sp)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                SpendTab.SUBS -> {
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("Subscriptions (${activeSubs.size})", color = PaperNote, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            if (monthlySubsTotal > 0) "${rupees(monthlySubsTotal)}/mo · ${rupees(monthlySubsTotal * 12)}/yr"
                                            else "Auto-detects recurring bills & UPI autopay, or add your own",
                                            color = if (monthlySubsTotal > 0) LimeAccent else MutedText,
                                            fontSize = 12.sp,
                                        )
                                    }
                                    Button(onClick = { showAddSubDialog = true }) {
                                        Text("+ Add", fontSize = 12.sp)
                                    }
                                }
                                if (subscriptions.isEmpty()) {
                                    Text(
                                        "No recurring bills found yet. Add Spotify, Jio, Netflix, or anything monthly to get 2-day renewal reminders.",
                                        color = MutedText,
                                        fontSize = 12.sp,
                                    )
                                } else {
                                    subscriptions.forEach { sub ->
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(SurfaceElevated)
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    sub.name + if (sub.autoDetected) " · auto" else "",
                                                    color = if (sub.active) PaperNote else MutedText,
                                                    fontWeight = FontWeight.Medium,
                                                    fontSize = 13.sp,
                                                )
                                                Text(
                                                    "${rupees(sub.amountInr)} / ${sub.cycle} · day ${sub.billingDay}",
                                                    color = MutedText,
                                                    fontSize = 11.sp,
                                                )
                                            }
                                            Text(
                                                if (sub.active) "Active" else "Paused",
                                                color = if (sub.active) LimeAccent else MutedText,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(SurfaceCard)
                                                    .clickable {
                                                        SubscriptionStore.toggleActive(ctx, sub)
                                                        subsTick++
                                                    }
                                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                            )
                                            Text(
                                                "×",
                                                color = MutedText,
                                                fontSize = 16.sp,
                                                modifier = Modifier
                                                    .clickable {
                                                        SubscriptionStore.remove(ctx, sub)
                                                        subsTick++
                                                    }
                                                    .padding(horizontal = 4.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Floating Action Button to add cash / manual spend cleanly
        FloatingActionButton(
            onClick = { showAddSpendDialog = true },
            containerColor = LimeAccent,
            contentColor = InkBg,
            shape = CircleShape,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = contentPadding.calculateBottomPadding() + 18.dp),
        ) {
            Icon(Icons.Default.Add, contentDescription = "Add manual spend")
        }
    }
}

@Composable
private fun KpiCell(label: String, value: String, valueColor: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = MutedText, fontSize = 11.sp)
        Text(value, color = valueColor, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun StatTile(
    label: String,
    value: String,
    sub: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.clickable { onClick() },
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, color = MutedText, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
            Text(value, color = PaperNote, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(sub, color = MutedText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun DailyTrendCard(
    last14: List<Pair<LocalDate, Double>>,
    today: LocalDate,
    selectedDay: LocalDate?,
    onSelectDay: (LocalDate) -> Unit,
) {
    val peak = last14.maxOfOrNull { it.second }?.takeIf { it > 0 } ?: 1.0
    val avg = last14.map { it.second }.average()
    val picked = last14.firstOrNull { it.first == selectedDay }
    val dashedColor = MutedText.copy(alpha = 0.45f)

    Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("14-day trend", color = PaperNote, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(
                        if (picked != null) {
                            "${picked.first.format(shortDayFmt)} · ${rupees(picked.second)}"
                        } else {
                            "Avg ${rupees(avg)}/day · tap any bar"
                        },
                        color = if (picked != null) LimeAccent else MutedText,
                        fontSize = 11.sp,
                    )
                }
                Text("Peak ${rupees(last14.maxOfOrNull { it.second } ?: 0.0)}", color = MutedText, fontSize = 11.sp)
            }

            Box(Modifier.fillMaxWidth().height(92.dp)) {
                // Dashed average line
                if (avg > 0) {
                    val avgFrac = (avg / peak).toFloat().coerceIn(0.05f, 0.95f)
                    Canvas(Modifier.fillMaxSize()) {
                        val y = size.height * (1f - avgFrac)
                        drawLine(
                            color = dashedColor,
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 2f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    last14.forEach { (d, v) ->
                        val isPicked = d == selectedDay
                        val isToday = d == today
                        val barColor = when {
                            isPicked -> PaperNote
                            isToday -> LimeAccent
                            v > 0 -> FocusTeal
                            else -> FocusLine
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clickable { onSelectDay(d) },
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .fillMaxHeight(if (v > 0) ((v / peak).toFloat()).coerceIn(0.08f, 1f) else 0.04f)
                                    .clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp))
                                    .background(barColor),
                            )
                        }
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(last14.first().first.format(shortDayFmt), color = MutedText, fontSize = 10.sp)
                Text(last14[last14.size / 2].first.format(shortDayFmt), color = MutedText, fontSize = 10.sp)
                Text("Today", color = LimeAccent, fontSize = 10.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun CategoryBreakdownCard(
    byCategory: List<Pair<EventCategory, Double>>,
    monthTotal: Double,
    caps: Map<EventCategory, Double>,
    onSelectCategory: (EventCategory) -> Unit,
) {
    val spentMap = byCategory.toMap()
    val catsToShow = (spentMap.keys + caps.keys).sortedByDescending { spentMap[it] ?: 0.0 }
    Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("By category", color = PaperNote, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Text("Tap to filter", color = MutedText, fontSize = 11.sp)
            }
            if (catsToShow.isEmpty()) {
                Text("No spends this month yet.", color = MutedText, fontSize = 12.sp)
            } else {
                val top = byCategory.firstOrNull()?.second?.takeIf { it > 0 } ?: 1.0
                catsToShow.forEach { c ->
                    val v = spentMap[c] ?: 0.0
                    val cap = caps[c] ?: 0.0
                    val pct = if (monthTotal > 0) ((v / monthTotal) * 100).toInt() else 0
                    val frac = if (cap > 0) (v / cap).toFloat() else (v / top).toFloat()
                    val dot = categoryDotColor(c)
                    val barColor = when {
                        cap > 0 && frac >= 1f -> OverRed
                        cap > 0 && frac >= 0.8f -> WarmSand
                        else -> dot
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelectCategory(c) }
                            .padding(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
                            Spacer(Modifier.width(8.dp))
                            Text(c.label, color = PaperNote, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            Text(
                                if (cap > 0) "${rupees(v)} / ${rupees(cap)}" else "${rupees(v)} · $pct%",
                                color = if (cap > 0 && frac >= 1f) OverRed else PaperNote,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(FocusLine),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth(frac.coerceIn(if (v > 0) 0.03f else 0f, 1f))
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(barColor),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpendHistoryRow(
    item: SpendItem,
    onClick: () -> Unit,
) {
    val dot = categoryDotColor(item.category)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(SurfaceCard)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(if (item.excluded) MutedText else dot),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                item.title,
                color = if (item.excluded) MutedText else PaperNote,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                buildString {
                    append(item.category.label)
                    if (item.detail.isNotBlank()) append(" · ${item.detail}")
                    append(" · ${clock(item.atMillis)}")
                    if (item.excluded) append(" · excluded")
                },
                color = MutedText,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                rupees(item.amount),
                color = if (item.excluded) MutedText else LimeAccent,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                textDecoration = if (item.excluded) TextDecoration.LineThrough else TextDecoration.None,
            )
            Text(
                item.sources.joinToString("+") { it.label },
                color = MutedText,
                fontSize = 10.sp,
            )
        }
    }
}

@Composable
private fun SourcesDialog(
    state: CaltUiState,
    onDismiss: () -> Unit,
    onOpenAccess: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onRequestSms: () -> Unit,
    onConnectGmail: () -> Unit,
    onClearUnmatched: () -> Unit,
    onOpenRules: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceCard,
        title = { Text("Tracking Sources", color = PaperNote, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Notification listener
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Payment & order notifications", color = PaperNote, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(
                            if (state.hasNotificationListenerAccess) "On" else "Off",
                            color = if (state.hasNotificationListenerAccess) LimeAccent else WarmSand,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        "Reads GPay, PhonePe, Paytm, BHIM, Swiggy, Zomato, IRCTC, ixigo & ConfirmTkt only.",
                        color = MutedText,
                        fontSize = 11.sp,
                    )
                    if (!state.hasNotificationListenerAccess) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onOpenAccess, modifier = Modifier.weight(1f)) { Text("Allow", fontSize = 12.sp) }
                            OutlinedButton(onClick = onOpenAppInfo) { Text("App info", fontSize = 12.sp) }
                        }
                    }
                }

                HorizontalDivider(color = FocusLine)

                // Bank SMS
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Bank & UPI SMS", color = PaperNote, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(
                            if (state.hasSmsAccess) "On" else "Off",
                            color = if (state.hasSmsAccess) LimeAccent else WarmSand,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        "Catches cards, bank apps, auto-pay and ATM debits from business sender IDs. OTPs skipped.",
                        color = MutedText,
                        fontSize = 11.sp,
                    )
                    if (!state.hasSmsAccess) {
                        Button(onClick = onRequestSms, modifier = Modifier.fillMaxWidth()) { Text("Allow SMS access", fontSize = 12.sp) }
                    }
                }

                HorizontalDivider(color = FocusLine)

                // Gmail Receipts
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Gmail Receipts", color = PaperNote, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        val badgeColor = when {
                            state.gmailError.isNotBlank() -> OverRed
                            state.gmailEmail.isNotBlank() -> LimeAccent
                            state.gmailConnected -> WarmSand
                            else -> MutedText
                        }
                        val badgeText = when {
                            state.gmailError.isNotBlank() -> "Error"
                            state.gmailEmail.isNotBlank() -> "Verified"
                            state.gmailConnected -> "Unverified"
                            else -> "Not linked"
                        }
                        Text(badgeText, color = badgeColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        "Auto-syncs in small free batches: Scaler job mail first, then Swiggy, Zomato, Amazon & Flipkart order receipts.",
                        color = MutedText,
                        fontSize = 11.sp,
                    )
                    if (state.gmailEmail.isNotBlank()) {
                        val checked = if (state.gmailLastSync > 0) {
                            " · " + Instant.ofEpochMilli(state.gmailLastSync).atZone(ZoneId.systemDefault())
                                .format(DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.US))
                        } else ""
                        Text(
                            "${state.gmailEmail} (${state.gmailMessagesTotal} msgs)$checked",
                            color = LimeAccent,
                            fontSize = 11.sp,
                        )
                    }
                    if (state.gmailEmail.isNotBlank() && state.gmailLane.isNotBlank()) {
                        val waiting = if (state.gmailQueued > 0) " · ${state.gmailQueued} waiting" else ""
                        Text("Now: ${state.gmailLane}$waiting", color = PaperNote, fontSize = 11.sp)
                    }
                    if (state.gmailError.isNotBlank()) {
                        Text(state.gmailError, color = OverRed, fontSize = 11.sp)
                    }
                    Button(onClick = onConnectGmail, modifier = Modifier.fillMaxWidth()) {
                        Text(if (state.gmailEmail.isNotBlank()) "Verify & Sync Gmail" else "Connect & Verify Gmail", fontSize = 12.sp)
                    }
                }

                HorizontalDivider(color = FocusLine)

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Every raw input & rule verdict is logged on the Rules page.",
                        color = MutedText,
                        fontSize = 11.sp,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onOpenRules) { Text("Open Rules", color = LimeAccent, fontSize = 12.sp) }
                }

                if (state.unmatched.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${state.unmatched.size} unmatched spend notices", color = MutedText, fontSize = 11.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = onClearUnmatched) { Text("Clear", color = MutedText, fontSize = 11.sp) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done", color = LimeAccent) }
        },
    )
}

@Composable
private fun AddSpendDialog(
    onDismiss: () -> Unit,
    onSave: (String, Double, EventCategory) -> Unit,
) {
    var amount by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var cat by remember { mutableStateOf(EventCategory.PAYMENT) }
    val value = amount.toDoubleOrNull()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceCard,
        title = { Text("Add spend", color = PaperNote, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = amount,
                    onValueChange = { v -> amount = v.filter { it.isDigit() || it == '.' } },
                    label = { Text("Amount (₹)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("What was it for?") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Category", color = MutedText, fontSize = 12.sp)
                EventCategory.entries.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pair.forEach { c ->
                            FilterChip(
                                selected = cat == c,
                                onClick = { cat = c },
                                label = { Text(c.label, fontSize = 12.sp) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = MutedText) }
        },
        confirmButton = {
            TextButton(
                enabled = value != null && value > 0,
                onClick = { onSave(note.trim().ifBlank { cat.label }, value ?: 0.0, cat) },
            ) { Text("Add", color = LimeAccent) }
        },
    )
}

@Composable
private fun OrderRow(order: TimelineEvent, live: Boolean, onClick: () -> Unit) {
    val status = OrderStatus.of(order.metadata["status"]) ?: OrderStatus.PLACED
    val steps = order.metadata["steps"].orEmpty().split(';').mapNotNull { s ->
        val st = OrderStatus.of(s.substringBefore('@')) ?: return@mapNotNull null
        st to (s.substringAfter('@').toLongOrNull() ?: order.startTimeMillis)
    }.toMap()
    val track = if (status == OrderStatus.CANCELLED) {
        listOf(OrderStatus.PLACED, OrderStatus.CANCELLED)
    } else {
        listOf(OrderStatus.PLACED, OrderStatus.PREPARING, OrderStatus.ON_THE_WAY, OrderStatus.DELIVERED)
    }
    val brand = order.metadata["brand"] ?: order.title
    val place = order.metadata["restaurant"].orEmpty()
    val itemsList = order.metadata["items"].orEmpty().split(';').map { it.trim() }.filter { it.isNotEmpty() }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(SurfaceElevated)
            .clickable { onClick() }
            .padding(11.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (place.isNotEmpty()) "$brand · $place" else brand,
                    color = PaperNote,
                    fontSize = 14.sp,
                    fontWeight = if (live) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (itemsList.isNotEmpty()) {
                    Text(
                        itemsList.take(2).joinToString(", ") + if (itemsList.size > 2) " +${itemsList.size - 2} more" else "",
                        color = MutedText,
                        fontSize = 11.sp,
                        maxLines = 2,
                    )
                } else {
                    order.metadata["summary"]?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = MutedText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(start = 8.dp)) {
                order.amountInr?.let {
                    Text(rupees(it), color = LimeAccent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    if (live) status.label else order.clockLabel(),
                    color = if (live) LimeAccent else MutedText,
                    fontSize = 11.sp,
                )
            }
        }
        if (live) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                track.forEach { st ->
                    val reached = st.rank <= status.rank && (st != OrderStatus.CANCELLED || status == OrderStatus.CANCELLED)
                    Column(Modifier.weight(1f)) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .background(if (reached) LimeAccent else FocusLine, RoundedCornerShape(2.dp)),
                        )
                        Text(
                            st.label + (steps[st]?.let { " ${clock(it)}" } ?: ""),
                            color = if (reached) PaperNote else MutedText,
                            fontSize = 10.sp,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OrderDetailDialog(
    order: TimelineEvent,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
) {
    val brand = order.metadata["brand"] ?: order.title
    val place = order.metadata["restaurant"].orEmpty()
    val ref = order.metadata["ref"].orEmpty()
    val status = OrderStatus.of(order.metadata["status"]) ?: OrderStatus.PLACED
    val steps = order.metadata["steps"].orEmpty().split(';').mapNotNull { s ->
        val st = OrderStatus.of(s.substringBefore('@')) ?: return@mapNotNull null
        st to (s.substringAfter('@').toLongOrNull() ?: order.startTimeMillis)
    }.toMap()
    val track = if (status == OrderStatus.CANCELLED) {
        listOf(OrderStatus.PLACED, OrderStatus.CANCELLED)
    } else {
        listOf(OrderStatus.PLACED, OrderStatus.PREPARING, OrderStatus.ON_THE_WAY, OrderStatus.DELIVERED)
    }
    val itemsList = order.metadata["items"].orEmpty().split(';').map { it.trim() }.filter { it.isNotEmpty() }
    val subtotal = order.metadata["subtotal"]?.toDoubleOrNull()
    val delivery = order.metadata["delivery_fee"]?.toDoubleOrNull()
    val tax = order.metadata["tax"]?.toDoubleOrNull()
    val discount = order.metadata["discount"]?.toDoubleOrNull()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceCard,
        title = {
            Column {
                Text(if (place.isNotEmpty()) "$brand · $place" else brand, color = PaperNote, fontWeight = FontWeight.Bold)
                Text(
                    listOfNotNull(
                        order.clockLabel(),
                        order.source.label,
                        ref.takeIf { it.isNotEmpty() }?.let { "#$it" },
                    ).joinToString(" · "),
                    color = MutedText,
                    fontSize = 11.sp,
                )
            }
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Status · ${status.label}", color = LimeAccent, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        track.forEach { st ->
                            val reached = st.rank <= status.rank && (st != OrderStatus.CANCELLED || status == OrderStatus.CANCELLED)
                            Column(Modifier.weight(1f)) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .background(if (reached) LimeAccent else FocusLine, RoundedCornerShape(2.dp)),
                                )
                                Text(
                                    st.label + (steps[st]?.let { "\n${clock(it)}" } ?: ""),
                                    color = if (reached) PaperNote else MutedText,
                                    fontSize = 10.sp,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                    }
                }

                if (itemsList.isNotEmpty()) {
                    HorizontalDivider(color = FocusLine)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Items (${itemsList.size})", color = PaperNote, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        itemsList.forEach { line ->
                            val parts = line.split(" · ₹", limit = 2)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                Text(parts[0], color = PaperNote, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                if (parts.size == 2) {
                                    Text("₹${parts[1]}", color = MutedText, fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp))
                                }
                            }
                        }
                    }
                }

                if (order.amountInr != null || subtotal != null || delivery != null || tax != null || discount != null) {
                    HorizontalDivider(color = FocusLine)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Bill", color = PaperNote, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        subtotal?.let { BillRow("Subtotal", rupees(it)) }
                        delivery?.let { BillRow("Delivery / fees", rupees(it)) }
                        tax?.let { BillRow("Taxes", rupees(it)) }
                        discount?.let { BillRow("Discount", "-${rupees(it)}", valueColor = LimeAccent) }
                        order.amountInr?.let { BillRow("Total", rupees(it), bold = true, valueColor = LimeAccent) }
                    }
                }

                order.metadata["summary"]?.takeIf { it.isNotBlank() }?.let { summaryText ->
                    HorizontalDivider(color = FocusLine)
                    Text(summaryText, color = MutedText, fontSize = 11.sp)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDelete) { Text("Delete", color = OverRed) }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close", color = LimeAccent) }
        },
    )
}

@Composable
private fun BillRow(label: String, value: String, bold: Boolean = false, valueColor: Color = PaperNote) {
    Row(Modifier.fillMaxWidth()) {
        Text(
            label,
            color = if (bold) PaperNote else MutedText,
            fontSize = 13.sp,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        Text(
            value,
            color = valueColor,
            fontSize = 13.sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        )
    }
}

@Composable
private fun SpendDetailDialog(
    item: SpendItem,
    onDismiss: () -> Unit,
    onRecategorize: (EventCategory) -> Unit,
    onToggleExcluded: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    val fullDate = Instant.ofEpochMilli(item.atMillis).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.US))
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceCard,
        title = {
            Column {
                Text(item.title, color = PaperNote, fontWeight = FontWeight.Bold)
                Text("${rupees(item.amount)} · $fullDate", color = LimeAccent, fontSize = 13.sp)
            }
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "Sources: ${item.sources.joinToString(" + ") { it.label }}\nDetail: ${item.detail}",
                    color = MutedText,
                    fontSize = 12.sp,
                )
                FilterChip(
                    selected = item.excluded,
                    onClick = { onToggleExcluded(!item.excluded) },
                    label = {
                        Text(
                            if (item.excluded) "Excluded from budget (Split / Reimbursable)"
                            else "Exclude from budget (Split / Reimbursable)",
                            fontSize = 12.sp,
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                HorizontalDivider(color = FocusLine)
                Text("Category (tap to change)", color = PaperNote, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                EventCategory.entries.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pair.forEach { c ->
                            FilterChip(
                                selected = c == item.category,
                                onClick = { onRecategorize(c) },
                                label = { Text(c.label, fontSize = 12.sp) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDelete) { Text("Delete", color = OverRed) }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close", color = LimeAccent) }
        },
    )
}

@Composable
private fun BudgetDialog(
    current: MonthlyBudget,
    onDismiss: () -> Unit,
    onSave: (MonthlyBudget) -> Unit,
) {
    var total by remember { mutableStateOf(if (current.totalInr > 0) current.totalInr.toInt().toString() else "") }
    val capDrafts = remember(current) {
        EventCategory.entries.associateWith { c ->
            mutableStateOf((current.categoryCaps[c] ?: 0.0).takeIf { it > 0 }?.toInt()?.toString().orEmpty())
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceCard,
        title = { Text("Monthly budget", color = PaperNote, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = total,
                    onValueChange = { s -> total = s.filter { it.isDigit() } },
                    label = { Text("Overall monthly limit (₹)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Optional category caps (₹)", color = MutedText, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                EventCategory.entries.forEach { c ->
                    val stateVal = capDrafts.getValue(c)
                    OutlinedTextField(
                        value = stateVal.value,
                        onValueChange = { s -> stateVal.value = s.filter { it.isDigit() } },
                        label = { Text(c.label) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = MutedText) }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val caps = buildMap {
                        EventCategory.entries.forEach { c ->
                            capDrafts.getValue(c).value.toDoubleOrNull()?.takeIf { it > 0 }?.let { put(c, it) }
                        }
                    }
                    onSave(MonthlyBudget(totalInr = total.toDoubleOrNull() ?: 0.0, categoryCaps = caps))
                },
            ) { Text("Save", color = LimeAccent) }
        },
    )
}

@Composable
private fun AddSubscriptionDialog(
    onDismiss: () -> Unit,
    onSave: (SubscriptionItem) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var cycle by remember { mutableStateOf("monthly") }
    var day by remember { mutableStateOf(LocalDate.now().dayOfMonth.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceCard,
        title = { Text("Add subscription", color = PaperNote) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Service (e.g. Spotify, Jio, Cursor)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = amount,
                    onValueChange = { s -> amount = s.filter { it.isDigit() || it == '.' } },
                    label = { Text("Amount (₹)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = day,
                    onValueChange = { s -> day = s.filter { it.isDigit() }.take(2) },
                    label = { Text("Billing day of month (1–31)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("monthly", "quarterly", "yearly").forEach { c ->
                        FilterChip(
                            selected = cycle == c,
                            onClick = { cycle = c },
                            label = { Text(c.replaceFirstChar { it.uppercase() }, fontSize = 11.sp) },
                        )
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = MutedText) } },
        confirmButton = {
            TextButton(
                onClick = {
                    val v = amount.toDoubleOrNull() ?: return@TextButton
                    if (name.isBlank() || v <= 0) return@TextButton
                    onSave(
                        SubscriptionItem(
                            id = "sub_${System.currentTimeMillis()}",
                            name = name.trim(),
                            amountInr = v,
                            cycle = cycle,
                            billingDay = (day.toIntOrNull() ?: 1).coerceIn(1, 31),
                            active = true,
                            autoDetected = false,
                        ),
                    )
                },
            ) { Text("Save", color = LimeAccent) }
        },
    )
}
