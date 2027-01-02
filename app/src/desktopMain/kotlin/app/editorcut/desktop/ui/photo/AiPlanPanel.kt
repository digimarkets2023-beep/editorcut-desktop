package app.editorcut.desktop.ui.photo

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.editorcut.desktop.core.ai.ModelStore
import app.editorcut.desktop.core.ai.edit.EditTool
import app.editorcut.desktop.core.ai.edit.NothingDone
import app.editorcut.desktop.core.ai.edit.Plan
import app.editorcut.desktop.core.ai.edit.Question
import app.editorcut.desktop.core.ai.edit.Step
import app.editorcut.desktop.core.ai.edit.Tint
import app.editorcut.desktop.core.ai.edit.Where
import app.editorcut.desktop.core.designsystem.Button
import app.editorcut.desktop.core.designsystem.OutlinedButton
import app.editorcut.desktop.core.designsystem.TextButton
import app.editorcut.desktop.core.designsystem.i18n.tr
import app.editorcut.desktop.photo.AI_TOOL_NAMES
import app.editorcut.desktop.photo.AiPlan
import app.editorcut.desktop.photo.PhotoEditorController
import app.editorcut.desktop.photo.PlannedStep
import app.editorcut.desktop.photo.stepTitle

internal val AI_EXAMPLES = listOf(
    "Remove the people in the background", "Make the sky blue and sharpen it",
    "Cut out the product and put it on white", "Fix this old photo, add colour and make it bigger"
)

/** The text box with examples; used on the Home screen and in the editor. [onPlan] runs on Enter and on the button. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RequestBox(p: AiPlan, modifier: Modifier = Modifier, onPlan: () -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = p.request, onValueChange = { p.type(it.replace('\n', ' ')) }, enabled = !p.busy, label = { Text(tr("What should change?")) },
            modifier = Modifier.fillMaxWidth(), maxLines = 4,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { if (p.request.isNotBlank()) onPlan() })
        )
        if (p.request.isBlank()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AI_EXAMPLES.forEach { e -> val text = tr(e); SuggestionChip(onClick = { p.type(text); onPlan() }, label = { Text(text, style = MaterialTheme.typography.bodySmall) }) }
        }
        Button(onClick = onPlan, enabled = !p.busy && p.request.isNotBlank()) { Text(tr("Make a plan")) }
    }
}

/** The whole tool in the editor's AI tab: request, one question if needed, the steps, Run. */
@Composable
internal fun AiPlanPanel(c: PhotoEditorController, p: AiPlan) {
    LaunchedEffect(c.outputSize, c.readyModels) { p.estimate() }
    Section(tr("Tell the AI what you want"), Icons.Outlined.Star)
    RequestBox(p, onPlan = { p.plan() })
    p.question?.let { Ask(p, it) }
    if (p.steps.isNotEmpty()) {
        Text(tr("Steps"), style = MaterialTheme.typography.titleSmall)
        p.steps.forEachIndexed { i, s -> key(s.id) { StepCard(p, s, i, p.steps.size) } }
    }
    if (p.steps.isNotEmpty() || p.question != null) AddStep(p)
    if (p.steps.any { it.state == PlannedStep.State.Waiting || it.state == PlannedStep.State.Failed }) {
        Note(if (p.seconds < 90) tr("Takes about {0} seconds on this computer", ((p.seconds + 4) / 5 * 5)) else tr("Takes about {0} minutes on this computer", (p.seconds + 59) / 60))
        if (p.needs.isNotEmpty()) Note(tr("Needs a one-time download of {0}", ModelStore.mb(p.needs.sumOf { it.size })))
        Button(onClick = p::run, enabled = p.canRun, modifier = Modifier.fillMaxWidth()) { Text(tr("Run")) }
    }
    if (p.askDownload) AlertDialog(
        onDismissRequest = { p.askDownload = false },
        title = { Text(tr("One-time download")) },
        text = {
            Text(
                tr("These steps need AI models that are not on this computer yet ({0}). They are downloaded once and then work without internet. Your photo is never uploaded.", ModelStore.mb(p.needs.sumOf { it.size })) +
                    "\n\n" + p.needs.joinToString("\n") { "${tr(it.title)} - ${ModelStore.mb(it.size)} - ${it.licence}" }
            )
        },
        confirmButton = { Button(onClick = p::downloadAndRun) { Text(tr("Download and run")) } },
        dismissButton = { TextButton(onClick = { p.askDownload = false }) { Text(tr("Cancel")) } }
    )
}

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Ask(p: AiPlan, q: Question) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(12.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            tr(when (q) {
                Question.WhatToRemove -> "What should be removed?"
                Question.WhatToColour -> "What should get the new colour?"
                Question.WhichColour -> "Which colour?"
                Question.NotUnderstood -> "I did not understand that. Try other words, or add steps yourself."
            }), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer
        )
        when (q) {
            Question.WhatToRemove, Question.WhatToColour -> {
                var name by remember(q) { mutableStateOf("") }
                ThingField(name, { name = it }) { p.answerThing(name) }
                Button(onClick = { p.answerThing(name) }, enabled = name.isNotBlank()) { Text(tr("OK")) }
            }
            Question.WhichColour -> Swatches(null, seeThrough = false) { t -> t?.let(p::answerColour) }
            Question.NotUnderstood -> Unit
        }
    }
}

@Composable
private fun ThingField(value: String, onChange: (String) -> Unit, onDone: () -> Unit = {}) {
    OutlinedTextField(
        value, { onChange(it.replace('\n', ' ').take(40)) }, singleLine = true, label = { Text(tr("For example: car")) }, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { onDone() })
    )
}

private val TINT_NAMES = mapOf(
    Tint.White to "White", Tint.Black to "Black", Tint.Red to "Red", Tint.Blue to "Blue", Tint.Green to "Green", Tint.Yellow to "Yellow",
    Tint.Orange to "Orange", Tint.Pink to "Pink", Tint.Purple to "Purple", Tint.Brown to "Brown", Tint.Grey to "Grey"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Swatches(now: Tint?, seeThrough: Boolean, onPick: (Tint?) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (seeThrough) FilterChip(selected = now == null, onClick = { onPick(null) }, label = { Text(tr("See-through")) })
        Tint.entries.forEach { t ->
            val name = tr(TINT_NAMES.getValue(t))
            val on = t == now
            Box(
                Modifier.size(30.dp).clip(CircleShape).background(Color(0xFF000000 or t.rgb.toLong()))
                    .border(if (on) 3.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                    .clickable { onPick(t) }.semantics { contentDescription = name; selected = on }
            )
        }
    }
}

private val WITH_STRENGTH = setOf(
    EditTool.Brighter, EditTool.Darker, EditTool.MoreContrast, EditTool.LessContrast, EditTool.Vivid, EditTool.Pale, EditTool.Warmer, EditTool.Cooler,
    EditTool.Sharpen, EditTool.BlurBackground
)

private fun whereName(w: Where) = when (w) { Where.Left -> "on the left"; Where.Right -> "on the right"; Where.Behind -> "in the background" }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepCard(p: AiPlan, s: PlannedStep, index: Int, count: Int) {
    val step = s.step
    val hasOptions = step.tool in WITH_STRENGTH || step.tool.needsThing || step.tool.needsColour || step.tool == EditTool.CutOut
    var open by remember { mutableStateOf(!s.complete) }
    val title = stepTitle(step)
    Column(Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp))) {
        Row(
            Modifier.fillMaxWidth().then(if (hasOptions) Modifier.clickable { open = !open } else Modifier).padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            when (s.state) {
                PlannedStep.State.Done -> Icon(Icons.Outlined.Check, tr("Done"), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                PlannedStep.State.Failed, PlannedStep.State.Skipped -> Icon(Icons.Outlined.Warning, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                else -> Text("${index + 1}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(title, style = MaterialTheme.typography.bodyMedium)
                val extra = listOfNotNull(
                    step.where?.let { tr(whereName(it)) },
                    step.tint?.let { tr(TINT_NAMES.getValue(it)) } ?: tr("See-through").takeIf { step.tool == EditTool.CutOut },
                    step.strength.takeIf { step.tool in WITH_STRENGTH }?.let { tr(STRENGTHS[it.coerceIn(1, 3) - 1]) }
                ).joinToString(", ")
                if (extra.isNotEmpty()) Note(extra)
                when {
                    s.nothing == NothingDone.NotFound -> Note(tr("Not found in this photo"))
                    s.nothing == NothingDone.AlreadyLarge -> Note(tr("Already large: details made crisper"))
                    s.state == PlannedStep.State.Failed -> Text(tr("Did not work. Try Run again."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
            SmallButton(Icons.Outlined.KeyboardArrowUp, tr("Earlier"), index > 0 && !p.busy) { p.move(s.id, -1) }
            SmallButton(Icons.Outlined.KeyboardArrowDown, tr("Later"), index < count - 1 && !p.busy) { p.move(s.id, 1) }
            SmallButton(Icons.Outlined.Close, tr("Remove step"), !p.busy) { p.remove(s.id) }
        }
        if (open && hasOptions && !p.busy) Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (step.tool.needsThing) {
                ThingField(step.shown ?: step.thing.orEmpty(), { p.rename(s.id, it) })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Where.entries.forEach { w -> FilterChip(selected = step.where == w, onClick = { p.change(s.id) { it.copy(where = if (it.where == w) null else w) } }, label = { Text(tr(whereName(w))) }) }
                }
            }
            if (step.tool.needsColour || step.tool == EditTool.CutOut) {
                Note(tr(if (step.tool == EditTool.CutOut) "New background" else "New colour"))
                Swatches(step.tint, seeThrough = step.tool == EditTool.CutOut) { t -> p.change(s.id) { it.copy(tint = t) } }
            }
            if (step.tool in WITH_STRENGTH) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                STRENGTHS.forEachIndexed { i, name -> FilterChip(selected = step.strength == i + 1, onClick = { p.change(s.id) { it.copy(strength = i + 1) } }, label = { Text(tr(name)) }) }
            }
        }
    }
}

private val STRENGTHS = listOf("Weak", "Normal", "Strong")

@Composable
private fun SmallButton(icon: androidx.compose.ui.graphics.vector.ImageVector, name: String, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick, Modifier.size(32.dp), enabled) { Icon(icon, name, Modifier.size(18.dp)) }
}

@Composable
private fun AddStep(p: AiPlan) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, enabled = !p.busy && p.steps.size < Plan.MAX_STEPS) { Text(tr("Add a step")) }
        DropdownMenu(open, { open = false }) {
            EditTool.entries.forEach { t ->
                DropdownMenuItem(text = { Text(tr(AI_TOOL_NAMES.getValue(t))) }, onClick = { open = false; p.add(Step(t, tint = if (t.needsColour) Tint.Blue else null)) })
            }
        }
    }
}
