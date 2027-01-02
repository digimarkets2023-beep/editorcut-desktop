package app.editorcut.desktop.core.ai.edit

// Shared with the EditorCut Android app (same owner); in this project under Apache-2.0.

import kotlin.math.max
import kotlin.math.min

/** Chooses among what the models offer. */
object PickMask {
    /**
     * Best outline first. The model offers four; the last one is the whole object, the others its parts. A tap on a
     * jacket should select the person: the whole object wins when the model is sure of it and it is not the entire
     * scene. (Tested on the 1.2.0 photo set: people, a car, a cup, a pylon, lettering on a wall.)
     */
    fun order(scores: FloatArray, areas: IntArray, byBox: Boolean): List<Int> {
        val byScore = scores.indices.sortedByDescending { scores[it] }
        if (byBox || scores.size < 4) return byScore
        val whole = scores.size - 1
        val part = byScore.first { it != whole }
        val isObject = scores[whole] >= 0.9f && areas[whole] <= max(1, areas[part]) * 8L
        return if (isObject) listOf(whole) + byScore.filter { it != whole } else byScore.filter { it != whole } + whole
    }

    /** Boxes worth outlining: clearly found compared to the best one, no two around the same thing. */
    fun boxes(found: List<Pair<Box, Float>>, atLeast: Float = 0.1f, most: Int = 30, share: Float = 0.45f): List<Box> {
        val sorted = found.sortedByDescending { it.second }
        val limit = max(atLeast, (sorted.firstOrNull()?.second ?: return emptyList()) * share)
        val out = mutableListOf<Box>()
        for ((b, score) in sorted) {
            if (score < limit || out.size == most) break
            if (b.width < 2 || b.height < 2) continue
            if (out.none { overlap(it, b) > 0.45f }) out += b
        }
        return out
    }

    private fun overlap(a: Box, b: Box): Float {
        val w = min(a.right, b.right) - max(a.left, b.left); val h = min(a.bottom, b.bottom) - max(a.top, b.top)
        if (w <= 0 || h <= 0) return 0f
        val both = w.toFloat() * h
        return both / (a.area + b.area - both)
    }

    /** Wires and the like: outlined by [Selection.thinLines] instead of the object model. */
    fun isThin(query: String) = Regex("\\b(wires?|cables?|power ?lines?|lines?|ropes?|strings?)\\b").containsMatchIn(query.lowercase())

    /** Writing: words differ a lot in size and style, so weaker finds count too. */
    fun isWriting(query: String) = Regex("\\b(text|writing|letters?|words?|captions?|watermarks?|graffiti)\\b").containsMatchIn(query.lowercase())

    /** The same thing found twice, or a part of something already found, is dropped. */
    fun withoutDoubles(all: List<Selection>): List<Selection> {
        val out = mutableListOf<Selection>()
        for (s in all.sortedByDescending { it.count() }) if (out.none { Selection.inside(it, s) > 0.7f }) out += s
        return out
    }

    /** Which [subjects] are people according to [person], plus people that are in no subject. */
    fun people(subjects: List<Selection>, person: Selection): List<Selection> {
        val chosen = subjects.filter { s ->
            val size = s.count()
            size > 0 && s.on.indices.count { s.on[it] != Selection.ZERO && person.on[it] != Selection.ZERO } >= size * 0.4f
        }
        var rest = person
        for (c in chosen) rest = rest.minus(c.grown(max(3f, min(person.width, person.height) * 0.02f)))
        val least = person.width.toLong() * person.height / 400
        val missed = rest.parts().takeWhile { it.count() >= least }
        return withoutDoubles(chosen + missed)
    }
}
