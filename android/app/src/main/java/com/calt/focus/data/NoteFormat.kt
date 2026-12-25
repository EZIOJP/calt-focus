package com.calt.focus.data

/**
 * CALT note shape from data/notes/rules: Topic Index order, then
 * `## \`L5-T05\` — title` / `## \`MT1-T02\` — title` sections.
 * Quizzes stay inside one topic body. Meta sections are not headings of that form, so they are not quizzed.
 */
object NoteFormat {
    private val topicId = Regex("""(?:MT|L)\d+-T\d+""")
    private val heading = Regex(
        """^##\s+`((?:MT|L)\d+-T\d+)`\s+[—–-]\s+(.+)$""",
        RegexOption.MULTILINE,
    )
    private val indexHeading = Regex("""^##[^\n]*Topic Index[^\n]*$""", RegexOption.MULTILINE)

    fun topics(markdown: String): List<NoteTopic> {
        val hits = heading.findAll(markdown).toList()
        val parsed = hits.mapIndexed { i, hit ->
            val start = hit.range.last + 1
            val end = hits.getOrNull(i + 1)?.range?.first ?: markdown.length
            NoteTopic(
                id = hit.groupValues[1],
                title = hit.groupValues[2].trim(),
                body = markdown.substring(start, end).trim(),
            )
        }
        val order = indexOrder(markdown)
        val byId = parsed.associateBy { it.id }
        val listed = order.mapNotNull { byId[it] }
        val extra = parsed.filter { it.id !in order.toSet() }
        return listed + extra
    }

    /** Returns CALT topic cards, or falls back to splitting generic Markdown by `## ` / `### ` headings or page chunks. */
    fun cards(markdown: String): List<NoteTopic> {
        val structured = topics(markdown)
        if (structured.isNotEmpty()) return structured
        val h2 = Regex("""^##\s+(.+)$""", RegexOption.MULTILINE)
        val h3 = Regex("""^###\s+(.+)$""", RegexOption.MULTILINE)
        val hits = h2.findAll(markdown).toList().ifEmpty { h3.findAll(markdown).toList() }
        if (hits.isNotEmpty()) {
            val out = mutableListOf<NoteTopic>()
            val intro = markdown.substring(0, hits.first().range.first).trim()
            if (intro.length >= 40) {
                out += NoteTopic(id = "C0", title = "Overview", body = intro)
            }
            hits.forEachIndexed { i, hit ->
                val start = hit.range.last + 1
                val end = hits.getOrNull(i + 1)?.range?.first ?: markdown.length
                val body = markdown.substring(start, end).trim()
                val title = hit.groupValues[1].trim()
                if (body.isNotBlank() && !title.equals("Topic Index", ignoreCase = true)) {
                    out += NoteTopic(id = "C${i + 1}", title = title, body = body)
                }
            }
            if (out.isNotEmpty()) return out
        }
        // Long plain-Markdown fallback: split into readable ~2200-char cards at paragraph boundaries
        val clean = markdown.trim()
        if (clean.length <= 2400) return emptyList()
        val pages = mutableListOf<NoteTopic>()
        val paras = clean.split(Regex("""\n{2,}"""))
        val buf = StringBuilder()
        var pageNum = 1
        for (p in paras) {
            if (buf.isNotEmpty() && buf.length + p.length + 2 > 2200) {
                pages += NoteTopic(id = "P$pageNum", title = "Page $pageNum", body = buf.toString().trim())
                buf.clear()
                pageNum++
            }
            if (buf.isNotEmpty()) buf.append("\n\n")
            buf.append(p)
        }
        if (buf.isNotBlank()) {
            pages += NoteTopic(id = "P$pageNum", title = "Page $pageNum", body = buf.toString().trim())
        }
        return pages
    }

    fun quizzes(topic: NoteTopic, notePath: String): List<NoteQuiz> {
        val bolds = Regex("""\*\*([^*]{2,48})\*\*""")
            .findAll(topic.body)
            .map { it.groupValues[1].trim().trimEnd(':') }
            .filter { it.length in 2..40 && !it.contains('\n') }
            .distinct()
            .take(6)
            .toList()
        if (bolds.size < 2) return emptyList()
        val made = mutableListOf<NoteQuiz>()
        val sentences = topic.body.split(Regex("""(?<=[.!?])\s+"""))
        for (sentence in sentences) {
            if (made.size >= 2) break
            val term = Regex("""\*\*([^*]{2,48})\*\*""")
                .find(sentence)
                ?.groupValues
                ?.get(1)
                ?.trim()
                ?.trimEnd(':')
                ?: continue
            if (term !in bolds) continue
            val others = bolds.filter { it != term }.take(3)
            if (others.isEmpty()) continue
            val options = others.toMutableList()
            val at = kotlin.math.abs((topic.id + term).hashCode()) % (options.size + 1)
            options.add(at, term)
            val prompt = sentence
                .replace("**$term**", "____")
                .replace(Regex("""\*\*|\*|`"""), "")
                .trim()
            made += NoteQuiz(
                prompt = prompt.take(240),
                options = options,
                correctIndex = at,
                topicId = topic.id,
                notePath = notePath,
            )
        }
        return if (made.size >= 2) made else emptyList()
    }

    private fun indexOrder(markdown: String): List<String> {
        val heading = indexHeading.find(markdown) ?: return emptyList()
        val from = heading.range.last + 1
        val next = Regex("""^##\s""", RegexOption.MULTILINE).find(markdown, from)
        val section = markdown.substring(from, next?.range?.first ?: markdown.length)
        return topicId.findAll(section).map { it.value }.distinct().toList()
    }
}
