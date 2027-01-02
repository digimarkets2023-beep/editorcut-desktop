package app.editorcut.desktop.ui.photo

import app.editorcut.desktop.core.designsystem.i18n.tr
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import app.editorcut.desktop.core.designsystem.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import app.editorcut.desktop.core.designsystem.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.editorcut.desktop.core.photo.Adjustments
import app.editorcut.desktop.core.photo.CurveChannel
import app.editorcut.desktop.core.photo.CurvePoint
import app.editorcut.desktop.core.photo.Curves
import app.editorcut.desktop.core.photo.Looks
import app.editorcut.desktop.photo.PhotoEditorController
import app.editorcut.desktop.ui.EcIcons
import kotlin.math.abs
import kotlin.math.roundToInt

/** Light and colour sliders. Click a value to reset that slider. */
@Composable
internal fun AdjustPanel(c: PhotoEditorController) {
    Section(tr("Light and colour"), EcIcons.Straighten)
    Adjustments.fields.forEach { f ->
        val v = f.get(c.edits.adjust)
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr(f.label), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { c.commit(c.edits.copy(adjust = f.set(c.edits.adjust, 0f))) }, enabled = v != 0f) {
                    Text((v * 100).roundToInt().let { if (it > 0) "+$it" else "$it" }, style = MaterialTheme.typography.labelLarge)
                }
            }
            Slider(
                value = v,
                onValueChange = { c.preview(c.edits.copy(adjust = f.set(c.edits.adjust, (it * 100).roundToInt() / 100f))) },
                onValueChangeFinished = { c.commit() },
                valueRange = -1f..1f,
                modifier = Modifier.semantics { contentDescription = tr(f.label) }
            )
        }
    }
    TextButton(onClick = { c.commit(c.edits.copy(adjust = Adjustments.NONE)) }, enabled = !c.edits.adjust.isIdentity) { Text(tr("Reset light and colour")) }
}

/** Tone curves with the picture's brightness spread behind them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CurvesPanel(c: PhotoEditorController) {
    var channel by remember { mutableStateOf(CurveChannel.Rgb) }
    var selected by remember(channel) { mutableStateOf<Int?>(null) }
    Section(tr("Curves"), EcIcons.Straighten)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        CurveChannel.entries.forEach { ch ->
            FilterChip(selected = channel == ch, onClick = { channel = ch }, label = { Text(tr(ch.label)) })
        }
    }
    Text(
        tr("Click the line to add a point, drag points to change the tones. Up to {0} points.", Curves.MAX_POINTS),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    CurveEditor(c, channel, selected, onSelect = { selected = it })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val points = c.edits.curves.get(channel)
        OutlinedButton(
            onClick = {
                val i = selected ?: return@OutlinedButton
                c.commit(c.edits.copy(curves = c.edits.curves.with(channel, points.filterIndexed { j, _ -> j != i })))
                selected = null
            },
            enabled = selected.let { it != null && it > 0 && it < points.size - 1 }
        ) { Text(tr("Remove point")) }
        TextButton(onClick = { c.commit(c.edits.copy(curves = c.edits.curves.with(channel, Curves.LINE))); selected = null }, enabled = !Curves.isLine(points)) {
            Text(tr("Reset {0}", tr(channel.label)))
        }
    }
    TextButton(onClick = { c.commit(c.edits.copy(curves = Curves())) }, enabled = !c.edits.curves.isIdentity) { Text(tr("Reset all curves")) }
}

/** Smallest distance between two neighbouring curve points. */
private const val MIN_GAP = 0.01f

@Composable
private fun CurveEditor(c: PhotoEditorController, channel: CurveChannel, selected: Int?, onSelect: (Int?) -> Unit) {
    val points = c.edits.curves.get(channel)
    val lineColour = when (channel) {
        CurveChannel.Rgb -> MaterialTheme.colorScheme.onSurface
        CurveChannel.Red -> Color(0xFFE53935)
        CurveChannel.Green -> Color(0xFF43A047)
        CurveChannel.Blue -> Color(0xFF1E88E5)
    }
    val grid = MaterialTheme.colorScheme.outlineVariant
    val histColour = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
    val accent = MaterialTheme.colorScheme.primary
    val hist = c.histogram
    Canvas(
        Modifier.fillMaxWidth().aspectRatio(1f)
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, grid, RoundedCornerShape(8.dp))
            .semantics { contentDescription = tr("Tone curve: {0}", tr(channel.label)) }
            .pointerInput(channel) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    fun toCurve(o: Offset) = CurvePoint((o.x / w).coerceIn(0f, 1f), (1f - o.y / h).coerceIn(0f, 1f))
                    var pts = c.edits.curves.get(channel)
                    val touch = 14.dp.toPx()
                    var index = pts.indexOfFirst { abs(it.x * w - down.position.x) < touch && abs((1f - it.y) * h - down.position.y) < touch }
                    if (index < 0) {
                        if (pts.size >= Curves.MAX_POINTS) return@awaitEachGesture
                        val np = toCurve(down.position)
                        // Points need some room between them (the curve keeps only one point per position).
                        if (pts.any { abs(it.x - np.x) < MIN_GAP * 2 }) return@awaitEachGesture
                        pts = (pts + np).sortedBy { it.x }
                        index = pts.indexOf(np)
                        c.preview(c.edits.copy(curves = c.edits.curves.with(channel, pts)))
                    }
                    onSelect(index)
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        if (ch.positionChange() != Offset.Zero) {
                            ch.consume()
                            val p = toCurve(ch.position)
                            val last = pts.size - 1
                            val x = when (index) {
                                0, last -> pts[index].x // the ends only move up and down
                                else -> {
                                    val lo = pts[index - 1].x + MIN_GAP
                                    val hi = pts[index + 1].x - MIN_GAP
                                    if (lo <= hi) p.x.coerceIn(lo, hi) else pts[index].x
                                }
                            }
                            pts = pts.toMutableList().also { it[index] = CurvePoint(x, p.y) }
                            c.preview(c.edits.copy(curves = c.edits.curves.with(channel, pts)))
                        }
                    }
                    c.commit()
                }
            }
    ) {
        val w = size.width
        val h = size.height
        if (hist != null) {
            val max = hist.max().coerceAtLeast(1).toFloat()
            val bw = w / 256f
            for (i in 0..255) {
                val bh = h * (hist[i] / max) * 0.9f
                drawRect(histColour, Offset(i * bw, h - bh), androidx.compose.ui.geometry.Size(bw + 0.5f, bh))
            }
        }
        for (i in 1..3) {
            drawLine(grid, Offset(w * i / 4f, 0f), Offset(w * i / 4f, h))
            drawLine(grid, Offset(0f, h * i / 4f), Offset(w, h * i / 4f))
        }
        drawLine(grid, Offset(0f, h), Offset(w, 0f))
        val table = Curves.table(points)
        val path = Path()
        for (i in 0..255) {
            val x = w * i / 255f
            val y = h * (1f - table[i])
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, lineColour, style = Stroke(2.5f))
        points.forEachIndexed { i, p ->
            val o = Offset(p.x * w, (1f - p.y) * h)
            drawCircle(if (i == selected) accent else lineColour, radius = if (i == selected) 7f else 5f, center = o)
        }
    }
}

/** Ready-made looks with live thumbnails of the current photo, and a strength slider. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FiltersPanel(c: PhotoEditorController) {
    Section(tr("Filters"), EcIcons.Photo)
    val current = c.edits.look
    if (current != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Strength"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text("${(c.edits.lookStrength * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge)
        }
        Slider(
            value = c.edits.lookStrength,
            onValueChange = { c.preview(c.edits.copy(lookStrength = (it * 100).roundToInt() / 100f)) },
            onValueChangeFinished = { c.commit() },
            valueRange = 0f..1f,
            modifier = Modifier.semantics { contentDescription = tr("Filter strength") }
        )
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LookTile(tr("None"), c.lookThumbs[""], current == null) { c.commit(c.edits.copy(look = null, lookStrength = 1f)) }
        Looks.all.forEach { look ->
            LookTile(tr(look.name), c.lookThumbs[look.id], current == look.id) {
                c.commit(c.edits.copy(look = look.id, lookStrength = if (current == look.id) c.edits.lookStrength else 1f))
            }
        }
    }
}

@Composable
private fun LookTile(name: String, thumb: androidx.compose.ui.graphics.ImageBitmap?, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        Modifier.width(88.dp).clip(shape).clickable(onClick = onClick).semantics { contentDescription = tr("Filter {0}", name); this.selected = selected },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(shape)
                .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, shape)
                .padding(if (selected) 3.dp else 1.dp)
        ) {
            if (thumb != null) {
                Image(thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(8.dp)))
            }
        }
        Text(
            name, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp),
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
        )
    }
}

/** Press and hold to see the photo without colour changes. */
@Composable
internal fun CompareButton(c: PhotoEditorController) {
    // If the button goes away while held (e.g. Undo removes the colour edits), show the colours again.
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { c.showOriginal(false) } }
    OutlinedButton(
        onClick = {},
        modifier = Modifier.semantics { contentDescription = tr("Hold to see the original colours") }.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                c.showOriginal(true)
                try {
                    do { val ev = awaitPointerEvent() } while (ev.changes.any { it.pressed })
                } finally {
                    c.showOriginal(false)
                }
            }
        }
    ) { Text(if (c.compare) tr("Original") else tr("Hold to compare")) }
}
