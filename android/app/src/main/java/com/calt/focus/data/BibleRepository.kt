package com.calt.focus.data

import android.content.Context
import android.util.JsonReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.InputStreamReader
import java.time.LocalDate

data class BibleVerse(val number: Int, val text: String)

class BibleBook(
    val id: String,
    val name: String,
    val testament: String,
    val chapters: List<List<BibleVerse>>,
)

data class BiblePlace(val book: Int, val chapter: Int)

/** World English Bible (public domain), bundled in assets and parsed once on a background thread. */
object BibleRepository {
    private const val ASSET = "bible/web.json"
    private const val PREF = "calt_bible"
    private val lock = Mutex()

    @Volatile
    private var cache: List<BibleBook>? = null

    suspend fun books(ctx: Context): List<BibleBook> {
        cache?.let { return it }
        return lock.withLock {
            cache ?: withContext(Dispatchers.IO) { parse(ctx) }.also { cache = it }
        }
    }

    private fun parse(ctx: Context): List<BibleBook> {
        val out = mutableListOf<BibleBook>()
        JsonReader(InputStreamReader(ctx.assets.open(ASSET), Charsets.UTF_8)).use { r ->
            r.beginObject()
            while (r.hasNext()) {
                if (r.nextName() != "books") {
                    r.skipValue()
                    continue
                }
                r.beginArray()
                while (r.hasNext()) out += readBook(r)
                r.endArray()
            }
            r.endObject()
        }
        return out
    }

    private fun readBook(r: JsonReader): BibleBook {
        var id = ""
        var name = ""
        var testament = ""
        val chapters = mutableListOf<List<BibleVerse>>()
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "id" -> id = r.nextString()
                "name" -> name = r.nextString()
                "testament" -> testament = r.nextString()
                "chapters" -> {
                    r.beginArray()
                    while (r.hasNext()) {
                        val verses = mutableListOf<BibleVerse>()
                        r.beginArray()
                        while (r.hasNext()) {
                            var n = verses.size + 1
                            var text = ""
                            r.beginObject()
                            while (r.hasNext()) {
                                when (r.nextName()) {
                                    "number" -> n = r.nextInt()
                                    "text" -> text = r.nextString()
                                    else -> r.skipValue()
                                }
                            }
                            r.endObject()
                            verses += BibleVerse(n, text.trim())
                        }
                        r.endArray()
                        chapters += verses
                    }
                    r.endArray()
                }
                else -> r.skipValue()
            }
        }
        r.endObject()
        return BibleBook(id, name, testament, chapters)
    }

    fun indexOf(books: List<BibleBook>, name: String): Int =
        books.indexOfFirst { it.name.equals(name, true) || it.id.equals(name, true) }.coerceAtLeast(0)

    fun next(books: List<BibleBook>, p: BiblePlace): BiblePlace {
        val book = books[p.book]
        return when {
            p.chapter < book.chapters.size -> p.copy(chapter = p.chapter + 1)
            p.book + 1 < books.size -> BiblePlace(p.book + 1, 1)
            else -> BiblePlace(0, 1)
        }
    }

    fun prev(books: List<BibleBook>, p: BiblePlace): BiblePlace = when {
        p.chapter > 1 -> p.copy(chapter = p.chapter - 1)
        p.book > 0 -> BiblePlace(p.book - 1, books[p.book - 1].chapters.size)
        else -> p
    }

    /** Morning runs through the whole Bible, evening through Psalms, afternoon is Proverbs by day of month. */
    /** A PC-planned chapter as a place in this Bible, or null if the book name is unknown. */
    fun placeFor(books: List<BibleBook>, bookName: String, chapter: Int): BiblePlace? {
        val idx = books.indexOfFirst {
            it.name.equals(bookName, true) || it.id.equals(bookName, true) ||
                it.name.replace(" ", "").equals(bookName.replace(" ", ""), true)
        }
        if (idx < 0) return null
        return BiblePlace(idx, chapter.coerceIn(1, books[idx].chapters.size.coerceAtLeast(1)))
    }

    fun slotPlace(ctx: Context, books: List<BibleBook>, slot: String): BiblePlace {
        val prefs = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        return when (slot) {
            "afternoon" -> BiblePlace(indexOf(books, "Proverbs"), LocalDate.now().dayOfMonth.coerceAtMost(31))
            "evening" -> BiblePlace(indexOf(books, "Psalms"), prefs.getInt("evening_ch", 2).coerceIn(1, 150))
            "browse" -> BiblePlace(prefs.getInt("browse_book", 0), prefs.getInt("browse_ch", 1))
            else -> BiblePlace(
                prefs.getInt("morning_book", indexOf(books, "Leviticus")),
                prefs.getInt("morning_ch", 4),
            )
        }
    }

    fun saveSlotPlace(ctx: Context, slot: String, p: BiblePlace) {
        val e = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
        when (slot) {
            "evening" -> e.putInt("evening_ch", p.chapter)
            "browse" -> e.putInt("browse_book", p.book).putInt("browse_ch", p.chapter)
            "morning" -> e.putInt("morning_book", p.book).putInt("morning_ch", p.chapter)
        }
        e.apply()
    }

    fun fontSize(ctx: Context): Float =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getFloat("font_sp", 18f)

    fun setFontSize(ctx: Context, sp: Float) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putFloat("font_sp", sp).apply()
    }

    const val LORDS_PRAYER =
        "Our Father in heaven,\nhallowed be your name.\nYour kingdom come,\nyour will be done,\n" +
            "on earth as it is in heaven.\nGive us today our daily bread.\nAnd forgive us our debts,\n" +
            "as we also have forgiven our debtors.\nAnd lead us not into temptation,\nbut deliver us from evil.\n" +
            "For yours is the kingdom and the power and the glory forever.\nAmen."

    const val AFTERNOON_PRAYER =
        "Lord, I know that what You say is true. Give me strength to hold on to Your truth."

    const val EVENING_PRAYER =
        "Father, thank You for this day.\nForgive what was unfinished or unwise,\nand give me rest under Your care."
}
