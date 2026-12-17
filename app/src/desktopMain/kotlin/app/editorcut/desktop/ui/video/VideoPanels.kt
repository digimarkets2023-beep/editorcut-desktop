package app.editorcut.desktop.ui.video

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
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
    Title("Transition", "From ${before?.name ?: "the clip before"} into ${clip.name}")
    val current = clip.transition
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FilterChip(selected = current == null, onClick = { c.setTransition(clip.id, null) }, label = { Text("None (cut)") })
        TransitionKind.entries.forEach { k ->
            FilterChip(
                selected = current?.kind == k,
                onClick = { c.setTransition(clip.id, Transition(k, current?.durationUs ?: 500_000)) },
                label = { Text(k.label) }
            )
        }
    }
    if (current != null) {
        Spacer(Modifier.height(12.dp))
        val actual = c.project.transitionUs(index)
        Labeled("Length", formatTime(current.durationUs), secs(current.durationUs), 0.1f..3f, c) { v ->
            c.setTransition(clip.id, current.copy(durationUs = us(v)), live = true)
        }
        if (actual < current.durationUs) {
            Text(
                if (actual == 0L) "These clips are too short for a transition." else "Shortened to ${formatTime(actual)}: a transition can take at most half of each clip.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "The two clips overlap for this long, so the video gets shorter by the same amount.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    Spacer(Modifier.height(16.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = { c.setAllTransitions(current) }, enabled = c.project.clips.size > 2) { Text("Use at every cut") }
        OutlinedButton(onClick = { c.setAllTransitions(null) }, enabled = c.project.clips.any { it.transition != null }) { Text("Remove all") }
    }
    Spacer(Modifier.height(16.dp))
    TextButton(onClick = { c.transitionFor = null }) { Text("Done") }
}

// ---------------------------------------------------------------- text

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TextPanel(c: VideoEditorController, t: VideoText) {
    Title("Text", "${formatTime(t.startUs)} to ${formatTime(t.endUs)}")
    OutlinedTextField(
        value = t.text,
        onValueChange = { v -> c.updateText(t.id, live = true) { it.copy(text = Layers.safeText(v)) } },
        label = { Text("Text") }, minLines = 2, maxLines = 6, modifier = Modifier.fillMaxWidth()
    )
    // Typing makes one undo step after a short pause, not one per letter.
    LaunchedEffect(t.id, t.text) { delay(700); c.commit() }
    Spacer(Modifier.height(8.dp))
    FontPicker(t.font) { f -> c.updateText(t.id) { it.copy(font = f) } }
    Spacer(Modifier.height(8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FilterChip(selected = t.bold, onClick = { c.updateText(t.id) { it.copy(bold = !t.bold) } }, label = { Text("Bold", fontWeight = FontWeight.Bold) })
        FilterChip(selected = t.italic, onClick = { c.updateText(t.id) { it.copy(italic = !t.italic) } }, label = { Text("Italic") })
    }
    Spacer(Modifier.height(8.dp))
    Labeled("Size", "${(t.scale * 100).roundToInt()}%", t.scale, 0.3f..4f, c) { v -> c.updateText(t.id, live = true) { it.copy(scale = v) } }
    Text("Colour", style = MaterialTheme.typography.labelLarge)
    Spacer(Modifier.height(4.dp))
    ColourRow("Text colour", t.color) { col -> c.updateText(t.id) { it.copy(color = col) } }
    SwitchLine("Outline", t.outline) { on -> c.updateText(t.id) { it.copy(outline = on) } }
    if (t.outline) ColourRow("Outline colour", t.outlineColor) { col -> c.updateText(t.id) { it.copy(outlineColor = col) } }
    SwitchLine("Shadow", t.shadow) { on -> c.updateText(t.id) { it.copy(shadow = on) } }
    Spacer(Modifier.height(8.dp))
    Text("Place (or drag it on the picture)", style = MaterialTheme.typography.labelLarge)
    Spacer(Modifier.height(4.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("Top" to 0.15f, "Middle" to 0.5f, "Bottom" to 0.85f).forEach { (label, y) ->
            OutlinedButton(onClick = { c.updateText(t.id) { it.copy(x = 0.5f, y = y) } }) { Text(label) }
        }
    }
    Spacer(Modifier.height(12.dp))
    Labeled("Shown for", formatTime(t.durationUs), kotlin.math.sqrt(secs(t.durationUs)), kotlin.math.sqrt(0.5f)..kotlin.math.sqrt(60f), c) { v ->
        c.updateText(t.id, live = true) { it.copy(durationUs = us(v * v)) }
    }
    Labeled("Fade in and out", if (t.fadeUs == 0L) "None" else formatTime(t.fadeUs), secs(t.fadeUs), 0f..1f, c) { v ->
        c.updateText(t.id, live = true) { it.copy(fadeUs = us(v)) }
    }
    OutlinedButton(onClick = { c.updateText(t.id) { it.copy(startUs = c.positionUs) } }) { Text("Start at playhead") }
    Spacer(Modifier.height(16.dp))
    OutlinedButton(onClick = c::deleteSelected) {
        Icon(EcIcons.Delete, contentDescription = null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Delete text")
    }
    Spacer(Modifier.height(8.dp))
    TextButton(onClick = { c.select(null) }) { Text("Done") }
}

// ---------------------------------------------------------------- music

@Composable
internal fun MusicPanel(c: VideoEditorController, m: MusicItem) {
    Title(m.name, "Music - starts at ${formatTime(m.startUs)}")
    Labeled("Volume", "${(m.volume * 100).roundToInt()}%", m.volume, 0f..2f, c) { v -> c.updateMusic(m.id, live = true) { it.copy(volume = v) } }
    Labeled("Fade in", if (m.fadeInUs == 0L) "None" else formatTime(m.fadeInUs), secs(m.fadeInUs), 0f..5f, c) { v ->
        c.updateMusic(m.id, live = true) { it.copy(fadeInUs = us(v)) }
    }
    Labeled("Fade out", if (m.fadeOutUs == 0L) "None" else formatTime(m.fadeOutUs), secs(m.fadeOutUs), 0f..5f, c) { v ->
        c.updateMusic(m.id, live = true) { it.copy(fadeOutUs = us(v)) }
    }
    Spacer(Modifier.height(4.dp))
    Text("Part used: ${formatTime(m.inUs)} to ${formatTime(m.outUs)} (${formatTime(m.durationUs)})", style = MaterialTheme.typography.labelLarge)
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
        Text("The end past the last clip is not used.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Spacer(Modifier.height(8.dp))
    OutlinedButton(onClick = { c.updateMusic(m.id) { it.copy(startUs = c.positionUs) } }) { Text("Start at playhead") }
    Spacer(Modifier.height(16.dp))
    OutlinedButton(onClick = c::deleteSelected) {
        Icon(EcIcons.Delete, contentDescription = null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Delete music")
    }
    Spacer(Modifier.height(8.dp))
    TextButton(onClick = { c.select(null) }) { Text("Done") }
}

// ---------------------------------------------------------------- export

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExportDialog(c: VideoEditorController, onDismiss: () -> Unit, onExport: () -> Unit) {
    val s = c.exportSettings
    fun set(n: ExportSettings) { c.exportSettings = n }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export video") },
        text = {
            Column {
                Text("Format", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ExportFormat.entries.forEach { f -> FilterChip(selected = s.format == f, onClick = { set(s.copy(format = f)) }, label = { Text(f.label) }) }
                }
                Spacer(Modifier.height(8.dp))
                Text("Size", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ExportResolution.entries.forEach { r -> FilterChip(selected = s.resolution == r, onClick = { set(s.copy(resolution = r)) }, label = { Text(r.label) }) }
                }
                Spacer(Modifier.height(8.dp))
                Text("Pictures per second", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ExportSettings.FPS.forEach { f -> FilterChip(selected = s.fps == f, onClick = { set(s.copy(fps = f)) }, label = { Text("$f") }) }
                }
                Spacer(Modifier.height(8.dp))
                Text("Quality", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ExportQuality.entries.forEach { q -> FilterChip(selected = s.quality == q, onClick = { set(s.copy(quality = q)) }, label = { Text(q.label) }) }
                }
                Spacer(Modifier.height(12.dp))
                val (w, h) = s.frameSize(c.project)
                val seconds = c.project.durationUs / US_PER_SECOND.toDouble()
                val mb = (s.videoBitrate() * (if (s.format == ExportFormat.WebM) 0.6 else 1.0) + 192_000) * seconds / 8 / 1_000_000
                Text(
                    "$w x $h - ${formatTime(c.project.durationUs)} - about ${if (mb < 10) "%.1f".format(mb) else mb.roundToInt().toString()} MB",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    if (s.format == ExportFormat.Mp4) "MP4 plays almost everywhere. The computer's own video encoder is used, or Cisco's OpenH264 if you downloaded it in Settings."
                    else "WebM is smaller and open, but some phones and TVs do not play it. Slower to make.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = { Button(onClick = onExport) { Text("Export...") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
internal fun ExportProgress(c: VideoEditorController, progress: Float) {
    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text("Making your video") },
        text = {
            Column {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Text("${(progress * 100).roundToInt()}%", style = MaterialTheme.typography.bodyMedium)
                Text("You can keep using other parts of the app.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = c::cancelExport) { Text("Stop") } }
    )
}
