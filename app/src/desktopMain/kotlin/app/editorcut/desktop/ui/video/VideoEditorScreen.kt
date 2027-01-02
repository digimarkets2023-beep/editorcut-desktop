package app.editorcut.desktop.ui.video

import app.editorcut.desktop.core.designsystem.i18n.tr
import app.editorcut.desktop.core.designsystem.mascot.CuttoMood
import app.editorcut.desktop.core.designsystem.mascot.TaskOverlay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import app.editorcut.desktop.core.designsystem.Button
import app.editorcut.desktop.core.designsystem.FilledIconButton
import app.editorcut.desktop.core.designsystem.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import app.editorcut.desktop.core.designsystem.IconButton
import androidx.compose.material3.MaterialTheme
import app.editorcut.desktop.core.designsystem.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import app.editorcut.desktop.core.designsystem.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.zIndex
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.editorcut.desktop.core.video.Aspect
import app.editorcut.desktop.core.video.Clip
import app.editorcut.desktop.core.video.ClipKind
import app.editorcut.desktop.core.video.Timeline
import app.editorcut.desktop.core.video.US_PER_SECOND
import app.editorcut.desktop.core.video.formatTime
import app.editorcut.desktop.ui.EcIcons
import app.editorcut.desktop.video.VideoEditorController
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@Composable
fun VideoEditorScreen(
    c: VideoEditorController, onImport: () -> Unit, dropTarget: Modifier = Modifier, engineProblem: String? = null,
    onImportMusic: () -> Unit = {}, onExport: () -> Unit = {}, onShowFile: (java.io.File) -> Unit = {},
    projects: app.editorcut.desktop.projects.ProjectsController? = null, onFindMissing: () -> Unit = {}
) {
    val focus = remember { FocusRequester() }
    var showExport by remember { mutableStateOf(false) }
    if (showExport) ExportDialog(c, onDismiss = { showExport = false }, onExport = { showExport = false; onExport() })
    c.exportProgress?.let { ExportProgress(c, it) }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(
        Modifier.fillMaxSize().then(dropTarget).focusRequester(focus).focusable()
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown || e.isCtrlPressed || e.isMetaPressed) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.Spacebar -> { c.togglePlay(); true }
                    Key.S -> { c.split(); true }
                    Key.T -> { c.addText(); true }
                    Key.Delete, Key.Backspace -> { c.deleteSelected(); true }
                    Key.DirectionLeft -> { c.step(-1); true }
                    Key.DirectionRight -> { c.step(1); true }
                    Key.MoveHome -> { c.jumpToStart(); true }
                    Key.MoveEnd -> { c.jumpToEnd(); true }
                    else -> false
                }
            }
    ) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            TopBar(c, onImport, onImportMusic, onExport = { showExport = true }, projects = projects)
            if (projects != null) app.editorcut.desktop.ui.MissingFilesBar(projects, onFindMissing)
            Box(
                Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .pointerInput(Unit) { detectTapGestures { runCatching { focus.requestFocus() } } },
                contentAlignment = Alignment.Center
            ) {
                when {
                    engineProblem != null -> Notice(tr("The video engine is not ready"), engineProblem)
                    !c.hasClips -> EmptyState(onImport)
                    else -> Preview(c)
                }
                c.busy?.let { TaskOverlay(it, null, CuttoMood.Scanning, onCancel = c::cancelImport) }
            }
            if (c.hasClips) Transport(c)
            app.editorcut.desktop.ui.LeftToRight { TimelineView(c, onFocus = { runCatching { focus.requestFocus() } }) }
            StatusBar(c, onShowFile)
        }
        if (c.hasClips) {
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(Modifier.width(320.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp)) {
                val transitionClip = c.transitionFor?.let { c.project.clip(it) }
                val clip = c.selectedClip
                val text = c.selectedText
                val music = c.selectedMusic
                when {
                    transitionClip != null -> TransitionPanel(c, transitionClip)
                    text != null -> TextPanel(c, text)
                    music != null -> MusicPanel(c, music)
                    clip != null -> ClipPanel(c, clip)
                    else -> ProjectPanel(c)
                }
            }
        }
    }
}

@Composable
private fun TopBar(c: VideoEditorController, onImport: () -> Unit, onImportMusic: () -> Unit, onExport: () -> Unit, projects: app.editorcut.desktop.projects.ProjectsController?) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                (projects?.name ?: tr("Video")) + if (projects?.unsaved == true) " *" else "",
                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(
                if (c.hasClips) {
                    tr("Clips: {0} - {1}", c.project.clips.size, formatTime(c.project.durationUs))
                } else tr("Trim, split and join clips"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(onClick = c::undo, enabled = c.canUndo) { Icon(EcIcons.Undo, contentDescription = tr("Undo (Ctrl+Z)")) }
        IconButton(onClick = c::redo, enabled = c.canRedo) { Icon(EcIcons.Redo, contentDescription = tr("Redo (Ctrl+Y)")) }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(onClick = onImport, enabled = c.ffmpeg != null) {
            Icon(EcIcons.Movie, contentDescription = null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(tr("Clips"))
        }
        Spacer(Modifier.width(6.dp))
        OutlinedButton(onClick = c::addText, enabled = c.hasClips) {
            Icon(EcIcons.Text, contentDescription = null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(tr("Text"))
        }
        Spacer(Modifier.width(6.dp))
        OutlinedButton(onClick = onImportMusic, enabled = c.hasClips && c.ffmpeg != null) {
            Icon(EcIcons.MusicNote, contentDescription = null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(tr("Music"))
        }
        if (projects != null) {
            Spacer(Modifier.width(6.dp))
            OutlinedButton(onClick = { projects.save() }, enabled = projects.unsaved && projects.work == null) { Text(tr("Save")) }
        }
        Spacer(Modifier.width(8.dp))
        Button(onClick = onExport, enabled = c.hasClips && c.ffmpeg != null && !c.exporting) {
            Icon(EcIcons.Save, contentDescription = null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(tr("Export"))
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun EmptyState(onImport: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
        Surface(color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer, shape = MaterialTheme.shapes.large) {
            Icon(EcIcons.Movie, contentDescription = null, Modifier.padding(20.dp).size(40.dp))
        }
        Spacer(Modifier.height(20.dp))
        Text(tr("Add videos and photos to start"), style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            tr("Or drop them here. MP4, MOV, MKV, WebM, AVI and most photos.\nYour original files are never changed."),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onImport) { Text(tr("Add videos and photos...")) }
    }
}

@Composable
private fun Notice(title: String, text: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

/** The finished video's frame (black bars where a clip has another shape) with the current picture and texts. */
@Composable
private fun Preview(c: VideoEditorController) {
    val (fw, fh) = c.project.frameSize()
    val texts = c.textsAt(c.positionUs)
    val selectedText = c.selectedText
    Box(Modifier.padding(20.dp).fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            Modifier.aspectRatio(fw.toFloat() / fh).background(Color.Black)
                .semantics { contentDescription = tr("Video preview at {0}", formatTime(c.positionUs)) }
                .then(if (selectedText != null) Modifier.pointerInput(selectedText.id) {
                    // Drag the selected text to move it.
                    var start = selectedText
                    var total = Offset.Zero
                    detectDragGestures(
                        onDragStart = { start = c.selectedText ?: selectedText; total = Offset.Zero; c.pause() },
                        onDragEnd = { c.commit() }, onDragCancel = { c.commit() }
                    ) { change, amount ->
                        change.consume()
                        total += amount
                        c.updateText(start.id, live = true) { it.copy(x = start.x + total.x / size.width, y = start.y + total.y / size.height) }
                    }
                } else Modifier)
        ) {
            val img = c.frame
            Canvas(Modifier.fillMaxSize()) {
                if (img != null) {
                    val s = minOf(size.width / img.width, size.height / img.height)
                    val w = img.width * s
                    val h = img.height * s
                    drawImage(
                        img, dstOffset = IntOffset(((size.width - w) / 2).roundToInt(), ((size.height - h) / 2).roundToInt()),
                        dstSize = IntSize(w.roundToInt(), h.roundToInt()), filterQuality = FilterQuality.Medium
                    )
                }
                // Texts are drawn by the same code that makes them for the export.
                if (texts.isNotEmpty()) drawIntoCanvas { canvas ->
                    app.editorcut.desktop.core.photo.Layers.draw(
                        canvas.nativeCanvas, texts.map { (t, alpha) -> t.layer().copy(opacity = alpha) }, size.width, size.height
                    )
                }
                if (selectedText != null && texts.any { it.first.id == selectedText.id }) {
                    val (tw, th) = app.editorcut.desktop.core.photo.Layers.size(selectedText.layer(), size.width, size.height)
                    drawRect(
                        Color.White.copy(alpha = 0.8f), topLeft = Offset(selectedText.x * size.width - tw / 2 - 6, selectedText.y * size.height - th / 2 - 4),
                        size = androidx.compose.ui.geometry.Size(tw + 12, th + 8), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5f)
                    )
                }
            }
        }
    }
}

@Composable
private fun Transport(c: VideoEditorController) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "${formatTime(c.positionUs)} / ${formatTime(c.project.durationUs)}",
            style = MaterialTheme.typography.titleSmall, modifier = Modifier.width(170.dp)
        )
        Spacer(Modifier.weight(1f))
        IconButton(onClick = { c.jumpCut(false) }) { Icon(EcIcons.SkipPrevious, contentDescription = tr("Previous cut")) }
        FilledIconButton(onClick = c::togglePlay, modifier = Modifier.size(48.dp)) {
            Icon(if (c.playing) EcIcons.Pause else EcIcons.Play, contentDescription = if (c.playing) tr("Pause (Space)") else tr("Play (Space)"))
        }
        IconButton(onClick = { c.jumpCut(true) }) { Icon(EcIcons.SkipNext, contentDescription = tr("Next cut")) }
        Spacer(Modifier.weight(1f))
        FilledTonalButton(onClick = c::split) {
            Icon(EcIcons.Cut, contentDescription = null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(tr("Split (S)"))
        }
        Spacer(Modifier.width(12.dp))
        Text(tr("Zoom"), style = MaterialTheme.typography.labelMedium)
        Slider(value = c.zoom, onValueChange = { c.zoom = it }, valueRange = 10f..300f, modifier = Modifier.width(140.dp))
    }
}

// ---------------------------------------------------------------- timeline

private val RULER = 24.dp
private val SMALL_TRACK = 30.dp
private const val MAX_TIMELINE_PX = 120_000f
private val TRACK = 76.dp

@Composable
private fun TimelineView(c: VideoEditorController, onFocus: () -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    val density = LocalDensity.current
    val scroll = rememberScrollState()
    val endPad = with(density) { 240.dp.toPx() }
    // The window can't lay out anything wider than about 260,000 pixels: on very long videos the
    // zoom is limited so the whole timeline stays under MAX_TIMELINE_PX.
    val wanted = with(density) { c.zoom.dp.toPx() } / US_PER_SECOND
    val fit = (MAX_TIMELINE_PX - endPad) / c.project.durationUs.coerceAtLeast(1)
    val pxPerUs = minOf(wanted, fit)
    val totalPx = c.project.durationUs * pxPerUs
    val latest by rememberUpdatedState(c.project)
    // Drag state: which clip, how far, and whether it is a move or a trim of the start / end.
    var drag by remember { mutableStateOf<Triple<Long, Char, Float>?>(null) }

    // Keep the playhead visible while playing.
    LaunchedEffect(c.playing, c.positionUs, c.zoom) {
        if (!c.playing) return@LaunchedEffect
        val x = (c.positionUs * pxPerUs).toInt()
        if (x < scroll.value || x > scroll.value + scroll.viewportSize - 40) scroll.scrollTo((x - 40).coerceAtLeast(0))
    }

    Box(
        Modifier.fillMaxWidth().height(RULER + TRACK + SMALL_TRACK * 2 + 20.dp).background(MaterialTheme.colorScheme.surfaceContainerLow)
            .horizontalScroll(scroll)
    ) {
        val widthDp = with(density) { (totalPx + endPad).toDp() }
        Column(Modifier.width(widthDp).padding(top = 4.dp)) {
            Ruler(c, pxPerUs, Modifier.fillMaxWidth().height(RULER).pointerInput(pxPerUs) {
                detectTapGestures { o -> onFocus(); c.seek(Timeline.snap(latest, (o.x / pxPerUs).roundToLong(), (8 / pxPerUs).roundToLong())) }
            }.pointerInput(pxPerUs) {
                detectDragGestures(onDragStart = { onFocus(); c.pause() }) { change, _ ->
                    change.consume()
                    c.seek((change.position.x / pxPerUs).roundToLong())
                }
            })
            Box(Modifier.fillMaxWidth().height(TRACK).padding(vertical = 4.dp)) {
                for ((i, clip) in c.project.clips.withIndex()) {
                    val left = c.project.startOf(i) * pxPerUs
                    val w = clip.durationUs * pxPerUs
                    val d = drag?.takeIf { it.first == clip.id }
                    val shift = if (d != null && d.second == 'm') d.third else 0f
                    ClipBox(
                        c, clip, selected = c.selected == clip.id, dragging = d != null,
                        modifier = Modifier.offset { IntOffset((left + shift).roundToInt(), 0) }
                            .width(with(density) { w.toDp() }).fillMaxHeight()
                            .then(if (d != null) Modifier.zIndex(1f) else Modifier),
                        startX = left, pxPerUs = pxPerUs, onFocus = onFocus,
                        onDrag = { kind, dx -> drag = if (kind == null) null else Triple(clip.id, kind, dx) }
                    )
                }
                // A button at every cut to add or change the transition there.
                for (i in 1 until c.project.clips.size) {
                    val clip = c.project.clips[i]
                    val t = c.project.transitionUs(i)
                    val x = (c.project.startOf(i) + t / 2) * pxPerUs
                    val on = t > 0
                    val editing = c.transitionFor == clip.id
                    Surface(
                        onClick = { onFocus(); c.editTransition(clip.id) },
                        shape = RoundedCornerShape(50),
                        color = when {
                            editing -> MaterialTheme.colorScheme.primary
                            on -> MaterialTheme.colorScheme.secondaryContainer
                            else -> MaterialTheme.colorScheme.surface
                        },
                        contentColor = if (editing) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.offset { IntOffset((x - 11.dp.toPx()).roundToInt(), 4.dp.roundToPx()) }.size(22.dp).zIndex(2f)
                            .semantics { contentDescription = if (on) tr("Transition: {0}", tr(clip.transition?.kind?.label.orEmpty())) else tr("Add a transition") }
                    ) { Icon(EcIcons.SwapHoriz, contentDescription = null, Modifier.padding(3.dp)) }
                }
            }
            Box(Modifier.fillMaxWidth().height(SMALL_TRACK).padding(vertical = 2.dp)) {
                for (t in c.project.texts) {
                    ItemBox(
                        c, t.id, label = t.text.lineSequence().firstOrNull().orEmpty().ifBlank { tr("Text") }, icon = EcIcons.Text,
                        startUs = t.startUs, durationUs = t.durationUs, pxPerUs = pxPerUs,
                        color = MaterialTheme.colorScheme.tertiaryContainer, onColor = MaterialTheme.colorScheme.onTertiaryContainer, onFocus = onFocus,
                        onMove = { dUs -> c.updateText(t.id, live = true) { it.copy(startUs = (t.startUs + dUs).coerceAtLeast(0)) } },
                        onLeft = { dUs ->
                            val d = dUs.coerceIn(-t.startUs, t.durationUs - Timeline.MIN_ITEM_US)
                            c.updateText(t.id, live = true) { it.copy(startUs = t.startUs + d, durationUs = t.durationUs - d) }
                        },
                        onRight = { dUs -> c.updateText(t.id, live = true) { it.copy(durationUs = t.durationUs + dUs) } }
                    )
                }
                if (c.project.texts.isEmpty()) TrackHint(tr("Texts: press T or use the Text button"))
            }
            Box(Modifier.fillMaxWidth().height(SMALL_TRACK).padding(vertical = 2.dp)) {
                for (m in c.project.music) {
                    ItemBox(
                        c, m.id, label = m.name, icon = EcIcons.MusicNote, startUs = m.startUs, durationUs = m.durationUs, pxPerUs = pxPerUs,
                        color = MaterialTheme.colorScheme.secondaryContainer, onColor = MaterialTheme.colorScheme.onSecondaryContainer, onFocus = onFocus,
                        onMove = { dUs -> c.updateMusic(m.id, live = true) { it.copy(startUs = (m.startUs + dUs).coerceAtLeast(0)) } },
                        onLeft = { dUs ->
                            // Cuts the start of the sound; its end stays in place.
                            val d = dUs.coerceIn(maxOf(-m.inUs, -m.startUs), m.durationUs - Timeline.MIN_ITEM_US)
                            c.updateMusic(m.id, live = true) { it.copy(startUs = m.startUs + d, inUs = m.inUs + d) }
                        },
                        onRight = { dUs ->
                            c.updateMusic(m.id, live = true) { it.copy(outUs = (m.outUs + dUs).coerceIn(m.inUs + Timeline.MIN_ITEM_US, m.sourceDurationUs)) }
                        }
                    )
                }
                if (c.project.music.isEmpty()) TrackHint(tr("Music: use the Music button"))
            }
        }
        // Playhead.
        val headX = with(density) { (c.positionUs * pxPerUs).toDp() }
        Box(Modifier.offset(x = headX - 1.dp).width(2.dp).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
    }
}

@Composable
private fun TrackHint(text: String) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 8.dp, top = 6.dp))
}

/**
 * A text or music piece on its track: click to select, drag to move, drag its ends to change where it
 * starts or ends. Each drag works from the item as it was when the drag began; letting go records one
 * undo step.
 */
@Composable
private fun ItemBox(
    c: VideoEditorController, id: Long, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
    startUs: Long, durationUs: Long, pxPerUs: Float, color: Color, onColor: Color, onFocus: () -> Unit,
    onMove: (Long) -> Unit, onLeft: (Long) -> Unit, onRight: (Long) -> Unit
) {
    val density = LocalDensity.current
    val selected = c.selected == id
    val shape = RoundedCornerShape(6.dp)
    val move by rememberUpdatedState(onMove)
    val left by rememberUpdatedState(onLeft)
    val right by rememberUpdatedState(onRight)
    Box(
        Modifier.offset { IntOffset((startUs * pxPerUs).roundToInt(), 0) }
            .width(with(density) { (durationUs * pxPerUs).coerceAtLeast(6f).toDp() }).fillMaxHeight()
            .clip(shape).background(color)
            .border(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, shape)
            .semantics { contentDescription = "$label, ${formatTime(durationUs)}" }
            .pointerInput(id) { detectTapGestures { onFocus(); c.select(id) } }
            .pointerInput(id, pxPerUs) {
                var total = 0f
                detectDragGestures(
                    onDragStart = { onFocus(); c.pause(); c.select(id); total = 0f },
                    onDragEnd = { c.commit() }, onDragCancel = { c.commit() }
                ) { change, amount -> change.consume(); total += amount.x; move((total / pxPerUs).roundToLong()) }
            }
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = onColor, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = onColor, maxLines = 1, overflow = TextOverflow.Clip)
        }
        if (selected) {
            TrimHandle(Modifier.align(Alignment.CenterStart), tr("Change start"), {}, c::commit) { dx -> left((dx / pxPerUs).roundToLong()) }
            TrimHandle(Modifier.align(Alignment.CenterEnd), tr("Change end"), {}, c::commit) { dx -> right((dx / pxPerUs).roundToLong()) }
        }
    }
}

@Composable
private fun Ruler(c: VideoEditorController, pxPerUs: Float, modifier: Modifier) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val textStyle = MaterialTheme.typography.labelSmall
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    Canvas(modifier) {
        val pxPerSec = pxPerUs * US_PER_SECOND
        // A label every 1, 2, 5, 10, 30 or 60 seconds, so they never crowd.
        val step = listOf(1, 2, 5, 10, 15, 30, 60, 120, 300, 600, 1800, 3600).firstOrNull { it * pxPerSec >= 70 }
            ?: (kotlin.math.ceil(70 / pxPerSec / 3600).toInt().coerceAtLeast(1) * 3600)
        val end = (size.width / pxPerSec).toInt() + 1
        var s = 0
        while (s <= end) {
            val x = s * pxPerSec
            drawLine(color, Offset(x, size.height * 0.55f), Offset(x, size.height), strokeWidth = 1f)
            drawText(measurer, formatTime(s * US_PER_SECOND, tenths = false), Offset(x + 3, 0f), style = textStyle.copy(color = color))
            s += step
        }
    }
}

@Composable
private fun ClipBox(
    c: VideoEditorController, clip: Clip, selected: Boolean, dragging: Boolean, modifier: Modifier,
    startX: Float, pxPerUs: Float, onFocus: () -> Unit, onDrag: (Char?, Float) -> Unit
) {
    val shape = RoundedCornerShape(8.dp)
    val strip = c.strips[clip.id].orEmpty()
    val latestClip by rememberUpdatedState(clip)
    val outline = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Box(
        modifier.padding(horizontal = 1.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant)
            .border(if (selected) 2.dp else 1.dp, outline, shape)
            .semantics { contentDescription = tr("Clip {0}, {1}", clip.name, formatTime(clip.durationUs)) }
            .pointerInput(clip.id, pxPerUs, startX) {
                detectTapGestures { o ->
                    onFocus()
                    c.select(clip.id)
                    c.seek((startX + o.x / 1f).let { (it / pxPerUs).roundToLong() })
                }
            }
            .pointerInput(clip.id, pxPerUs, startX) {
                // Dragging the clip moves it between the others; it lands where it is let go.
                var dx = 0f
                detectDragGestures(
                    onDragStart = { onFocus(); c.pause(); c.select(clip.id); dx = 0f; onDrag('m', 0f) },
                    onDragEnd = {
                        val p = c.project
                        val centre = startX + latestClip.durationUs * pxPerUs / 2 + dx
                        var to = 0
                        var edge = 0f
                        for (other in p.clips) {
                            if (other.id == clip.id) continue
                            val mid = edge + other.durationUs * pxPerUs / 2
                            if (centre > mid) to++
                            edge += other.durationUs * pxPerUs
                        }
                        onDrag(null, 0f)
                        if (to != p.indexOf(clip.id)) c.move(clip.id, to)
                    },
                    onDragCancel = { onDrag(null, 0f) }
                ) { change, amount -> change.consume(); dx += amount.x; onDrag('m', dx) }
            }
    ) {
        if (strip.isNotEmpty()) {
            Row(Modifier.fillMaxSize()) {
                // As many pictures as fit, spread over the clip.
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val each = maxHeight * (strip[0].width.toFloat() / strip[0].height)
                    val n = kotlin.math.ceil(maxWidth / each).toInt().coerceIn(1, 40) // the last one is cut off by the clip edge
                    Row(Modifier.fillMaxSize()) {
                        repeat(n) { k ->
                            androidx.compose.foundation.Image(
                                strip[(k * strip.size / n).coerceIn(0, strip.lastIndex)], contentDescription = null,
                                contentScale = ContentScale.Crop, modifier = Modifier.width(each).fillMaxHeight()
                            )
                        }
                    }
                }
            }
        }
        Text(
            (if (clip.kind == ClipKind.Photo) tr("Photo") + "  " else "") + formatTime(clip.durationUs) + (if (clip.muted) "  muted" else ""),
            style = MaterialTheme.typography.labelSmall, color = Color.White, maxLines = 1, overflow = TextOverflow.Clip,
            modifier = Modifier.align(Alignment.BottomStart).padding(4.dp).background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
                .padding(horizontal = 4.dp, vertical = 1.dp)
        )
        if (selected && !dragging) {
            // Each drag works from the clip as it was when the drag began, plus the total distance moved.
            var atStart by remember { mutableStateOf(clip) }
            if (clip.kind == ClipKind.Video) TrimHandle(Modifier.align(Alignment.CenterStart), tr("Trim start"), { atStart = latestClip }, c::commit) { dx ->
                val cl = atStart
                c.trim(cl.id, cl.inUs + (dx / pxPerUs).roundToLong(), cl.outUs, live = true)
            }
            TrimHandle(Modifier.align(Alignment.CenterEnd), tr("Trim end"), { atStart = latestClip }, c::commit) { dx ->
                val cl = atStart
                if (cl.kind == ClipKind.Video) c.trim(cl.id, cl.inUs, cl.outUs + (dx / pxPerUs).roundToLong(), live = true)
                else c.setPhotoDuration(cl.id, cl.durationUs + (dx / pxPerUs).roundToLong(), live = true)
            }
        }
    }
}

/** A grip at a clip's edge; dragging trims (live), letting go records one undo step. */
@Composable
private fun TrimHandle(modifier: Modifier, label: String, onStart: () -> Unit, onEnd: () -> Unit, onTotal: (Float) -> Unit) {
    val latest by rememberUpdatedState(onTotal)
    val start by rememberUpdatedState(onStart)
    val end by rememberUpdatedState(onEnd)
    Box(
        modifier.width(10.dp).fillMaxHeight().background(MaterialTheme.colorScheme.primary)
            .semantics { contentDescription = label }
            .pointerInput(Unit) {
                var total = 0f
                detectDragGestures(onDragStart = { total = 0f; start() }, onDragEnd = { end() }, onDragCancel = { end() }) { change, amount ->
                    change.consume(); total += amount.x; latest(total)
                }
            }
    )
}

@Composable
private fun StatusBar(c: VideoEditorController, onShowFile: (java.io.File) -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (c.hasClips) tr("Space play/pause - S split - T text - Delete remove - arrows step - drag to move, edges to trim")
            else tr("Add clips to start, or open a project from the File menu."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f)
        )
        c.message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            c.lastExport?.takeIf { f -> it == tr("Saved {0}", f.name) }?.let { f -> TextButton(onClick = { onShowFile(f) }) { Text("Show in folder") } }
            TextButton(onClick = { c.message = null }) { Text(tr("OK")) }
        }
    }
}

// ---------------------------------------------------------------- side panels

@Composable
private fun ProjectPanel(c: VideoEditorController) {
    Text(tr("Video shape"), style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(8.dp))
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Aspect.entries.forEach { a ->
            FilterChip(selected = c.project.aspect == a, onClick = { c.setAspect(a) }, label = { Text(if (a == Aspect.Auto) tr("Like first clip") else tr(a.label)) })
        }
    }
    Spacer(Modifier.height(16.dp))
    Text(
        tr("Click a clip to trim it, change its sound or delete it. Clips play one after another; drag them to change the order."),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(16.dp))
    TextButton(onClick = c::clearAll) { Text(tr("Remove all clips")) }
}

@Composable
private fun ClipPanel(c: VideoEditorController, clip: Clip) {
    Text(clip.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Text(
        if (clip.kind == ClipKind.Photo) tr("Photo - {0} x {1}", clip.width, clip.height)
        else tr("Video - {0} x {1}", clip.width, clip.height) + (clip.fps?.let { " - %.0f fps".format(it) } ?: "") + if (clip.hasAudio) "" else " - " + tr("no sound"),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(16.dp))
    if (clip.kind == ClipKind.Video) {
        Text(tr("Part used: {0} to {1} ({2})", formatTime(clip.inUs), formatTime(clip.outUs), formatTime(clip.durationUs)), style = MaterialTheme.typography.labelLarge)
        RangeSlider(
            value = clip.inUs.toFloat()..clip.outUs.toFloat(),
            onValueChange = { r -> c.trim(clip.id, r.start.roundToLong(), r.endInclusive.roundToLong(), live = true) },
            onValueChangeFinished = { c.commit() },
            valueRange = 0f..clip.sourceDurationUs.toFloat()
        )
    } else {
        Text(tr("Shown for {0}", formatTime(clip.durationUs)), style = MaterialTheme.typography.labelLarge)
        // 0.5 s to 60 s, finer at the short end.
        Slider(
            value = kotlin.math.sqrt(clip.durationUs.toFloat() / US_PER_SECOND),
            onValueChange = { v -> c.setPhotoDuration(clip.id, (v * v * US_PER_SECOND).roundToLong(), live = true) },
            onValueChangeFinished = { c.commit() },
            valueRange = kotlin.math.sqrt(0.5f)..kotlin.math.sqrt(60f)
        )
    }
    if (clip.kind == ClipKind.Video && clip.hasAudio) {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (clip.muted) EcIcons.VolumeOff else EcIcons.VolumeUp, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(tr("Sound {0}%", (clip.volume * 100).roundToInt()), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            Text(tr("Mute"), style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.width(6.dp))
            Switch(checked = clip.muted, onCheckedChange = { c.setMuted(clip.id, it) })
        }
        Slider(
            value = clip.volume, enabled = !clip.muted, valueRange = 0f..2f,
            onValueChange = { c.setVolume(clip.id, it, live = true) }, onValueChangeFinished = { c.commit() }
        )
    }
    Spacer(Modifier.height(16.dp))
    val index = c.project.indexOf(clip.id)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { c.move(clip.id, index - 1) }, enabled = index > 0) { Text(tr("Earlier")) }
        OutlinedButton(onClick = { c.move(clip.id, index + 1) }, enabled = index < c.project.clips.lastIndex) { Text(tr("Later")) }
    }
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = c::split) { Text(tr("Split at playhead")) }
        OutlinedButton(onClick = c::duplicateSelected) { Text(tr("Duplicate")) }
    }
    Spacer(Modifier.height(8.dp))
    OutlinedButton(onClick = c::deleteSelected) {
        Icon(EcIcons.Delete, contentDescription = null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(tr("Delete clip"))
    }
    Spacer(Modifier.height(16.dp))
    TextButton(onClick = { c.selected = null }) { Text(tr("Done")) }
}
