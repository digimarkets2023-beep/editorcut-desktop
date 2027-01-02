package app.editorcut.desktop.core.documents

object PageRanges {
    private const val MAX_PAGES = 20_000

    /** One list of page positions (0 = first page) for each part; empty text = all pages; null = not understood. */
    fun parse(text: String, count: Int): List<List<Int>>? {
        // Every digit of every script counts (Arabic, Hindi, Tamil...), and so do their commas.
        val plain = text.map { if (it.isDigit()) ('0' + Character.digit(it, 10)) else it }.joinToString("").trim()
        if (plain.isEmpty()) return listOf((0 until count).toList())
        return plain.split(',', ';', '،', '、', '，').map(String::trim).filter(String::isNotEmpty).map { part ->
            val ends = part.split('-', '–', '—', '~').map { it.trim().toIntOrNull() ?: return null }
            if (ends.size > 2 || ends.any { it !in 1..count }) return null
            val from = ends.first() - 1
            val to = ends.last() - 1
            if (from <= to) (from..to).toList() else (from downTo to).toList()
        }.takeIf { parts -> parts.isNotEmpty() && parts.sumOf { it.size } <= MAX_PAGES }
    }
}
