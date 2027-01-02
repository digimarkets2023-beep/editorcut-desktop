package app.editorcut.desktop.ui.audio

import app.editorcut.desktop.core.designsystem.mascot.CuttoMood
import app.editorcut.desktop.core.designsystem.mascot.TaskDialog
import app.editorcut.desktop.core.designsystem.mascot.TaskOverlay
import app.editorcut.desktop.core.designsystem.mascot.TaskBar
import app.editorcut.desktop.core.designsystem.mascot.TaskMascot
import app.editorcut.desktop.core.designsystem.mascot.timeLeft
import app.editorcut.desktop.core.designsystem.i18n.tr
import app.editorcut.desktop.core.designsystem.isMotionOff
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import app.editorcut.desktop.core.designsystem.Button
import androidx.compose.material3.CircularProgressIndicator
import app.editorcut.desktop.core.designsystem.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import app.editorcut.desktop.core.designsystem.IconButton
import androidx.compose.material3.MaterialTheme
import app.editorcut.desktop.core.designsystem.OutlinedButton
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import app.editorcut.desktop.core.designsystem.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.editorcut.desktop.audio.AudioEditorController
import app.editorcut.desktop.audio.BatchItem
import app.editorcut.desktop.core.video.SoundFormat
import app.editorcut.desktop.core.video.SoundSettings
import app.editorcut.desktop.core.video.US_PER_SECOND
import app.editorcut.desktop.core.video.formatTime
import app.editorcut.desktop.ui.EcIcons
import app.editorcut.desktop.ui.photo.SwitchLine
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** The audio screen: edit one sound file, or convert many at once. */
@Composable
fun AudioEditorScreen(
    c: AudioEditorController,
    onOpen: () -> Unit,
    onSave: () -> Unit,
    onAddBatch: () -> Unit,
    onChooseBatchOutput: () -> Unit,
    onShowFile: (File) -> Unit,
    dropTarget: Modifier = Modifier,
    engineProblem: String? = null,
    tab: Int = 0,
    onTab: (Int) -> Unit = {}
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    c.saveProgress?.let { SaveProgress(c, it) }
    Column(
        Modifier.fillMaxSize().then(dropTarget).focusRequester(focus).focusable()
            .onPreviewKeyEvent { e ->
                if (tab != 0 || e.type != KeyEventType.KeyDown || e.isCtrlPressed || e.isMetaPressed || !c.hasFile) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.Spacebar -> { c.togglePlay(); true }
                    Key.I -> { c.startAtPlayhead(); true }
                    Key.O -> { c.endAtPlayhead(); true }
                    Key.MoveHome -> { c.seek(0); true }
                    Key.DirectionLeft -> { c.seek(c.positionUs - US_PER_SECOND); true }
                    Key.DirectionRight -> { c.seek(c.positionUs + US_PER_SECOND); true }
                    else -> false
                }
            }
    ) {
        SecondaryTabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { onTab(0) }, text = { Text(tr("Edit a sound")) })
            Tab(selected = tab == 1, onClick = { onTab(1) }, text = { Text(tr("Convert many")) })
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                engineProblem != null -> Centered { Notice(tr("The sound engine is not ready"), engineProblem) }
                tab == 0 -> EditTab(c, onOpen, onSave, onFocus = { runCatching { focus.requestFocus() } })
                else -> BatchTab(c, onAddBatch, onChooseBatchOutput, onShowFile)
            }
            c.busy?.let { TaskOverlay(it, null, CuttoMood.Scanning, onCancel = c::cancelOpen) }
        }
        StatusBar(c, tab, onShowFile)
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
}

// ---------------------------------------------------------------- edit

@Composable
private fun EditTab(c: AudioEditorController, onOpen: () -> Unit, onSave: () -> Unit, onFocus: () -> Unit) {
    val e = c.edit
    if (e == null) {
        Centered { EmptyState(onOpen) }
        return
    }
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxHeight().padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(c.info?.name.orEmpty(), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    c.info?.let { i ->
                        Text(
                            listOf(i.codec.uppercase(), "%.1f kHz".format(i.sampleRate / 1000.0),
                                when (i.channels) { 1 -> "mono"; 2 -> "stereo"; else -> tr("{0} channels", i.channels) },
                                formatTime(i.durationUs, tenths = false)).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(onClick = c::undo, enabled = c.canUndo) { Icon(EcIcons.Undo, tr("Undo")) }
                IconButton(onClick = c::redo, enabled = c.canRedo) { Icon(EcIcons.Redo, tr("Redo")) }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = onOpen) { Text(tr("Open another...")) }
                Spacer(Modifier.width(8.dp))
                Button(onClick = onSave, enabled = !c.saving) { Text(tr("Save as...")) }
            }
            Spacer(Modifier.height(16.dp))
            Waveform(c, Modifier.fillMaxWidth().weight(1f), onFocus)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledTonalIconButton(onClick = { c.togglePlay(); onFocus() }, modifier = Modifier.semantics { contentDescription = if (c.playing) tr("Pause") else tr("Play") }) {
                    Icon(if (c.playing) EcIcons.Pause else EcIcons.Play, contentDescription = null)
                }
                Spacer(Modifier.width(12.dp))
                Text("${formatTime(c.positionUs)} / ${formatTime(e.durationUs)}", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { c.startAtPlayhead(); onFocus() }) { Text(tr("Start here (I)")) }
                TextButton(onClick = { c.endAtPlayhead(); onFocus() }) { Text(tr("End here (O)")) }
                TextButton(onClick = { c.keepAll(); onFocus() }, enabled = e.inUs > 0 || e.outUs < e.sourceDurationUs) { Text(tr("Keep all")) }
            }
            Text(
                tr("Keeping {0} to {1}. Drag the edges of the bright part to trim; click to move the playhead.", formatTime(e.inUs), formatTime(e.outUs)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.width(320.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Text(tr("Sound"), style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            LabeledSlider(tr("Volume"), "${(e.volume * 100).roundToInt()}%", e.volume, 0f..2f, onDone = c::commitLive) { v ->
                c.update(live = true) { it.copy(volume = (v * 20).roundToInt() / 20f) }
            }
            val maxFade = (e.durationUs / 2).coerceAtMost(MAX_FADE_US).toFloat() / US_PER_SECOND
            LabeledSlider(tr("Fade in"), "%.1f s".format(e.fadeInUs.toFloat() / US_PER_SECOND), e.fadeInUs.toFloat() / US_PER_SECOND, 0f..maxFade, onDone = c::commitLive) { v ->
                c.update(live = true) { it.copy(fadeInUs = (v * 10).roundToLong() * US_PER_SECOND / 10) }
            }
            LabeledSlider(tr("Fade out"), "%.1f s".format(e.fadeOutUs.toFloat() / US_PER_SECOND), e.fadeOutUs.toFloat() / US_PER_SECOND, 0f..maxFade, onDone = c::commitLive) { v ->
                c.update(live = true) { it.copy(fadeOutUs = (v * 10).roundToLong() * US_PER_SECOND / 10) }
            }
            SwitchLine(tr("Even out loudness"), e.normalize) { on -> c.update { it.copy(normalize = on) } }
            Text(
                tr("Makes quiet or loud recordings sound like most music and podcasts. Heard in the saved file."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(16.dp))
            Text(tr("Save as"), style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            FormatSettings(c.settings) { c.settings = it }
            Spacer(Modifier.height(8.dp))
            Text(
                tr("About {0}", sizeText(c.settings.estimatedBytes(e.durationUs, c.info?.sampleRate ?: 0))),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            Button(onClick = onSave, enabled = !c.saving, modifier = Modifier.fillMaxWidth()) {
                Icon(EcIcons.Save, contentDescription = null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(tr("Save as {0}...", c.settings.format.label))
            }
            Spacer(Modifier.height(6.dp))
            Text(tr("Your original file is never changed."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Format, quality, sample rate and tag choices (shared by both tabs). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FormatSettings(s: SoundSettings, onChange: (SoundSettings) -> Unit) {
    Text(tr("Format"), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        SoundFormat.entries.forEach { f -> FilterChip(selected = s.format == f, onClick = { onChange(s.copy(format = f)) }, label = { Text(f.label) }) }
    }
    if (!s.format.lossless) {
        Spacer(Modifier.height(6.dp))
        Text(tr("Quality"), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SoundSettings.KBPS.forEach { k -> FilterChip(selected = s.kbps == k, onClick = { onChange(s.copy(kbps = k)) }, label = { Text("$k kbps") }) }
        }
    }
    if (s.format.rates.size != 1) {
        Spacer(Modifier.height(6.dp))
        Text(tr("Sample rate"), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            FilterChip(selected = s.sampleRate == null, onClick = { onChange(s.copy(sampleRate = null)) }, label = { Text(tr("Same as file")) })
            SoundSettings.RATES.forEach { r -> FilterChip(selected = s.sampleRate == r, onClick = { onChange(s.copy(sampleRate = r)) }, label = { Text("%.1f kHz".format(r / 1000.0)) }) }
        }
    }
    Text(
        when (s.format) {
            SoundFormat.Mp3 -> tr("Plays everywhere.")
            SoundFormat.M4a -> tr("Good for Apple devices and phones.")
            SoundFormat.Wav -> tr("No quality loss; big files.")
            SoundFormat.Flac -> tr("No quality loss; about half the size of WAV.")
            SoundFormat.Ogg -> tr("Open format. Always saved as stereo.")
            SoundFormat.Opus -> tr("Smallest files for the quality; always 48 kHz.")
        },
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    SwitchLine(tr("Keep title, artist and other tags"), s.keepTags) { onChange(s.copy(keepTags = it)) }
}

/** The whole file's sound shape: the kept part bright, trim handles at its edges, the playhead. */
@Composable
private fun Waveform(c: AudioEditorController, modifier: Modifier, onFocus: () -> Unit) {
    val e = c.edit ?: return
    val peaks = c.peaks
    val total = e.sourceDurationUs.toFloat()
    val kept = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.outlineVariant
    val handle = MaterialTheme.colorScheme.tertiary
    val head = MaterialTheme.colorScheme.error
    val fadeLine = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
    val latest by rememberUpdatedState(e)
    Box(
        modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest, MaterialTheme.shapes.medium)
            .semantics { contentDescription = tr("Sound wave") }
    ) {
        Canvas(
            Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)
                .pointerInput(Unit) {
                    detectTapGestures { p -> onFocus(); c.seekFile((p.x / size.width * latest.sourceDurationUs).toLong()) }
                }
                .pointerInput(Unit) {
                    var which = 0 // 1 = start handle, 2 = end handle, 3 = playhead
                    detectDragGestures(
                        onDragStart = { p ->
                            onFocus()
                            val x0 = latest.inUs / latest.sourceDurationUs.toFloat() * size.width
                            val x1 = latest.outUs / latest.sourceDurationUs.toFloat() * size.width
                            val grab = 14.dp.toPx()
                            which = when {
                                abs(p.x - x0) <= grab && abs(p.x - x0) <= abs(p.x - x1) -> 1
                                abs(p.x - x1) <= grab -> 2
                                else -> 3
                            }
                            if (which == 3) c.seekFile((p.x / size.width * latest.sourceDurationUs).toLong())
                        },
                        onDragEnd = { if (which == 1 || which == 2) c.commitLive() },
                        onDragCancel = { if (which == 1 || which == 2) c.commitLive() }
                    ) { change, _ ->
                        val t = (change.position.x / size.width * latest.sourceDurationUs).toLong().coerceIn(0, latest.sourceDurationUs)
                        when (which) {
                            1 -> c.update(live = true) { it.copy(inUs = t) }
                            2 -> c.update(live = true) { it.copy(outUs = t) }
                            else -> c.seekFile(t)
                        }
                    }
                }
        ) {
            val w = size.width
            val h = size.height
            val mid = h / 2
            val x0 = e.inUs / total * w
            val x1 = e.outUs / total * w
            if (peaks == null) {
                drawLine(dim, Offset(0f, mid), Offset(w, mid), strokeWidth = 1f)
            } else {
                val bars = (w / 3f).toInt().coerceAtLeast(1)
                for (b in 0 until bars) {
                    val from = b * peaks.size / bars
                    val to = ((b + 1) * peaks.size / bars).coerceAtLeast(from + 1).coerceAtMost(peaks.size)
                    var p = 0f
                    for (k in from until to) if (peaks[k] > p) p = peaks[k]
                    val x = b * 3f + 1f
                    val bh = (p * (h - 8)).coerceAtLeast(1f)
                    val tUs = (b + 0.5f) / bars * total
                    val inside = tUs >= e.inUs && tUs <= e.outUs
                    val gain = if (inside) e.gainAt((tUs - e.inUs).toLong()).coerceIn(0f, 2f) else 1f
                    val shown = if (inside) (bh * gain).coerceIn(1f, h - 4) else bh
                    drawLine(if (inside) kept else dim, Offset(x, mid - shown / 2), Offset(x, mid + shown / 2), strokeWidth = 2f)
                }
            }
            // Outside the kept part: shaded.
            drawRect(Color.Black.copy(alpha = 0.18f), Offset(0f, 0f), Size(x0, h))
            drawRect(Color.Black.copy(alpha = 0.18f), Offset(x1, 0f), Size(w - x1, h))
            // Fade ramps.
            if (e.fadeInUs > 0 || e.fadeOutUs > 0) {
                val fi = e.fadeInUs / total * w
                val fo = e.fadeOutUs / total * w
                val path = Path().apply {
                    moveTo(x0, h - 2); lineTo(x0 + fi, 2f); lineTo(x1 - fo, 2f); lineTo(x1, h - 2)
                }
                drawPath(path, fadeLine, style = Stroke(width = 1.5f))
            }
            // Trim handles.
            for (x in listOf(x0, x1)) {
                drawLine(handle, Offset(x, 0f), Offset(x, h), strokeWidth = 3f)
                drawRect(handle, Offset(x - 5f, mid - 14f), Size(10f, 28f))
            }
            val ph = (e.inUs + c.positionUs) / total * w
            drawLine(head, Offset(ph, 0f), Offset(ph, h), strokeWidth = 2f)
        }
        if (peaks == null) Text(
            tr("Reading the sound..."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.TopStart).padding(12.dp)
        )
    }
}

@Composable
private fun LabeledSlider(label: String, value: String, v: Float, range: ClosedFloatingPointRange<Float>, onDone: () -> Unit, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Slider(
        value = v.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range,
        enabled = range.endInclusive > range.start, onValueChangeFinished = onDone,
        modifier = Modifier.semantics { contentDescription = label }
    )
}

@Composable
private fun EmptyState(onOpen: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
        Surface(color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer, shape = MaterialTheme.shapes.large) {
            Icon(EcIcons.MusicNote, contentDescription = null, Modifier.padding(20.dp).size(40.dp))
        }
        Spacer(Modifier.height(20.dp))
        Text(tr("Open a sound file to edit"), style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            tr("Or drop it here. MP3, M4A, WAV, FLAC, OGG, Opus and more.\nA video works too: its sound is used."),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onOpen) { Text(tr("Open sound file...")) }
    }
}

// ---------------------------------------------------------------- convert many

@Composable
private fun BatchTab(c: AudioEditorController, onAdd: () -> Unit, onChooseOutput: () -> Unit, onShowFile: (File) -> Unit) {
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxHeight().padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (c.batch.isEmpty()) tr("Files to convert") else tr("Files: {0}", c.batch.size),
                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f)
                )
                OutlinedButton(onClick = onAdd, enabled = !c.batchRunning) { Text(tr("Add files...")) }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = c::clearBatch, enabled = !c.batchRunning && c.batch.isNotEmpty()) { Text(tr("Clear")) }
            }
            Spacer(Modifier.height(12.dp))
            if (c.batch.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLowest, MaterialTheme.shapes.medium), contentAlignment = Alignment.Center) {
                    Text(
                        tr("Add sound files or videos, or drop them here.\nEach one is saved in the format on the right."),
                        textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLowest, MaterialTheme.shapes.medium)) {
                    itemsIndexed(c.batch, key = { _, it -> it.file.absolutePath }) { _, item -> BatchRow(c, item, if (isMotionOff) Modifier else Modifier.animateItem()) }
                }
            }
        }
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.width(320.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Text(tr("Save as"), style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            FormatSettings(c.settings) { if (!c.batchRunning) c.settings = it }
            Spacer(Modifier.height(16.dp))
            Text(tr("Save to"), style = MaterialTheme.typography.labelLarge)
            Text(
                c.batchOutput?.path ?: tr("Add files first"),
                style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis
            )
            Row {
                TextButton(onClick = onChooseOutput, enabled = !c.batchRunning) { Text(tr("Change...")) }
                c.batchOutput?.takeIf { it.isDirectory }?.let { d -> TextButton(onClick = { onShowFile(File(d, "x")) }) { Text(tr("Open folder")) } }
            }
            Text(
                tr("Existing files are never replaced: a number is added to the name."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))
            if (c.batchRunning) {
                val done = c.batch.count { it.status == BatchItem.Status.Done || it.status == BatchItem.Status.Failed }
                val part = done.toFloat() / c.batch.size.coerceAtLeast(1)
                TaskMascot(CuttoMood.Cutting, 96.dp, Modifier.align(Alignment.CenterHorizontally))
                TaskBar(part)
                Text(listOfNotNull(tr("{0} of {1}", done, c.batch.size), timeLeft(part)).joinToString("  ·  "), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = c::stopBatch, modifier = Modifier.fillMaxWidth()) { Text(tr("Stop")) }
            } else {
                val todo = c.batch.count { it.status != BatchItem.Status.Done }
                Button(onClick = c::startBatch, enabled = todo > 0, modifier = Modifier.fillMaxWidth()) {
                    Text(if (todo == 0 && c.batch.isNotEmpty()) tr("All converted") else tr("Convert files: {0}", todo))
                }
            }
        }
    }
}

@Composable
private fun BatchRow(c: AudioEditorController, item: BatchItem, modifier: Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(item.file.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val (text, color) = when (item.status) {
                BatchItem.Status.Waiting -> tr("Waiting") to MaterialTheme.colorScheme.onSurfaceVariant
                BatchItem.Status.Working -> tr("Converting...") to MaterialTheme.colorScheme.primary
                BatchItem.Status.Done -> tr("Saved as {0}", item.note) to MaterialTheme.colorScheme.primary
                BatchItem.Status.Failed -> item.note to MaterialTheme.colorScheme.error
            }
            Text(text, style = MaterialTheme.typography.bodySmall, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (item.status == BatchItem.Status.Working) { if (!isMotionOff) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) }
        else IconButton(onClick = { c.removeBatch(item) }, enabled = !c.batchRunning) { Icon(EcIcons.Delete, tr("Remove {0}", item.file.name)) }
    }
}

// ---------------------------------------------------------------- shared

@Composable
private fun StatusBar(c: AudioEditorController, tab: Int, onShowFile: (File) -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (tab == 0 && c.hasFile) tr("Space play/pause - I start here - O end here - arrows move 1 s - Ctrl+Z undo")
            else tr("Sound never leaves this computer."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f)
        )
        c.message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            c.lastSaved?.takeIf { f -> it == tr("Saved {0}", f.name) }?.let { f -> TextButton(onClick = { onShowFile(f) }) { Text("Show in folder") } }
            TextButton(onClick = { c.message = null }) { Text(tr("OK")) }
        }
    }
}

@Composable
private fun SaveProgress(c: AudioEditorController, progress: Float) {
    TaskDialog(tr("Saving the sound file"), progress, CuttoMood.Cutting, onCancel = c::cancelSave)
}

@Composable
private fun Notice(title: String, text: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

private fun sizeText(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1e9)
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1e6)
    else -> "${(bytes / 1000).coerceAtLeast(1)} KB"
}

private const val MAX_FADE_US = 10_000_000L
