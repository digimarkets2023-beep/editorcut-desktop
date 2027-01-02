package app.editorcut.desktop.core.ai.edit

// Shared with the EditorCut Android app (same owner); in this project under Apache-2.0.

class Planner(private val words: Words) {

    fun plan(request: String, language: String = "en"): Plan {
        val text = Words.plain(request.take(MAX_REQUEST))
        val (spoken, found) = words.understand(text, language)
        val all = startsOfWishes(found)
        if (all.isEmpty()) return Plan(emptyList(), Question.NotUnderstood)
        val steps = mutableListOf<Step>()
        var question: Question? = null
        var carried: Idea? = null // "remove the people and the car": the verb counts for both
        clauses(text, all, spoken in VERB_LAST).forEach { (from, to, hits) ->
            val made = clause(text.substring(from, to), hits.map { it.copy(start = it.start - from, end = it.end - from) }, carried)
            steps += made.steps
            question = question ?: made.question
            carried = made.verb
        }
        // "cut out the product and put it on white": the colour belongs to the new background
        val cut = steps.indexOfLast { it.tool == EditTool.CutOut }
        if (cut >= 0 && steps[cut].tint == null) {
            val put = all.firstOrNull { it.idea == Idea.Put }
            val colour = all.firstOrNull { it.idea.tint != null && (put == null || put.start < it.start || sameSentenceNear(put, it)) && !steps.any { s -> s.tool == EditTool.Recolour && s.tint == it.idea.tint } }
            if (colour != null) steps[cut] = steps[cut].copy(tint = colour.idea.tint)
        }
        val plan = Plan.of(steps, question)
        return if (plan.steps.isEmpty() && plan.question == null) plan.copy(question = Question.NotUnderstood) else plan
    }

    /** English name for what the user called a thing; their own word if nobody listed it. */
    fun thing(name: String): String = words.find(name).firstOrNull { it.idea.thing != null }?.idea?.thing ?: Words.plain(name).trim().take(40)

    fun colourIn(request: String): Tint? = words.find(request).firstNotNullOfOrNull { it.idea.tint }

    /** The thing named in [request] and the word used for it. */
    fun thingIn(request: String): Pair<String, String>? = words.find(request).firstOrNull { it.idea.thing != null }?.let { it.idea.thing!! to it.word }

    private fun Hit.isThing() = idea.thing != null || idea == Idea.Background

    /** "remove the car and put / colour the sky blue": after another wish, "put" or "colour" before a thing starts a new one. */
    private fun startsOfWishes(hits: List<Hit>): List<Hit> = hits.mapIndexed { i, hit ->
        val earlier = hits.take(i)
        val starts = (hit.idea == Idea.Put || hit.idea == Idea.Colour) && hits.getOrNull(i + 1)?.isThing() == true &&
            hits.getOrNull(i + 2)?.idea?.tint != null && earlier.any { it.idea in VERBS } && earlier.any { it.isThing() }
        if (starts) hit.copy(idea = Idea.Make) else hit
    }

    private fun sameSentenceNear(a: Hit, b: Hit) = kotlin.math.abs(a.start - b.start) < 40

    private class Made(val steps: List<Step>, val question: Question?, val verb: Idea?)

    private data class Clause(val from: Int, val to: Int, val hits: List<Hit>)

    /** Parts between commas, full stops and "and" words that stand between two ideas. */
    private fun clauses(text: String, hits: List<Hit>, verbLast: Boolean): List<Clause> {
        val cuts = mutableListOf(0)
        text.forEachIndexed { i, c -> if (c in BREAKS) cuts += i + 1 }
        cuts += text.length
        val parts = cuts.zipWithNext().filter { (a, b) -> a < b }
        return parts.map { (a, b) -> Clause(a, b, hits.filter { it.start in a until b }) }.filter { it.hits.isNotEmpty() }.flatMap { atVerbs(it, verbLast) }
    }

    /** "make the sky blue and sharpen it" has two verbs: split before the second one (or after the first, where verbs come last). */
    private fun atVerbs(clause: Clause, verbLast: Boolean): List<Clause> {
        val doing = clause.hits.filter { it.idea in VERBS || it.idea == Idea.Make }
        val verbsFirst = !verbLast && clause.hits.first().let { it.idea in VERBS || it.idea == Idea.Make }
        if (!verbsFirst && doing.isNotEmpty()) {
            // "車を消して空を青く": a wish may follow the last verb
            val (before, after) = clause.hits.partition { it.start <= doing.last().start }
            val whole = before.any { it.isThing() } && after.any { it.isThing() } && after.any { it.idea.tint != null }
            if (whole) return atVerbs(Clause(clause.from, after.first().start, before), verbLast) + Clause(after.first().start, clause.to, after)
        }
        if (doing.size < 2) return listOf(clause)
        val out = mutableListOf<Clause>()
        var rest = clause.hits
        var from = clause.from
        doing.dropLast(1).forEachIndexed { i, verb ->
            val next = doing[i + 1]
            val (mine, later) = if (verbsFirst) rest.partition { it.start < next.start } else rest.partition { it.start <= verb.start }
            val at = later.firstOrNull()?.start ?: clause.to
            if (mine.isNotEmpty()) out += Clause(from, at, mine)
            from = at
            rest = later
        }
        if (rest.isNotEmpty()) out += Clause(from, clause.to, rest)
        return out
    }

    private fun clause(text: String, hits: List<Hit>, carried: Idea?): Made {
        val ideas = hits.map { it.idea }
        fun has(i: Idea) = i in ideas
        val steps = mutableListOf<Step>()
        var question: Question? = null
        val things = hits.filter { it.idea.thing != null }
        val colour = ideas.firstOrNull { it.tint != null }?.tint
        val less = has(Idea.Less)
        val strong = if (STRONG.any { text.contains(it) }) 3 else 2
        val where = when {
            has(Idea.Turn) -> null
            has(Idea.Left) -> Where.Left
            has(Idea.Right) -> Where.Right
            has(Idea.Background) -> Where.Behind
            else -> null
        }
        fun on(tool: EditTool, tint: Tint? = null) = things.forEach { steps += Step(tool, it.idea.thing, it.word, tint, where = where) }

        val onlyThings = ideas.none { it in VERBS || it == Idea.Make } && things.isNotEmpty() && colour == null && !has(Idea.Blur) && !has(Idea.BlackWhite)
        val removing = has(Idea.Remove) || (onlyThings && carried == Idea.Remove) || (less && (things.isNotEmpty() || has(Idea.Rain) || has(Idea.Blur)))
        val hiding = has(Idea.Hide) || ((has(Idea.MakeBlur) || has(Idea.Blur)) && things.isNotEmpty() && !removing && !has(Idea.Background)) ||
            (onlyThings && (carried == Idea.Hide || carried == Idea.MakeBlur))

        when {
            removing -> {
                when {
                    has(Idea.Background) -> steps += Step(EditTool.CutOut)
                    has(Idea.Rain) -> steps += Step(EditTool.RemoveRain)
                    has(Idea.Blur) || has(Idea.MakeBlur) -> steps += Step(EditTool.Unblur)
                    has(Idea.Scratch) -> steps += Step(EditTool.Repair)
                    things.isNotEmpty() -> on(EditTool.Erase)
                    has(Idea.Colour) || has(Idea.Colourise) -> steps += Step(EditTool.BlackWhite)
                    else -> {
                        // A word nobody listed: the object finder knows thousands of English things.
                        val own = englishThing(text, hits)
                        if (own != null) steps += Step(EditTool.Erase, own, own) else question = Question.WhatToRemove
                    }
                }
                if (things.isNotEmpty() && has(Idea.Background) && !has(Idea.CutOut)) {
                    // "remove the people in the background" means the people, not the background
                    steps.clear()
                    on(EditTool.Erase)
                }
            }
            hiding && things.isNotEmpty() -> on(EditTool.HideThing)
            (has(Idea.MakeBlur) || has(Idea.Blur)) && has(Idea.Background) -> steps += Step(EditTool.BlurBackground)
            has(Idea.CutOut) -> steps += Step(EditTool.CutOut, tint = colour.takeIf { has(Idea.Background) || has(Idea.Put) })
            has(Idea.Background) && colour != null -> steps += Step(EditTool.CutOut, tint = colour)
            has(Idea.Put) && colour != null && things.isEmpty() && !has(Idea.BlackWhite) -> steps += Step(EditTool.CutOut, tint = colour)
            things.isNotEmpty() && colour != null -> on(EditTool.Recolour, colour)
            // "unblur", "my photo is blurry"; but "make it blurred" is not a wish for a clear photo
            has(Idea.Blur) && (has(Idea.Repair) || has(Idea.Sharpen) || !has(Idea.Make)) -> steps += Step(EditTool.Unblur)
            // "make the sky nicer" has no colour: ask
            things.isNotEmpty() && has(Idea.Colour) -> question = Question.WhichColour
        }
        if (!removing) {
            if (has(Idea.Repair) || has(Idea.Scratch) || (has(Idea.Old) && ideas.size == 1)) if (!has(Idea.Blur)) steps += Step(EditTool.Repair)
            if (has(Idea.Colourise) && things.isEmpty() && colour == null) steps += Step(EditTool.Colourise)
            if (has(Idea.Sharpen) && !has(Idea.Blur)) steps += Step(EditTool.Sharpen, strength = strong)
            if (has(Idea.Enlarge)) steps += Step(EditTool.Enlarge)
            if (has(Idea.BlackWhite)) steps += Step(EditTool.BlackWhite)
            if (has(Idea.Sepia)) steps += Step(EditTool.Sepia)
            if (has(Idea.Brighter)) steps += Step(if (less) EditTool.Darker else EditTool.Brighter, strength = strong)
            if (has(Idea.Darker)) steps += Step(if (less) EditTool.Brighter else EditTool.Darker, strength = strong)
            if (has(Idea.Contrast)) steps += Step(if (less) EditTool.LessContrast else EditTool.MoreContrast, strength = strong)
            if (has(Idea.Vivid)) steps += Step(if (less) EditTool.Pale else EditTool.Vivid, strength = strong)
            if (has(Idea.Warmer)) steps += Step(if (less) EditTool.Cooler else EditTool.Warmer, strength = strong)
            if (has(Idea.Cooler)) steps += Step(if (less) EditTool.Warmer else EditTool.Cooler, strength = strong)
            if (has(Idea.Turn) && (things.isEmpty() || colour == null)) steps += Step(if (has(Idea.Left)) EditTool.TurnLeft else EditTool.TurnRight)
            if (has(Idea.Mirror)) steps += Step(EditTool.Mirror)
            if (has(Idea.Square)) steps += Step(EditTool.Square)
        }
        if (steps.isEmpty() && question == null && colour != null && things.isEmpty()) question = Question.WhatToColour
        val verb = ideas.lastOrNull { it in VERBS } ?: carried.takeIf { onlyThings }
        return Made(steps, question, verb)
    }

    /** The English words right after "remove", without "the", "my", "from the photo"... */
    private fun englishThing(text: String, hits: List<Hit>): String? {
        val verb = hits.firstOrNull { it.idea == Idea.Remove } ?: return null
        val rest = text.substring(verb.end).split(Regex("[^a-z]+")).filter { it.isNotEmpty() }
        val name = rest.dropWhile { it in FILLERS }.takeWhile { it !in ENDS }.filterNot { it in FILLERS }.take(3)
        return name.joinToString(" ").takeIf { it.length >= 3 && text.all { c -> c.code < 128 } && ENGLISH_VERBS.any { v -> verb.word.startsWith(v) } }
    }

    private companion object {
        const val MAX_REQUEST = 500
        const val BREAKS = ",.;:!?\n،؛۔、。；：！？।·｡"
        val VERBS = setOf(
            Idea.Remove, Idea.CutOut, Idea.MakeBlur, Idea.Sharpen, Idea.Enlarge, Idea.Repair, Idea.Colourise, Idea.Brighter, Idea.Darker, Idea.Contrast, Idea.Vivid,
            Idea.Warmer, Idea.Cooler, Idea.Hide, Idea.Turn, Idea.Mirror, Idea.Square, Idea.BlackWhite, Idea.Sepia
        )
        /** Languages that put the verb after the thing. */
        val VERB_LAST = setOf("hi", "bn", "mr", "gu", "pa", "ta", "te", "kn", "ml", "or", "ur", "fa", "ja", "ko", "tr", "kk")
        val STRONG = listOf("much ", "very ", "a lot", "strong", "बहुत", "muy ", "mucho", "جدا", "もっと", "とても", "மிகவும்")
        val FILLERS = setOf("the", "a", "an", "my", "this", "that", "these", "those", "all", "of", "any", "some", "please", "out", "away", "off", "everything", "it")
        val ENDS = setOf("from", "in", "on", "at", "and", "then", "behind", "near", "next", "so", "to", "with", "photo", "picture", "image")
        val ENGLISH_VERBS = listOf("remov", "delet", "eras", "get", "take", "clean", "without")
    }
}
