package app.editorcut.desktop.core.ai.edit

// Shared with the EditorCut Android app (same owner); in this project under Apache-2.0.

import java.util.Locale

class ClipWords(merges: Sequence<String>) {

    private val ranks = HashMap<String, Int>()
    private val ids = HashMap<String, Int>()
    private val byteChars: Array<String>
    private val start: Int
    private val end: Int

    init {
        val order = (33..126) + (161..172) + (174..255)
        val chars = arrayOfNulls<String>(256)
        order.forEach { chars[it] = it.toChar().toString() }
        var extra = 0
        val all = order.toMutableList()
        for (b in 0..255) if (chars[b] == null) {
            chars[b] = (256 + extra++).toChar().toString()
            all += b
        }
        byteChars = Array(256) { chars[it]!! }
        var next = 0
        all.forEach { ids[byteChars[it]] = next++ }
        all.forEach { ids[byteChars[it] + END] = next++ }
        merges.filter { it.isNotEmpty() }.forEachIndexed { i, line ->
            ranks[line] = i
            ids[line.replace(" ", "")] = next++
        }
        start = next
        end = next + 1
    }

    /** Token numbers of [text] (start and end marks included), at most [max]. */
    fun encode(text: String, max: Int = 16): IntArray {
        val out = mutableListOf(start)
        for (word in WORD.findAll(text.lowercase(Locale.ROOT)).map { it.value }) {
            val parts = word.toByteArray(Charsets.UTF_8).map { byteChars[it.toInt() and 0xFF] }.toMutableList()
            parts[parts.lastIndex] = parts.last() + END
            while (parts.size > 1) {
                var best = Int.MAX_VALUE; var at = -1
                for (i in 0 until parts.lastIndex) {
                    val r = ranks[parts[i] + " " + parts[i + 1]] ?: continue
                    if (r < best) { best = r; at = i }
                }
                if (at < 0) break
                parts[at] = parts[at] + parts[at + 1]
                parts.removeAt(at + 1)
            }
            parts.forEach { p -> ids[p]?.let { out += it } }
        }
        return (if (out.size > max - 1) out.subList(0, max - 1) else out).toIntArray() + end
    }

    private companion object {
        const val END = "</w>"
        val WORD = Regex("'s|'t|'re|'ve|'m|'ll|'d|\\p{L}+|\\p{N}|[^\\s\\p{L}\\p{N}]+")
    }
}
