package com.calt.focus.data

enum class Destination(val label: String, val subtitle: String, val section: String) {
    Dashboard("Home", "Day board", "Workspace"),
    Timetable("Calendar", "Day plan", "Workspace"),
    Assistant("Planner", "Goals and blocks", "Workspace"),
    DataFrame3D("Analytics", "Sleep, study, screen", "Workspace"),
    NutriNode("NutriNode", "Meals, search, macros", "Life"),
    Bible("Bible", "Morning, afternoon, evening", "Life"),
    Journal("Journal", "Today's note", "Life"),
    Notes("Notes", "Markdown, PDF, quiz", "Life"),
    Spend("Spend", "UPI, food orders, trains", "Life"),
    LocalAi("Rules", "Inputs, parsed items & edits", "Life"),
    SelfLog("Self log", "Check-ins, habits, flows", "Life"),
    Settings("Settings", "Appearance and hub", "System"),
}

data class PlanBlock(
    val id: Int,
    val title: String,
    val category: String,
    val startClock: String,
    val endClock: String,
    val startMinutes: Int,
    val endMinutes: Int,
    val status: String = "scheduled",
    val tag: String = "focus",
    /** Local yyyy-MM-dd for blocks planned on the PC; blank for the built-in daily routine. */
    val date: String = "",
)

/** What the PC Focus gate is doing right now (from /api/focus/now). */
data class FocusNow(
    val effective: String,
    val reason: String,
    val blockTitle: String?,
    val blockMode: String?,
    val blockEndClock: String?,
    val nextTitle: String?,
    val nextStartClock: String?,
    val nextMode: String?,
    val planConfirmed: Boolean,
    val softlandOn: Boolean,
    val bibleMorning: Boolean,
    val bibleAfternoon: Boolean,
    val bibleEvening: Boolean,
    val blockerProfile: String = "",
    val readingGoal: ReadingGoal? = null,
)

data class ReadingGoal(
    val day: String,
    val minutes: Int,
    val targetMinutes: Int,
    val timerRunning: Boolean,
    val met: Boolean,
)

/** Today's Bible chapters from the PC devotion plan (from /api/focus/bible). */
data class PcBibleSlot(val book: String, val chapter: Int, val done: Boolean)

data class PcBible(
    val day: String,
    val morning: PcBibleSlot?,
    val afternoon: PcBibleSlot?,
    val evening: PcBibleSlot?,
)

data class LifeDay(
    val date: String,
    val sleepHours: Float,
    val studyMinutes: Int,
    val steps: Int,
    val screenHours: Float,
    val mealsCount: Int,
    val source: String,
    val pcScreenHours: Float = 0f,
)

data class PcAppUsage(val label: String, val minutes: Int)

data class ScreenDayPoint(val date: String, val pcHours: Float, val phoneHours: Float)

data class ScreenSummary(
    val pcMinutes: Int,
    val pcStudyMinutes: Int,
    val pcDistractionMinutes: Int,
    val phoneMinutes: Int,
    val phoneDistractionMinutes: Int,
    val combinedMinutes: Int,
    val pcTopApps: List<PcAppUsage>,
    val history: List<ScreenDayPoint>,
)

data class CombinedGoals(
    val score: Int,
    val focusMinutes: Int,
    val focusGoalMinutes: Int,
    val pcDistractionMinutes: Int,
    val phoneDistractionMinutes: Int,
    val combinedDistractionMinutes: Int,
    val distractionCapMinutes: Int,
    val distractionOver: Boolean,
    val combinedScreenMinutes: Int,
    val screenCapMinutes: Int,
    val bibleDone: Int,
    val bibleTotal: Int,
)

data class FoodHit(
    val id: String,
    val name: String,
    val defaultServingG: Int,
    val kcalPer100g: Float,
    val proteinPer100g: Float,
)

data class NutriMeal(
    val id: String,
    val mealType: String,
    val foodName: String,
    val grams: Int,
    val kcal: Int,
    val proteinG: Float,
    val loggedAt: String,
)

data class QuickFood(
    val name: String,
    val kcalPer100g: Int,
    val proteinPer100g: Float,
)

data class StudyNoteCard(
    val topic: String,
    val tag: String,
    val line: String,
    val question: String,
    val options: List<String>,
    val correctIndex: Int,
)

data class AppUsageRow(
    val packageName: String,
    val label: String,
    val minutesToday: Int,
    val isEssential: Boolean,
    val isDistraction: Boolean,
)

data class NoteFile(
    val path: String,
    val name: String,
    val ext: String,
)

data class NoteTopic(
    val id: String,
    val title: String,
    val body: String,
)

data class NoteQuiz(
    val prompt: String,
    val options: List<String>,
    val correctIndex: Int,
    val topicId: String,
    val notePath: String,
)

data class TodoItem(
    val id: String,
    val title: String,
    val done: Boolean = false,
    val remindAtMillis: Long? = null,
)

data class HubConfig(
    /** PC phone hub over Tailscale (PC 100.104.103.47). */
    val baseUrl: String = "http://100.104.103.47:8767",
    /** Optional same-Wi-Fi LAN address (auto-tried first when on home Wi-Fi, works without Tailscale). */
    val localBaseUrl: String = "http://192.168.0.110:8767",
    val ingestKey: String = "calt-local-wearables",
)

/** Monthly spend limit and optional per-category caps (in ₹; 0 means unset). */
data class MonthlyBudget(
    val totalInr: Double = 0.0,
    val categoryCaps: Map<com.calt.focus.capture.EventCategory, Double> = emptyMap(),
)
