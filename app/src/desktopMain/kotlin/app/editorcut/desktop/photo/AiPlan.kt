package app.editorcut.desktop.photo

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.editorcut.desktop.core.ai.AiCancelledException
import app.editorcut.desktop.core.ai.AiEngine
import app.editorcut.desktop.core.ai.AiException
import app.editorcut.desktop.core.ai.AiModel
import app.editorcut.desktop.core.ai.edit.AiEditor
import app.editorcut.desktop.core.ai.edit.EditTool
import app.editorcut.desktop.core.ai.edit.NothingDone
import app.editorcut.desktop.core.ai.edit.Plan
import app.editorcut.desktop.core.ai.edit.Question
import app.editorcut.desktop.core.ai.edit.Step
import app.editorcut.desktop.core.ai.edit.Tint
import app.editorcut.desktop.core.designsystem.i18n.Tr
import app.editorcut.desktop.core.designsystem.i18n.tr
import app.editorcut.desktop.core.designsystem.i18n.trMessage
import app.editorcut.desktop.core.designsystem.mascot.Cheers
import app.editorcut.desktop.core.designsystem.mascot.CuttoMood
import app.editorcut.desktop.core.photo.Adjustments
import app.editorcut.desktop.core.photo.CropRect
import app.editorcut.desktop.core.photo.PhotoEdits
import app.editorcut.desktop.core.photo.PhotoGeometry
import app.editorcut.desktop.core.photo.Resize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A step of the plan on screen. [typed]: the thing was written by the user and still has to be looked up in the word table. */
data class PlannedStep(val id: Int, val step: Step, val state: State = State.Waiting, val nothing: NothingDone? = null, val typed: Boolean = false) {
    enum class State { Waiting, Running, Done, Skipped, Failed }

    /** Nothing missing (what to remove, which colour). */
    val complete: Boolean get() = !(step.tool.needsThing && step.thing.isNullOrBlank()) && !(step.tool.needsColour && step.tint == null)
}

/** "Tell the AI what you want": words in, a plan of steps the user can change, then the steps one by one. All on this computer. */
class AiPlan(private val scope: CoroutineScope, private val photo: PhotoEditorController, private val engine: AiEngine) {
    private val editor = AiEditor(engine)

    var request by mutableStateOf("")
        private set
    var steps by mutableStateOf<List<PlannedStep>>(emptyList())
        private set
    var question by mutableStateOf<Question?>(null)
        private set

    /** Models that must be downloaded before the plan can run. */
    var needs by mutableStateOf<List<AiModel>>(emptyList())
        private set
    var seconds by mutableStateOf(0)
        private set
    var askDownload by mutableStateOf(false)

    private var nextId = 1
    /** The wish the plan on screen was made from. */
    internal var planned = ""
        private set
    private var thinking: Job? = null

    /** Only the newest wish or answer counts: an older one still being worked out must not replace it. */
    private fun think(block: suspend () -> Unit) {
        thinking?.cancel()
        thinking = scope.launch { block() }
    }

    val busy: Boolean get() = photo.aiTask != null
    private val open get() = steps.filter { it.state == PlannedStep.State.Waiting || it.state == PlannedStep.State.Failed }
    val canRun: Boolean get() = !busy && photo.photo != null && open.isNotEmpty() && open.all { it.complete }

    fun type(text: String) { request = text.take(MAX_REQUEST) }

    fun plan(text: String = request) {
        type(text)
        val wish = request.trim()
        if (wish.isEmpty() || busy) return
        think {
            val plan = withContext(Dispatchers.Default) { AiEditor.planner.plan(wish, plannerLanguage(Tr.language)) }
            if (busy) return@think
            planned = wish
            question = plan.question
            steps = plan.steps.map { PlannedStep(nextId++, it) }
            estimate()
        }
    }

    /** The answer to "what should be removed?" or "what should get the new colour?". */
    fun answerThing(name: String) {
        val colour = question == Question.WhatToColour
        if (name.isBlank()) return
        think {
            val (known, tint) = withContext(Dispatchers.Default) { AiEditor.planner.thing(name) to AiEditor.planner.colourIn(planned) }
            add(Step(if (colour) EditTool.Recolour else EditTool.Erase, known, name.trim().take(40), tint = if (colour) tint ?: Tint.Blue else null))
        }
    }

    fun answerColour(tint: Tint) {
        think {
            val (thing, word) = withContext(Dispatchers.Default) { AiEditor.planner.thingIn(planned) } ?: return@think
            add(Step(EditTool.Recolour, thing, word, tint))
        }
    }

    fun add(step: Step) {
        if (busy || steps.size >= Plan.MAX_STEPS) return
        question = null
        // Enlarging stays last, so the other steps have less to do.
        val last = steps.lastOrNull { it.step.tool == EditTool.Enlarge && it.state == PlannedStep.State.Waiting }
        val new = PlannedStep(nextId++, step)
        steps = if (last == null || step.tool == EditTool.Enlarge) steps + new else steps - last + new + last
        estimate()
    }

    fun change(id: Int, typed: Boolean = false, by: (Step) -> Step) {
        if (busy) return
        steps = steps.map { if (it.id == id) PlannedStep(id, by(it.step), typed = typed || it.typed) else it }
        estimate()
    }

    fun rename(id: Int, name: String) = change(id, typed = true) { it.copy(thing = name.take(40).takeIf(String::isNotBlank), shown = name.take(40)) }
    fun remove(id: Int) { if (!busy) { steps = steps.filterNot { it.id == id }; estimate() } }

    fun move(id: Int, by: Int) {
        val from = steps.indexOfFirst { it.id == id }
        val to = from + by
        if (busy || from < 0 || to !in steps.indices) return
        steps = steps.toMutableList().apply { add(to, removeAt(from)) }
    }

    /** A new photo is there: the same plan can run again on it. */
    internal fun photoChanged() {
        steps = steps.map { it.copy(state = PlannedStep.State.Waiting, nothing = null) }
        estimate()
    }

    private val pixels: Long get() = photo.outputSize?.let { it.width.toLong() * it.height } ?: 1_000_000L

    /** Works out the time and the downloads again; cheap (only looks whether files are there). */
    fun estimate() {
        val list = open.map { it.step }
        seconds = list.sumOf { editor.seconds(it, pixels).toDouble() }.toInt().coerceAtLeast(1)
        needs = editor.missing(list, pixels)
    }

    fun run() {
        if (!canRun) return
        estimate()
        if (needs.isNotEmpty()) askDownload = true else start(emptyList())
    }

    fun downloadAndRun() {
        askDownload = false
        if (canRun) start(needs)
    }

    private fun start(downloads: List<AiModel>) {
        val todo = open.map { it.id }
        scope.launch {
            val began = photo.beginAi(tr("Downloading AI models").takeIf { downloads.isNotEmpty() } ?: tr("Editing your photo"), if (downloads.isNotEmpty()) CuttoMood.Downloading else CuttoMood.Thinking) ?: return@launch
            try {
                if (downloads.isNotEmpty()) {
                    val all = downloads.sumOf { it.size }.toFloat()
                    var before = 0L
                    downloads.forEach { m ->
                        withContext(Dispatchers.IO) { engine.store.download(m, progress = { p -> began.progress((before + m.size * p) / all) }, isCancelled = began.isCancelled) }
                        before += m.size
                    }
                    photo.refreshModels()
                }
                work(todo, began)
            } catch (e: AiCancelledException) {
                photo.message = tr("Stopped.")
            } catch (e: AiException) {
                photo.message = trMessage(e.message)
            } finally {
                steps = steps.map { if (it.state == PlannedStep.State.Running) it.copy(state = PlannedStep.State.Waiting) else it }
                photo.endAi(began)
                estimate()
            }
        }
    }

    private suspend fun work(todo: List<Int>, began: PhotoEditorController.AiRun) {
        val px = pixels
        val weight = todo.associateWith { id -> steps.first { it.id == id }.step.let { editor.seconds(it, px) } }
        val all = weight.values.sum().coerceAtLeast(0.01f)
        var done = 0f
        for ((i, id) in todo.withIndex()) {
            val now = steps.firstOrNull { it.id == id } ?: continue
            val step = if (!now.typed) now.step else withContext(Dispatchers.Default) { now.step.copy(thing = AiEditor.planner.thing(now.step.thing.orEmpty())) }
            mark(id, PlannedStep.State.Running)
            val own = weight.getValue(id)
            val base = done
            began.next(stepTitle(step), moodOf(step.tool), if (todo.size > 1) tr("Step {0} of {1}", i + 1, todo.size) else null)
            began.progress(base / all)
            try {
                val nothing = if (editor.needsPixels(step.tool)) {
                    photo.replacePicture(began, tr(AI_TOOL_NAMES.getValue(step.tool)), withColour = step.tool == EditTool.Colourise || step.tool == EditTool.CutOut && step.tint != null) { image ->
                        editor.run(step, image, progress = { began.progress((base + own * it.coerceIn(0f, 1f)) / all) }, isCancelled = began.isCancelled)
                    }.let { r ->
                        if (r.image == null) { mark(id, PlannedStep.State.Skipped, r.nothing); true } else { mark(id, PlannedStep.State.Done, r.nothing); false }
                    }
                } else {
                    photo.commit(simpleEdit(photo.edits, step) { e -> photo.sizeWith(e) })
                    mark(id, PlannedStep.State.Done)
                    false
                }
                if (!nothing && step.tool == EditTool.CutOut && step.tint == null) photo.keepSeeThrough()
            } catch (e: AiCancelledException) {
                mark(id, PlannedStep.State.Waiting)
                throw e
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                mark(id, PlannedStep.State.Failed)
                photo.message = tr("Not enough memory for this. Try a smaller photo.")
            } catch (e: Exception) {
                // One step that fails does not stop the others.
                mark(id, PlannedStep.State.Failed)
                photo.message = (e as? AiException)?.message?.let { m -> trMessage(m) } ?: tr("Did not work. Try Run again.")
            }
            done += own
            began.progress(done / all)
        }
        if (steps.any { it.id in todo && it.state == PlannedStep.State.Done }) { photo.message = tr("Done."); Cheers.done(tr("Done.")) }
    }

    private fun mark(id: Int, state: PlannedStep.State, nothing: NothingDone? = null) {
        steps = steps.map { if (it.id == id) it.copy(state = state, nothing = nothing) else it }
    }

    companion object {
        const val MAX_REQUEST = 500

        /** The word table uses the older names of two languages, like Android. */
        internal fun plannerLanguage(code: String) = when (code) { "he" -> "iw"; "id" -> "in"; else -> code.substringBefore('-') }

        internal fun moodOf(tool: EditTool): CuttoMood = when (tool) {
            EditTool.Erase, EditTool.HideThing -> CuttoMood.Erasing
            EditTool.CutOut, EditTool.BlurBackground, EditTool.Square -> CuttoMood.Cutting
            EditTool.Repair, EditTool.Unblur, EditTool.RemoveRain -> CuttoMood.Scanning
            else -> CuttoMood.Painting
        }

        /** Steps that are ordinary edits: nothing is calculated into the photo, and the sliders show them afterwards. */
        internal fun simpleEdit(e: PhotoEdits, step: Step, size: (PhotoEdits) -> PhotoGeometry.Size?): PhotoEdits {
            val s = step.strength.coerceIn(1, 3)
            fun adjust(change: (Adjustments) -> Adjustments) = e.copy(adjust = change(e.adjust))
            fun Float.up(by: Float) = (this + by * s).coerceIn(-1f, 1f)
            return when (step.tool) {
                EditTool.Brighter -> adjust { it.copy(exposure = it.exposure.up(0.1f), shadows = it.shadows.up(0.08f)) }
                EditTool.Darker -> adjust { it.copy(exposure = it.exposure.up(-0.12f)) }
                EditTool.MoreContrast -> adjust { it.copy(contrast = it.contrast.up(0.15f)) }
                EditTool.LessContrast -> adjust { it.copy(contrast = it.contrast.up(-0.15f)) }
                EditTool.Vivid -> adjust { it.copy(saturation = it.saturation.up(0.12f), vibrance = it.vibrance.up(0.15f)) }
                EditTool.Pale -> adjust { it.copy(saturation = it.saturation.up(-0.2f)) }
                EditTool.Warmer -> adjust { it.copy(temperature = it.temperature.up(0.18f)) }
                EditTool.Cooler -> adjust { it.copy(temperature = it.temperature.up(-0.18f)) }
                EditTool.BlackWhite -> e.copy(look = "mono", lookStrength = 1f)
                EditTool.Sepia -> e.copy(look = "sepia", lookStrength = 1f)
                EditTool.TurnRight -> e.rotateRight()
                EditTool.TurnLeft -> e.rotateLeft()
                EditTool.Mirror -> e.flipHorizontally()
                EditTool.Square -> {
                    val plain = e.copy(resize = e.resize.takeIf { it is Resize.Percent || it is Resize.LongSide })
                    val now = size(plain) ?: return e
                    val c = plain.crop
                    val w = c.width * minOf(1f, now.height.toFloat() / now.width)
                    val h = c.height * minOf(1f, now.width.toFloat() / now.height)
                    val x = (c.left + c.right - w) / 2; val y = (c.top + c.bottom - h) / 2
                    plain.copy(crop = CropRect(x, y, x + w, y + h))
                }
                else -> e
            }
        }
    }
}

/** English names of the tools; shown through tr(). */
internal val AI_TOOL_NAMES: Map<EditTool, String> = mapOf(
    EditTool.Repair to "Repair", EditTool.Unblur to "Remove blur", EditTool.RemoveRain to "Remove rain", EditTool.Colourise to "Add colour",
    EditTool.Erase to "Remove", EditTool.Recolour to "Change colour", EditTool.HideThing to "Blur", EditTool.BlurBackground to "Blur background",
    EditTool.Brighter to "Brighter", EditTool.Darker to "Darker", EditTool.MoreContrast to "More contrast", EditTool.LessContrast to "Less contrast",
    EditTool.Vivid to "Stronger colours", EditTool.Pale to "Softer colours", EditTool.Warmer to "Warmer", EditTool.Cooler to "Cooler",
    EditTool.BlackWhite to "Black and white", EditTool.Sepia to "Sepia", EditTool.Sharpen to "Sharpen", EditTool.CutOut to "Cut out",
    EditTool.TurnRight to "Turn right", EditTool.TurnLeft to "Turn left", EditTool.Mirror to "Mirror", EditTool.Square to "Crop to a square", EditTool.Enlarge to "Enlarge"
)

/** "Remove: car". */
internal fun stepTitle(s: Step): String = tr(AI_TOOL_NAMES.getValue(s.tool)) + (s.shown ?: s.thing)?.takeIf { it.isNotBlank() && s.tool.needsThing }?.let { ": $it" }.orEmpty()
