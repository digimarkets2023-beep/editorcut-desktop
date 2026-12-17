package app.editorcut.desktop.ui.video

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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
fun VideoEditorScreen(c: VideoEditorController, onImport: () -> Unit, dropTarget: Modifier = Modifier, engineProblem: String? = null) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(
        Modifier.fillMaxSize().then(dropTarget).focusRequester(focus).focusable()
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown || e.isCtrlPressed || e.isMetaPressed) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.Spacebar -> { c.togglePlay(); true }
                    Key.S -> { c.split(); true }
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
            TopBar(c, onImport)
            Box(
                Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .pointerInput(Unit) { detectTapGestures { runCatching { focus.requestFocus() } } },
                contentAlignment = Alignment.Center
            ) {
                when {
                    engineProblem != null -> Notice("The video engine is not ready", engineProblem)
                    !c.hasClips -> EmptyState(onImport)
                    else -> Preview(c)
                }
                c.busy?.let { Busy(it) }
            }
            if (c.hasClips) Transport(c)
            TimelineView(c, onFocus = { runCatching { focus.requestFocus() } })
            StatusBar(c)
        }
        if (c.hasClips) {
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(Modifier.width(320.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp)) {
                val clip = c.selectedClip
                if (clip == null) ProjectPanel(c) else ClipPanel(c, clip)
            }
        }
    }
}

@Composable
private fun TopBar(c: VideoEditorController, onImport: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Video", style = MaterialTheme.typography.titleMedium)
            Text(
                if (c.hasClips) {
                    val (w, h) = c.project.frameSize()
                    "${c.project.clips.size} clip${if (c.project.clips.size == 1) "" else "s"} - ${formatTime(c.project.durationUs)} - $w x $h"
                } else "Trim, split and join clips",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(onClick = c::undo, enabled = c.canUndo) { Icon(EcIcons.Undo, contentDescription = "Undo (Ctrl+Z)") }
        IconButton(onClick = c::redo, enabled = c.canRedo) { Icon(EcIcons.Redo, contentDescription = "Redo (Ctrl+Y)") }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(onClick = onImport, enabled = c.ffmpeg != null) {
            Icon(EcIcons.Movie, contentDescription = null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Add clips")
        }
        Spacer(Modifier.width(8.dp))
        // Export (MP4 up to 4K) is built in stage 8.
        Button(onClick = {}, enabled = false) {
            Icon(EcIcons.Save, contentDescription = null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Export (soon)")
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
        Text("Add videos and photos to start", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            "Or drop them here. MP4, MOV, MKV, WebM, AVI and most photos.\nYour original files are never changed.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onImport) { Text("Add videos and photos...") }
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

@Composable
private fun Busy(text: String) {
    Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 6.dp, shadowElevation = 6.dp) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
            Text(text)
        }
    }
}

/** The finished video's frame (black bars where a clip has another shape) with the current picture. */
@Composable
private fun Preview(c: VideoEditorController) {
    val (fw, fh) = c.project.frameSize()
    Box(Modifier.padding(20.dp).fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            Modifier.aspectRatio(fw.toFloat() / fh).background(Color.Black)
                .semantics { contentDescription = "Video preview at ${formatTime(c.positionUs)}" }
        ) {
            val img = c.frame
            if (img != null) {
                Canvas(Modifier.fillMaxSize()) {
                    val s = minOf(size.width / img.width, size.height / img.height)
                    val w = img.width * s
                    val h = img.height * s
                    drawImage(
                        img, dstOffset = IntOffset(((size.width - w) / 2).roundToInt(), ((size.height - h) / 2).roundToInt()),
                        dstSize = IntSize(w.roundToInt(), h.roundToInt()), filterQuality = FilterQuality.Medium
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
        IconButton(onClick = { c.jumpCut(false) }) { Icon(EcIcons.SkipPrevious, contentDescription = "Previous cut") }
        FilledIconButton(onClick = c::togglePlay, modifier = Modifier.size(48.dp)) {
            Icon(if (c.playing) EcIcons.Pause else EcIcons.Play, contentDescription = if (c.playing) "Pause (Space)" else "Play (Space)")
        }
        IconButton(onClick = { c.jumpCut(true) }) { Icon(EcIcons.SkipNext, contentDescription = "Next cut") }
        Spacer(Modifier.weight(1f))
        FilledTonalButton(onClick = c::split) {
            Icon(EcIcons.Cut, contentDescription = null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Split (S)")
        }
        Spacer(Modifier.width(12.dp))
        Text("Zoom", style = MaterialTheme.typography.labelMedium)
        Slider(value = c.zoom, onValueChange = { c.zoom = it }, valueRange = 10f..300f, modifier = Modifier.width(140.dp))
    }
}

// ---------------------------------------------------------------- timeline

private val RULER = 24.dp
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
        Modifier.fillMaxWidth().height(RULER + TRACK + 20.dp).background(MaterialTheme.colorScheme.surfaceContainerLow)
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
                var x = 0f
                for (clip in c.project.clips) {
                    val w = clip.durationUs * pxPerUs
                    val d = drag?.takeIf { it.first == clip.id }
                    val shift = if (d != null && d.second == 'm') d.third else 0f
                    val left = x // its own start (the loop variable keeps changing)
                    ClipBox(
                        c, clip, selected = c.selected == clip.id, dragging = d != null,
                        modifier = Modifier.offset { IntOffset((left + shift).roundToInt(), 0) }
                            .width(with(density) { w.toDp() }).fillMaxHeight()
                            .then(if (d != null) Modifier.zIndex(1f) else Modifier),
                        startX = left, pxPerUs = pxPerUs, onFocus = onFocus,
                        onDrag = { kind, dx -> drag = if (kind == null) null else Triple(clip.id, kind, dx) }
                    )
                    x += w
                }
            }
        }
        // Playhead.
        val headX = with(density) { (c.positionUs * pxPerUs).toDp() }
        Box(Modifier.offset(x = headX - 1.dp).width(2.dp).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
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
            .semantics { contentDescription = "Clip ${clip.name}, ${formatTime(clip.durationUs)}" }
            .pointerInput(clip.id, pxPerUs, startX) {
                detectTapGestures { o ->
                    onFocus()
                    c.selected = clip.id
                    c.seek((startX + o.x / 1f).let { (it / pxPerUs).roundToLong() })
                }
            }
            .pointerInput(clip.id, pxPerUs, startX) {
                // Dragging the clip moves it between the others; it lands where it is let go.
                var dx = 0f
                detectDragGestures(
                    onDragStart = { onFocus(); c.pause(); c.selected = clip.id; dx = 0f; onDrag('m', 0f) },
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
            (if (clip.kind == ClipKind.Photo) "Photo  " else "") + formatTime(clip.durationUs) + (if (clip.muted) "  muted" else ""),
            style = MaterialTheme.typography.labelSmall, color = Color.White, maxLines = 1, overflow = TextOverflow.Clip,
            modifier = Modifier.align(Alignment.BottomStart).padding(4.dp).background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
                .padding(horizontal = 4.dp, vertical = 1.dp)
        )
        if (selected && !dragging) {
            // Each drag works from the clip as it was when the drag began, plus the total distance moved.
            var atStart by remember { mutableStateOf(clip) }
            if (clip.kind == ClipKind.Video) TrimHandle(Modifier.align(Alignment.CenterStart), "Trim start", { atStart = latestClip }, c::commit) { dx ->
                val cl = atStart
                c.trim(cl.id, cl.inUs + (dx / pxPerUs).roundToLong(), cl.outUs, live = true)
            }
            TrimHandle(Modifier.align(Alignment.CenterEnd), "Trim end", { atStart = latestClip }, c::commit) { dx ->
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
private fun StatusBar(c: VideoEditorController) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (c.hasClips) "Space play/pause - S split - Delete remove - arrows step - drag clips to reorder, edges to trim"
            else "Projects are not saved yet: saving arrives in stage 10.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f)
        )
        c.message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            TextButton(onClick = { c.message = null }) { Text("OK") }
        }
    }
}

// ---------------------------------------------------------------- side panels

@Composable
private fun ProjectPanel(c: VideoEditorController) {
    Text("Video shape", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(8.dp))
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Aspect.entries.forEach { a ->
            FilterChip(selected = c.project.aspect == a, onClick = { c.setAspect(a) }, label = { Text(if (a == Aspect.Auto) "Like first clip" else a.label) })
        }
    }
    Spacer(Modifier.height(16.dp))
    Text(
        "Click a clip to trim it, change its sound or delete it. Clips play one after another; drag them to change the order.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(16.dp))
    TextButton(onClick = c::clearAll) { Text("Remove all clips") }
}

@Composable
private fun ClipPanel(c: VideoEditorController, clip: Clip) {
    Text(clip.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Text(
        if (clip.kind == ClipKind.Photo) "Photo - ${clip.width} x ${clip.height}"
        else "Video - ${clip.width} x ${clip.height}" + (clip.fps?.let { " - %.0f fps".format(it) } ?: "") + if (clip.hasAudio) "" else " - no sound",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(16.dp))
    if (clip.kind == ClipKind.Video) {
        Text("Part used: ${formatTime(clip.inUs)} to ${formatTime(clip.outUs)} (${formatTime(clip.durationUs)})", style = MaterialTheme.typography.labelLarge)
        RangeSlider(
            value = clip.inUs.toFloat()..clip.outUs.toFloat(),
            onValueChange = { r -> c.trim(clip.id, r.start.roundToLong(), r.endInclusive.roundToLong(), live = true) },
            onValueChangeFinished = { c.commit() },
            valueRange = 0f..clip.sourceDurationUs.toFloat()
        )
    } else {
        Text("Shown for ${formatTime(clip.durationUs)}", style = MaterialTheme.typography.labelLarge)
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
            Text("Sound ${(clip.volume * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            Text("Mute", style = MaterialTheme.typography.labelMedium)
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
        OutlinedButton(onClick = { c.move(clip.id, index - 1) }, enabled = index > 0) { Text("Earlier") }
        OutlinedButton(onClick = { c.move(clip.id, index + 1) }, enabled = index < c.project.clips.lastIndex) { Text("Later") }
    }
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = c::split) { Text("Split at playhead") }
        OutlinedButton(onClick = c::duplicateSelected) { Text("Duplicate") }
    }
    Spacer(Modifier.height(8.dp))
    OutlinedButton(onClick = c::deleteSelected) {
        Icon(EcIcons.Delete, contentDescription = null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Delete clip")
    }
    Spacer(Modifier.height(16.dp))
    TextButton(onClick = { c.selected = null }) { Text("Done") }
}
