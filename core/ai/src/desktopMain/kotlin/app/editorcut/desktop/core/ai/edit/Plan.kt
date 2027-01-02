package app.editorcut.desktop.core.ai.edit

// Shared with the EditorCut Android app (same owner); in this project under Apache-2.0.

/** What a step works on. */
enum class Scope { WholePhoto, Area }

/** Everything AI Edit can do. The order here is the order in which steps run: repair first, enlarge last. */
enum class EditTool(val scope: Scope, val needsThing: Boolean = false, val needsColour: Boolean = false) {
    /** FBCNN: noise and blocks of old and much-copied photos. */
    Repair(Scope.WholePhoto),
    Unblur(Scope.WholePhoto),
    RemoveRain(Scope.WholePhoto),
    Colourise(Scope.WholePhoto),
    Erase(Scope.Area, needsThing = true),
    Recolour(Scope.Area, needsThing = true, needsColour = true),
    HideThing(Scope.Area, needsThing = true),
    BlurBackground(Scope.Area),
    Brighter(Scope.WholePhoto), Darker(Scope.WholePhoto), MoreContrast(Scope.WholePhoto), LessContrast(Scope.WholePhoto),
    Vivid(Scope.WholePhoto), Pale(Scope.WholePhoto), Warmer(Scope.WholePhoto), Cooler(Scope.WholePhoto),
    BlackWhite(Scope.WholePhoto), Sepia(Scope.WholePhoto),
    Sharpen(Scope.WholePhoto),
    CutOut(Scope.Area),
    TurnRight(Scope.WholePhoto), TurnLeft(Scope.WholePhoto), Mirror(Scope.WholePhoto), Square(Scope.WholePhoto),
    Enlarge(Scope.WholePhoto)
}

/** Colours a request can name. */
enum class Tint(val rgb: Int) {
    White(0xFFFFFF), Black(0x101010), Red(0xD93025), Blue(0x2F7DE1), Green(0x2E9E4F), Yellow(0xF6C12B), Orange(0xF28C28), Pink(0xEC6FA9),
    Purple(0x7C4DFF), Brown(0x8A5A34), Grey(0x8C8C93)
}

/** Which of the found things: "the man on the left", "the people in the background" (everyone but the main ones). */
enum class Where { Left, Right, Behind }

/**
 * One step. [thing]: the English name the object finder looks for ("person", "car"). [shown]: how the user called it.
 * [tint]: new colour, or the new background of [EditTool.CutOut] (null = see-through). [strength] 1..3.
 */
data class Step(val tool: EditTool, val thing: String? = null, val shown: String? = null, val tint: Tint? = null, val strength: Int = 2, val where: Where? = null)

/** What to ask the user when the request is not clear; never more than one. */
enum class Question { WhatToRemove, WhatToColour, WhichColour, NotUnderstood }

data class Plan(val steps: List<Step>, val question: Question? = null) {
    companion object {
        const val MAX_STEPS = 8

        /** Runs each tool once at most, in a sensible order, and never more than [MAX_STEPS]. */
        fun of(found: List<Step>, question: Question? = null): Plan {
            val steps = found.distinct().filterNot { one ->
                one.tool.needsThing && one.thing == null || one.tool.needsColour && one.tint == null ||
                    // "cut out" makes a blurred background pointless
                    one.tool == EditTool.BlurBackground && found.any { it.tool == EditTool.CutOut } ||
                    // colour and no colour at the same time: the one-colour look wins only if it was asked last
                    one.tool == EditTool.Colourise && found.lastOrNull { it.tool == EditTool.Colourise || it.tool == EditTool.BlackWhite }?.tool == EditTool.BlackWhite
            }.groupBy { Triple(it.tool, it.thing, it.where) }.map { (_, same) -> same.last() }.sortedBy { it.tool.ordinal }.take(MAX_STEPS)
            return Plan(steps, question.takeIf { steps.isEmpty() || question != Question.NotUnderstood })
        }
    }
}
