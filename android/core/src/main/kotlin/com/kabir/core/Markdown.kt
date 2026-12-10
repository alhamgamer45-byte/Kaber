package com.kabir.core

sealed interface Block {
    data class Heading(val level: Int, val text: String) : Block
    data class Paragraph(val text: String) : Block
    data class Bullet(val marker: String, val text: String) : Block
    data class Code(val language: String, val code: String) : Block
}

data class Span(val text: String, val bold: Boolean = false, val code: Boolean = false, val url: String? = null)

/** The small Markdown subset chat replies use. No HTML is ever interpreted. */
object Markdown {
    private val HEADING = Regex("""^(#{1,6})\s+(.*)""")
    private val BULLET = Regex("""^\s*([-*•]|\d+[.)])\s+(.*)""")
    private val INLINE = Regex("""\*\*(.+?)\*\*|`([^`]+)`|\[([^\]]+)]\((https?://[^\s)]+)\)|(https?://[^\s)\]]+)""")

    fun blocks(source: String): List<Block> {
        val out = mutableListOf<Block>()
        val paragraph = mutableListOf<String>()
        fun flush() {
            if (paragraph.isNotEmpty()) out += Block.Paragraph(paragraph.joinToString("\n"))
            paragraph.clear()
        }
        val lines = source.lines()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val heading = HEADING.find(line)
            val bullet = BULLET.find(line)
            when {
                line.trimStart().startsWith("```") -> {
                    flush()
                    val language = line.trim().removePrefix("```").trim()
                    val code = mutableListOf<String>()
                    while (++i < lines.size && !lines[i].trimStart().startsWith("```")) code += lines[i]
                    out += Block.Code(language, code.joinToString("\n"))
                }
                line.isBlank() -> flush()
                heading != null -> { flush(); out += Block.Heading(heading.groupValues[1].length, heading.groupValues[2]) }
                bullet != null -> {
                    flush()
                    val marker = bullet.groupValues[1].let { if (it.first().isDigit()) it else "•" }
                    out += Block.Bullet(marker, bullet.groupValues[2])
                }
                else -> paragraph += line
            }
            i++
        }
        flush()
        return out
    }

    fun spans(text: String): List<Span> {
        val out = mutableListOf<Span>()
        var last = 0
        for (m in INLINE.findAll(text)) {
            if (m.range.first > last) out += Span(text.substring(last, m.range.first))
            val g = m.groupValues
            out += when {
                g[1].isNotEmpty() -> Span(g[1], bold = true)
                g[2].isNotEmpty() -> Span(g[2], code = true)
                g[3].isNotEmpty() -> Span(g[3], url = g[4])
                else -> Span(g[5].trimEnd('.', ','), url = g[5].trimEnd('.', ','))
            }
            if (g[5].isNotEmpty() && g[5].trimEnd('.', ',') != g[5]) out += Span(g[5].substring(g[5].trimEnd('.', ',').length))
            last = m.range.last + 1
        }
        if (last < text.length) out += Span(text.substring(last))
        return out
    }
}
