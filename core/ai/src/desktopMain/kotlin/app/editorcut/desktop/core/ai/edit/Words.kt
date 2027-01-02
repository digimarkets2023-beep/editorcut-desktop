package app.editorcut.desktop.core.ai.edit

// Shared with the EditorCut Android app (same owner); in this project under Apache-2.0.

import java.text.Normalizer

/** What a word in a request means. Things carry the English name for the object finder. */
enum class Idea(val thing: String? = null, val tint: Tint? = null) {
    // verbs
    Remove, CutOut, MakeBlur, Sharpen, Enlarge, Repair, Colourise, Brighter, Darker, Contrast, Vivid, Warmer, Cooler, Hide, Turn, Mirror, Square,
    // how
    Less, Left, Right, Old, Put, Make,
    // qualities and looks
    BlackWhite, Sepia, Blur, Colour,
    // things
    Background, Sky("sky"), People("person"), Face("face"), Car("car"), Text("text"), Wire("power line"), Rain, Scratch, Animal("dog"), Cat("cat"),
    Bird("bird"), Tree("tree"), Building("building"), Bag("bag"), Bottle("bottle"), Shirt("shirt"), Hair("hair"), Flower("flower"), Bin("trash can"),
    Sign("sign"), Plate("license plate"), Product, Shadow("shadow"), Water("water"), Grass("grass"), Glasses("glasses"), Bike("bicycle"),
    // colours
    White(tint = Tint.White), Black(tint = Tint.Black), Red(tint = Tint.Red), Blue(tint = Tint.Blue), Green(tint = Tint.Green), Yellow(tint = Tint.Yellow),
    Orange(tint = Tint.Orange), Pink(tint = Tint.Pink), Purple(tint = Tint.Purple), Brown(tint = Tint.Brown), Grey(tint = Tint.Grey)
}

/** An idea found in the request. */
data class Hit(val idea: Idea, val start: Int, val end: Int, val word: String)

class Words(lines: Sequence<String>) {
    private class Entry(val idea: Idea, val word: String, val whole: Boolean, val anywhere: Boolean)

    private val languages: Map<String, List<Entry>> = lines.filter { it.isNotBlank() && !it.startsWith("#") }.associate { line ->
        line.substringBefore('\t') to line.substringAfter('\t').split(';').flatMap { part ->
            val idea = Idea.valueOf(part.substringBefore(':'))
            part.substringAfter(':').split(',').map(String::trim).filter(String::isNotEmpty).map { raw ->
                val word = plain(raw.removePrefix("="))
                Entry(idea, word, raw.startsWith("="), word.any(::isUnspaced))
            }
        }.sortedByDescending { it.word.length } // "black and white" before "black"
    }

    /**
     * The ideas in [request], in the order they were said. The language is the one that explains most of the request (the
     * same letters mean different things: "sun" is a dog in Lithuanian); English words count in every language, because
     * people mix them in. [own] is the phone's language, which wins a tie.
     */
    fun find(request: String, own: String = "en"): List<Hit> = understand(request, own).second

    /** The language that explains the request best, and the ideas in it. */
    fun understand(request: String, own: String = "en"): Pair<String, List<Hit>> {
        val text = plain(request)
        val japanese = text.any { it in '\u3040'..'\u30FF' }
        val best = languages.filterKeys { !(japanese && it == "zh") }.maxByOrNull { (language, entries) ->
            search(text, entries, BooleanArray(text.length)).sumOf { it.weight } * 10 + (if (language == own) 6 else 0) + if (language == "en") 3 else 0
        }?.key ?: return "en" to emptyList()
        val taken = BooleanArray(text.length)
        val hits = search(text, languages.getValue(best), taken) + if (best == "en") emptyList() else search(text, languages["en"].orEmpty(), taken)
        return best to hits.map { it.hit }.sortedBy { it.start }
    }

    private class Match(val hit: Hit, val weight: Int)

    private fun search(text: String, entries: List<Entry>, taken: BooleanArray): List<Match> {
        val hits = mutableListOf<Match>()
        entries.forEach { e ->
            var at = text.indexOf(e.word)
            while (at >= 0) {
                val end = at + e.word.length
                val starts = e.anywhere || at == 0 || !isLetterLike(text[at - 1]) || attached(text, at)
                val ends = !e.whole || end == text.length || !isLetterLike(text[end])
                if (starts && ends && (at until end).none { taken[it] }) {
                    var stop = end
                    if (!e.anywhere) while (stop < text.length && isLetterLike(text[stop]) && !taken[stop]) stop++
                    for (i in at until stop) taken[i] = true
                    hits += Match(Hit(e.idea, at, stop, text.substring(at, stop)), if (e.anywhere) e.word.length * 3 else e.word.length)
                }
                at = text.indexOf(e.word, end)
            }
        }
        return hits
    }

    /** Arabic, Hebrew, Persian and Urdu write "the", "and", "with" onto the next word. */
    private fun attached(text: String, at: Int): Boolean {
        if (text[at] !in '\u0590'..'\u06FF') return false
        var from = at
        while (from > 0 && isLetterLike(text[from - 1])) from--
        return text.substring(from, at) in ATTACHED
    }

    companion object {
        private val ATTACHED = setOf("ال", "و", "وال", "بال", "ب", "لل", "ل", "ف", "ה", "ו", "את", "וה", "ב", "ל", "ול", "מה", "מ", "וב", "ומ", "ש", "שה", "מן ה")
        private val MARKS = Regex("[\\u0300-\\u036f\\u064b-\\u0652\\u0670\\u0640\\u05b0-\\u05c7]")

        /** Small letters, no accents, one kind of digits and letters. */
        fun plain(text: String): String {
            val open = Normalizer.normalize(text.lowercase(java.util.Locale.ROOT), Normalizer.Form.NFD).replace(MARKS, "")
            return Normalizer.normalize(open, Normalizer.Form.NFKC).lowercase(java.util.Locale.ROOT)
                .replace('ي', 'ی').replace('ك', 'ک').replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ى', 'ی').replace('ة', 'ه')
                .replace('ı', 'i').replace("ß", "ss").replace('đ', 'd').replace('ł', 'l').replace('ø', 'o').replace("æ", "ae")
        }

        internal fun isLetterLike(c: Char): Boolean = c.isLetterOrDigit() || Character.getType(c).let {
            it == Character.NON_SPACING_MARK.toInt() || it == Character.COMBINING_SPACING_MARK.toInt()
        } || c == '\u200d' || c == '\u200c'

        /** Chinese, Japanese, Thai, Lao, Khmer, Burmese: no spaces between words. */
        internal fun isUnspaced(c: Char): Boolean = c in '\u0E00'..'\u0EFF' || c in '\u1000'..'\u109F' || c in '\u1780'..'\u17FF' ||
            c in '\u3040'..'\u30FF' || c in '\u3400'..'\u9FFF' || c in '\uAC00'..'\uD7A3'
    }
}
