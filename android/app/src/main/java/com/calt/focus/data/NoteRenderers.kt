package com.calt.focus.data

import android.util.Base64
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.StringReader
import java.util.zip.ZipInputStream

sealed class MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class Paragraph(val text: String) : MdBlock()
    data class Bullet(val text: String, val marker: String = "•") : MdBlock()
    data class Quote(val text: String) : MdBlock()
    data class Code(val lang: String, val code: String) : MdBlock()
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MdBlock()
    data object Divider : MdBlock()
}

data class NotebookCell(
    val type: String, // "markdown" | "code"
    val source: String,
    val output: String = "",
)

data class SlidePage(
    val number: Int,
    val lines: List<String>,
)

object NoteRenderers {
    val imageExts = setOf("png", "jpg", "jpeg", "webp", "gif")
    val markdownExts = setOf("md", "markdown")
    val codeExts = setOf("py", "js", "ts", "tsx", "kt", "java", "cpp", "c", "h", "sql", "sh", "ps1", "yaml", "yml", "xml", "json")

    /** Parses Markdown into rich renderable blocks (headings, code fences, tables, bullets, quotes, paragraphs). */
    fun parseMarkdown(md: String): List<MdBlock> {
        val lines = cleanWikiLinks(md).replace("\r\n", "\n").lines()
        val out = mutableListOf<MdBlock>()
        var i = 0
        while (i < lines.size) {
            val raw = lines[i]
            val t = raw.trim()
            if (t.isEmpty()) {
                i++
                continue
            }
            if (t.startsWith("```")) {
                val lang = t.removePrefix("```").trim()
                val buf = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    if (buf.isNotEmpty()) buf.append('\n')
                    buf.append(lines[i])
                    i++
                }
                if (i < lines.size) i++
                out += MdBlock.Code(lang, buf.toString())
                continue
            }
            if (t == "---" || t == "***" || t == "___") {
                out += MdBlock.Divider
                i++
                continue
            }
            val headingMatch = Regex("""^(#{1,4})\s+(.+)$""").find(t)
            if (headingMatch != null) {
                out += MdBlock.Heading(headingMatch.groupValues[1].length, headingMatch.groupValues[2].trim())
                i++
                continue
            }
            if (t.startsWith(">")) {
                val qLines = mutableListOf<String>()
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    qLines += lines[i].trim().removePrefix(">").trim()
                    i++
                }
                out += MdBlock.Quote(qLines.joinToString("\n"))
                continue
            }
            if (t.startsWith("|") && i + 1 < lines.size && lines[i + 1].trim().matches(Regex("""^\|?[\s:|-]+\|?$"""))) {
                val headerCells = splitPipeRow(t)
                i += 2
                val rows = mutableListOf<List<String>>()
                while (i < lines.size && lines[i].trim().startsWith("|")) {
                    rows += splitPipeRow(lines[i].trim())
                    i++
                }
                out += MdBlock.Table(headerCells, rows)
                continue
            }
            val bulletMatch = Regex("""^([-*+]|\d+[.)])\s+(.+)$""").find(t)
            if (bulletMatch != null) {
                val marker = bulletMatch.groupValues[1].let { if (it in listOf("-", "*", "+")) "•" else it }
                out += MdBlock.Bullet(bulletMatch.groupValues[2].trim(), marker)
                i++
                continue
            }
            val para = StringBuilder(t)
            i++
            while (i < lines.size) {
                val nxt = lines[i].trim()
                if (nxt.isEmpty() || nxt.startsWith("#") || nxt.startsWith("```") || nxt.startsWith(">") ||
                    nxt.startsWith("|") || nxt.matches(Regex("""^([-*+]|\d+[.)])\s+.*""")) ||
                    nxt == "---" || nxt == "***"
                ) break
                para.append(' ').append(nxt)
                i++
            }
            out += MdBlock.Paragraph(para.toString())
        }
        return out
    }

    private fun cleanWikiLinks(raw: String): String =
        raw.replace(Regex("""\[\[([^|\]]+)\|([^\]]+)\]\]"""), "$2")
            .replace(Regex("""\[\[([^\]]+)\]\]"""), "$1")

    private fun splitPipeRow(row: String): List<String> =
        cleanWikiLinks(row).trim().trim('|').split('|').map { it.trim() }

    /** Extracts paragraphs from a .docx binary (base64 or raw bytes) using built-in ZIP + XML pull parser. */
    fun extractDocxParagraphs(bytes: ByteArray): List<String> = runCatching {
        var xml = ""
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.name.equals("word/document.xml", ignoreCase = true)) {
                    xml = zis.readBytes().toString(Charsets.UTF_8)
                    break
                }
            }
        }
        if (xml.isBlank()) return emptyList()
        extractOfficeXmlText(xml, paragraphTag = "p", textTag = "t")
    }.getOrDefault(emptyList())

    /** Extracts slides from a .pptx binary in slide number order. */
    fun extractPptxSlides(bytes: ByteArray): List<SlidePage> = runCatching {
        val rawSlides = mutableListOf<Pair<Int, String>>()
        val slideRegex = Regex("""^ppt/slides/slide(\d+)\.xml$""", RegexOption.IGNORE_CASE)
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val m = slideRegex.find(entry.name)
                if (m != null) {
                    val num = m.groupValues[1].toIntOrNull() ?: 0
                    rawSlides += num to zis.readBytes().toString(Charsets.UTF_8)
                }
            }
        }
        rawSlides.sortedBy { it.first }.map { (num, xml) ->
            SlidePage(num, extractOfficeXmlText(xml, paragraphTag = "p", textTag = "t"))
        }
    }.getOrDefault(emptyList())

    private fun extractOfficeXmlText(xml: String, paragraphTag: String, textTag: String): List<String> {
        val out = mutableListOf<String>()
        val factory = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }
        val parser = factory.newPullParser()
        parser.setInput(StringReader(xml))
        var cur = StringBuilder()
        var inText = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        paragraphTag -> cur = StringBuilder()
                        textTag -> inText = true
                        "tab" -> cur.append("  ")
                        "br" -> cur.append('\n')
                    }
                }
                XmlPullParser.TEXT -> if (inText) cur.append(parser.text)
                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        textTag -> inText = false
                        paragraphTag -> {
                            val line = cur.toString().trim()
                            if (line.isNotEmpty()) out += line
                        }
                    }
                }
            }
            event = parser.next()
        }
        return out
    }

    /** Parses a Jupyter Notebook (.ipynb) JSON into Markdown & Code cells + outputs. */
    fun parseNotebook(jsonText: String): List<NotebookCell> = runCatching {
        val root = JSONObject(jsonText)
        val cells = root.optJSONArray("cells") ?: return emptyList()
        (0 until cells.length()).mapNotNull { idx ->
            val c = cells.optJSONObject(idx) ?: return@mapNotNull null
            val type = c.optString("cell_type", "code")
            val src = joinJsonLines(c.opt("source"))
            val outBuf = StringBuilder()
            val outputs = c.optJSONArray("outputs")
            if (outputs != null) {
                for (j in 0 until outputs.length()) {
                    val o = outputs.optJSONObject(j) ?: continue
                    val txt = joinJsonLines(o.opt("text")).ifBlank {
                        o.optJSONObject("data")?.let { joinJsonLines(it.opt("text/plain")) }.orEmpty()
                    }
                    if (txt.isNotBlank()) {
                        if (outBuf.isNotEmpty()) outBuf.append('\n')
                        outBuf.append(txt.trimEnd())
                    }
                }
            }
            NotebookCell(type = type, source = src.trimEnd(), output = outBuf.toString().take(2000))
        }
    }.getOrDefault(emptyList())

    private fun joinJsonLines(v: Any?): String = when (v) {
        is String -> v
        is org.json.JSONArray -> (0 until v.length()).joinToString("") { v.optString(it) }
        else -> ""
    }

    /** Parses CSV/TSV into header + rows. */
    fun parseCsv(text: String, delimiter: Char = ','): Pair<List<String>, List<List<String>>> {
        val lines = text.replace("\r\n", "\n").lines().filter { it.isNotBlank() }.take(200)
        if (lines.isEmpty()) return emptyList<String>() to emptyList()
        fun splitLine(line: String): List<String> {
            val out = mutableListOf<String>()
            val cur = StringBuilder()
            var inQ = false
            for (ch in line) {
                when {
                    ch == '"' -> inQ = !inQ
                    ch == delimiter && !inQ -> {
                        out += cur.toString().trim()
                        cur.clear()
                    }
                    else -> cur.append(ch)
                }
            }
            out += cur.toString().trim()
            return out
        }
        val parsed = lines.map { splitLine(it) }
        return parsed.first() to parsed.drop(1)
    }

    /** Pretty-prints JSON if valid, otherwise returns the original string. */
    fun prettyJson(text: String): String = runCatching {
        val t = text.trim()
        when {
            t.startsWith("{") -> JSONObject(t).toString(2)
            t.startsWith("[") -> org.json.JSONArray(t).toString(2)
            else -> text
        }
    }.getOrDefault(text)

    /** Strips HTML tags into clean readable paragraphs. */
    fun htmlToText(html: String): String = html
        .replace(Regex("(?is)<(script|style|head)[^>]*>.*?</\\1>"), " ")
        .replace(Regex("(?i)<br\\s*/?>|</(p|div|li|tr|h[1-6])>"), "\n")
        .replace(Regex("<[^>]+>"), " ")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace(Regex("[ \t]+"), " ")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()

    fun decodeBase64(b64: String): ByteArray =
        runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrDefault(ByteArray(0))
}
