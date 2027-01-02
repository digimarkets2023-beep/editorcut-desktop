package app.editorcut.desktop.ui.video

import app.editorcut.desktop.core.designsystem.mascot.CuttoMood
import app.editorcut.desktop.core.designsystem.mascot.TaskDialog
import app.editorcut.desktop.core.designsystem.i18n.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import app.editorcut.desktop.ui.AlertDialog
import app.editorcut.desktop.core.designsystem.Button
import app.editorcut.desktop.core.designsystem.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import app.editorcut.desktop.core.designsystem.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import app.editorcut.desktop.core.designsystem.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.editorcut.desktop.core.photo.Layers
import app.editorcut.desktop.core.video.Clip
import app.editorcut.desktop.core.video.ExportFormat
import app.editorcut.desktop.core.video.ExportQuality
import app.editorcut.desktop.core.video.ExportResolution
import app.editorcut.desktop.core.video.ExportSettings
import app.editorcut.desktop.core.video.MusicItem
import app.editorcut.desktop.core.video.Timeline
import app.editorcut.desktop.core.video.Transition
import app.editorcut.desktop.core.video.TransitionKind
import app.editorcut.desktop.core.video.US_PER_SECOND
import app.editorcut.desktop.core.video.VideoText
import app.editorcut.desktop.core.video.formatTime
import app.editorcut.desktop.ui.EcIcons
import app.editorcut.desktop.ui.photo.ColourRow
import app.editorcut.desktop.ui.photo.FontPicker
import app.editorcut.desktop.ui.photo.SwitchLine
import app.editorcut.desktop.video.VideoEditorController
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@Composable
private fun Title(title: String, sub: String? = null) {
    Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
    if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(12.dp))
}

/** A slider with its label and value above it; letting go records one undo step. */
@Composable
private fun Labeled(label: String, value: String, v: Float, range: ClosedFloatingPointRange<Float>, c: VideoEditorController, enabled: Boolean = true, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Slider(
        value = v.coerceIn(range.start, range.endInclusive), onValueChange = onChange, onValueChangeFinished = { c.commit() },
        valueRange = range, enabled = enabled, modifier = Modifier.semantics { contentDescription = label }
    )
}

private fun secs(us: Long) = us.toFloat() / US_PER_SECOND
private fun us(s: Float) = (s * US_PER_SECOND).roundToLong()

// ---------------------------------------------------------------- transition

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TransitionPanel(c: VideoEditorController, clip: Clip) {
    val index = c.project.indexOf(clip.id)
    val before = c.project.clips.getOrNull(index - 1)
    Title(tr("Transition"), tr("From {0} into {1}", before?.name ?: "the clip before", clip.name))
    val current = clip.transition
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FilterChip(selected = current == null, onClick = { c.setTransition(clip.id, null) }, label = { Text(tr("None (cut)")) })
        TransitionKind.entries.forEach { k ->
            FilterChip(
                selected = current?.kind == k,
                onClick = { c.setTransition(clip.id, Transition(k, current?.durationUs ?: 500_000)) },
                label = { Text(tr(k.label)) }
            )
        }
    }
    if (current != null) {
        Spacer(Modifier.height(12.dp))
        val actual = c.project.transitionUs(index)
        Labeled(tr("Length"), formatTime(current.durationUs), secs(current.durationUs), 0.1f..3f, c) { v ->
            c.setTransition(clip.id, current.copy(durationUs = us(v)), live = true)
        }
        if (actual < current.durationUs) {
            Text(
                if (actual == 0L) tr("These clips are too short for a transition.") else tr("Shortened to {0}: a transition can take at most half of each clip.", formatTime(actual)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            tr("The two clips overlap for this long, so the video gets shorter by the same amount."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    Spacer(Modifier.height(16.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = { c.setAllTransitions(current) }, enabled = c.project.clips.size > 2) { Text(tr("Use at every cut")) }
        OutlinedButton(onClick = { c.setAllTransitions(null) }, enabled = c.project.clips.any { it.transition != null }) { Text(tr("Remove all")) }
    }
    Spacer(Modifier.height(16.dp))
    TextButton(onClick = { c.transitionFor = null }) { Text(tr("Done")) }
}

// ---------------------------------------------------------------- text

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TextPanel(c: VideoEditorController, t: VideoText) {
    Title(tr("Text"), tr("{0} to {1}", formatTime(t.startUs), formatTime(t.endUs)))
    OutlinedTextField(
        value = t.text,
        onValueChange = { v -> c.updateText(t.id, live = true) { it.copy(text = Layers.safeText(v)) } },
        label = { Text(tr("Text")) }, minLines = 2, maxLines = 6, modifier = Modifier.fillMaxWidth()
    )
    // Typing makes one undo step after a short pause, not one per letter.
    LaunchedEffect(t.id, t.text) { delay(700); c.commit() }
    Spacer(Modifier.height(8.dp))
    FontPicker(t.font) { f -> c.updateText(t.id) { it.copy(font = f) } }
    Spacer(Modifier.height(8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FilterChip(selected = t.bold, onClick = { c.updateText(t.id) { it.copy(bold = !t.bold) } }, label = { Text(tr("Bold"), fontWeight = FontWeight.Bold) })
        FilterChip(selected = t.italic, onClick = { c.updateText(t.id) { it.copy(italic = !t.italic) } }, label = { Text(tr("Italic")) })
    }
    Spacer(Modifier.height(8.dp))
    Labeled(tr("Size"), "${(t.scale * 100).roundToInt()}%", t.scale, 0.3f..4f, c) { v -> c.updateText(t.id, live = true) { it.copy(scale = v) } }
    Text(tr("Colour"), style = MaterialTheme.typography.labelLarge)
    Spacer(Modifier.height(4.dp))
    ColourRow(tr("Text colour"), t.color) { col -> c.updateText(t.id) { it.copy(color = col) } }
    SwitchLine(tr("Outline"), t.outline) { on -> c.updateText(t.id) { it.copy(outline = on) } }
    if (t.outline) ColourRow(tr("Outline colour"), t.outlineColor) { col -> c.updateText(t.id) { it.copy(outlineColor = col) } }
    SwitchLine(tr("Shadow"), t.shadow) { on -> c.updateText(t.id) { it.copy(shadow = on) } }
    Spacer(Modifier.height(8.dp))
    Text(tr("Place (or drag it on the picture)"), style = MaterialTheme.typography.labelLarge)
    Spacer(Modifier.height(4.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(tr("Top") to 0.15f, tr("Middle") to 0.5f, tr("Bottom") to 0.85f).forEach { (label, y) ->
            OutlinedButton(onClick = { c.updateText(t.id) { it.copy(x = 0.5f, y = y) } }) { Text(label) }
        }
    }
    Spacer(Modifier.height(12.dp))
    Labeled(tr("Shown for"), formatTime(t.durationUs), kotlin.math.sqrt(secs(t.durationUs)), kotlin.math.sqrt(0.5f)..kotlin.math.sqrt(60f), c) { v ->
        c.updateText(t.id, live = true) { it.copy(durationUs = us(v * v)) }
    }
    Labeled(tr("Fade in and out"), if (t.fadeUs == 0L) tr("None") else formatTime(t.fadeUs), secs(t.fadeUs), 0f..1f, c) { v ->
        c.updateText(t.id, live = true) { it.copy(fadeUs = us(v)) }
    }
    OutlinedButton(onClick = { c.updateText(t.id) { it.copy(startUs = c.positionUs) } }) { Text(tr("Start at playhead")) }
    Spacer(Modifier.height(16.dp))
    OutlinedButton(onClick = c::deleteSelected) {
        Icon(EcIcons.Delete, contentDescription = null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(tr("Delete text"))
    }
    Spacer(Modifier.height(8.dp))
    TextButton(onClick = { c.select(null) }) { Text(tr("Done")) }
}

// ---------------------------------------------------------------- music

@Composable
internal fun MusicPanel(c: VideoEditorController, m: MusicItem) {
    Title(m.name, tr("Music - starts at {0}", formatTime(m.startUs)))
    Labeled(tr("Volume"), "${(m.volume * 100).roundToInt()}%", m.volume, 0f..2f, c) { v -> c.updateMusic(m.id, live = true) { it.copy(volume = v) } }
    Labeled(tr("Fade in"), if (m.fadeInUs == 0L) tr("None") else formatTime(m.fadeInUs), secs(m.fadeInUs), 0f..5f, c) { v ->
        c.updateMusic(m.id, live = true) { it.copy(fadeInUs = us(v)) }
    }
    Labeled(tr("Fade out"), if (m.fadeOutUs == 0L) tr("None") else formatTime(m.fadeOutUs), secs(m.fadeOutUs), 0f..5f, c) { v ->
        c.updateMusic(m.id, live = true) { it.copy(fadeOutUs = us(v)) }
    }
    Spacer(Modifier.height(4.dp))
    Text(tr("Part used: {0} to {1} ({2})", formatTime(m.inUs), formatTime(m.outUs), formatTime(m.durationUs)), style = MaterialTheme.typography.labelLarge)
    RangeSlider(
        value = m.inUs.toFloat()..m.outUs.toFloat(),
        onValueChange = { r ->
            val i = r.start.roundToLong()
            val o = r.endInclusive.roundToLong().coerceAtLeast(i + Timeline.MIN_ITEM_US)
            c.updateMusic(m.id, live = true) { it.copy(inUs = i, outUs = o) }
        },
        onValueChangeFinished = { c.commit() },
        valueRange = 0f..m.sourceDurationUs.toFloat()
    )
    if (m.endUs > c.project.durationUs) {
        Text(tr("The end past the last clip is not used."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Spacer(Modifier.height(8.dp))
    OutlinedButton(onClick = { c.updateMusic(m.id) { it.copy(startUs = c.positionUs) } }) { Text(tr("Start at playhead")) }
    Spacer(Modifier.height(16.dp))
    OutlinedButton(onClick = c::deleteSelected) {
        Icon(EcIcons.Delete, contentDescription = null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(tr("Delete music"))
    }
    Spacer(Modifier.height(8.dp))
    TextButton(onClick = { c.select(null) }) { Text(tr("Done")) }
}

// ---------------------------------------------------------------- export

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExportDialog(c: VideoEditorController, onDismiss: () -> Unit, onExport: () -> Unit) {
    val s = c.exportSettings
    fun set(n: ExportSettings) { c.exportSettings = n }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Export video")) },
        text = {
            Column {
                Text(tr("Format"), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ExportFormat.entries.forEach { f -> FilterChip(selected = s.format == f, onClick = { set(s.copy(format = f)) }, label = { Text(tr(f.label)) }) }
                }
                Spacer(Modifier.height(8.dp))
                Text(tr("Size"), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ExportResolution.entries.forEach { r -> FilterChip(selected = s.resolution == r, onClick = { set(s.copy(resolution = r)) }, label = { Text(tr(r.label)) }) }
                }
                Spacer(Modifier.height(8.dp))
                Text(tr("Pictures per second"), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ExportSettings.FPS.forEach { f -> FilterChip(selected = s.fps == f, onClick = { set(s.copy(fps = f)) }, label = { Text("$f") }) }
                }
                Spacer(Modifier.height(8.dp))
                Text(tr("Quality"), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ExportQuality.entries.forEach { q -> FilterChip(selected = s.quality == q, onClick = { set(s.copy(quality = q)) }, label = { Text(tr(q.label)) }) }
                }
                Spacer(Modifier.height(12.dp))
                val (w, h) = s.frameSize(c.project)
                val seconds = c.project.durationUs / US_PER_SECOND.toDouble()
                val mb = (s.videoBitrate() * (if (s.format == ExportFormat.WebM) 0.6 else 1.0) + 192_000) * seconds / 8 / 1_000_000
                Text(
                    tr("{0} x {1} - {2} - about {3} MB", w, h, formatTime(c.project.durationUs), if (mb < 10) "%.1f".format(mb) else mb.roundToInt().toString()),
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    if (s.format == ExportFormat.Mp4) tr("MP4 plays almost everywhere. The computer's own video encoder is used, or Cisco's OpenH264 if you downloaded it in Settings.")
                    else tr("WebM is smaller and open, but some phones and TVs do not play it. Slower to make."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = { Button(onClick = onExport) { Text(tr("Export...")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } }
    )
}

@Composable
internal fun ExportProgress(c: VideoEditorController, progress: Float) {
    TaskDialog(tr("Making your video"), progress, CuttoMood.Cutting, note = tr("You can keep using other parts of the app."), onCancel = c::cancelExport)
}
