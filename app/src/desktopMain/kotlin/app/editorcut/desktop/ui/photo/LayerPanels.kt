package app.editorcut.desktop.ui.photo

import app.editorcut.desktop.core.designsystem.i18n.tr
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import app.editorcut.desktop.core.designsystem.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import app.editorcut.desktop.core.designsystem.IconButton
import androidx.compose.material3.MaterialTheme
import app.editorcut.desktop.core.designsystem.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import app.editorcut.desktop.core.designsystem.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.editorcut.desktop.core.photo.ImageLayer
import app.editorcut.desktop.core.photo.Layer
import app.editorcut.desktop.core.photo.LayerFonts
import app.editorcut.desktop.core.photo.Layers
import app.editorcut.desktop.core.photo.TextAlign
import app.editorcut.desktop.core.photo.TextLayer
import app.editorcut.desktop.photo.PanelTab
import app.editorcut.desktop.photo.PhotoEditorController
import app.editorcut.desktop.ui.EcIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Text and picture layers: add, list (top first), and the selected layer's settings. */
@Composable
internal fun LayersPanel(c: PhotoEditorController, onAddImage: () -> Unit) {
    Section(tr("Layers"), EcIcons.Layers)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = c::addText, modifier = Modifier.weight(1f)) {
            Icon(EcIcons.Text, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(tr("Add text"))
        }
        OutlinedButton(onClick = onAddImage, modifier = Modifier.weight(1f)) {
            Icon(EcIcons.Photo, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(tr("Add picture"))
        }
    }
    val layers = c.layers
    if (layers.isEmpty()) {
        Text(
            tr("Add text or a picture on top of the photo. Drag it on the photo to move it, pull a corner to resize it and the round handle to turn it."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }
    Column(Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)).padding(4.dp)) {
        layers.asReversed().forEachIndexed { i, layer ->
            LayerRow(c, layer, isTop = i == 0, isBottom = i == layers.size - 1)
        }
    }
    val selected = c.layer(c.selectedLayer)
    if (selected == null) {
        Text(tr("Click a layer to change it."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        LayerSettings(c, selected)
    }
}

private fun layerName(l: Layer) = when (l) {
    is TextLayer -> l.text.lineSequence().firstOrNull()?.trim()?.ifEmpty { null } ?: tr("Text")
    is ImageLayer -> l.image.name
}

@Composable
private fun LayerRow(c: PhotoEditorController, l: Layer, isTop: Boolean, isBottom: Boolean) {
    val selected = c.selectedLayer == l.id
    val name = layerName(l)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .clickable { c.selectedLayer = l.id }
            .semantics { contentDescription = tr("Layer {0}", name); this.selected = selected }
            .padding(start = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(if (l is TextLayer) EcIcons.Text else EcIcons.Photo, null, Modifier.size(18.dp))
        Text(
            name, Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
            color = if (l.visible) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
        )
        SmallIcon(if (l.visible) EcIcons.Visibility else EcIcons.VisibilityOff, if (l.visible) tr("Hide {0}", name) else tr("Show {0}", name)) {
            c.updateLayer(l.id) { it.with(visible = !it.visible) }
        }
        SmallIcon(EcIcons.ArrowUp, tr("Move {0} up", name), enabled = !isTop) { c.moveLayer(l.id, up = true) }
        SmallIcon(EcIcons.ArrowDown, tr("Move {0} down", name), enabled = !isBottom) { c.moveLayer(l.id, up = false) }
        SmallIcon(EcIcons.Delete, tr("Delete {0}", name)) { c.removeLayer(l.id) }
    }
}

@Composable
private fun SmallIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(34.dp)) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(18.dp))
    }
}

// Size slider is logarithmic: the middle is the normal size, the ends are 1/20 and 20 times.
private val LOG_MAX = log10(Layers.MAX_SCALE)
private fun scaleToSlider(s: Float) = (log10(s) / LOG_MAX).coerceIn(-1f, 1f)
private fun sliderToScale(v: Float) = 10f.pow(v * LOG_MAX)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LayerSettings(c: PhotoEditorController, l: Layer) {
    if (l is TextLayer) TextSettings(c, l)
    LabeledSlider(tr("Size"), "${(l.scale * 100).roundToInt()}%", scaleToSlider(l.scale), -1f..1f, c) { v ->
        c.updateLayer(l.id, live = true) { it.with(scale = sliderToScale(v)) }
    }
    LabeledSlider(tr("Turn"), "${l.rotation.roundToInt()}°", l.rotation, -180f..180f, c) { v ->
        c.updateLayer(l.id, live = true) { it.with(rotation = v.roundToInt().toFloat()) }
    }
    LabeledSlider(tr("Opacity"), "${(l.opacity * 100).roundToInt()}%", l.opacity, 0f..1f, c) { v ->
        c.updateLayer(l.id, live = true) { it.with(opacity = (v * 100).roundToInt() / 100f) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { c.updateLayer(l.id) { it.with(x = 0.5f, y = 0.5f) } }) { Text(tr("Centre")) }
        TextButton(onClick = { c.updateLayer(l.id) { it.with(rotation = 0f) } }, enabled = l.rotation != 0f) { Text(tr("Straighten")) }
        TextButton(onClick = { c.duplicateLayer(l.id) }) { Text(tr("Duplicate")) }
    }
}

@Composable
private fun LabeledSlider(
    label: String, value: String, position: Float, range: ClosedFloatingPointRange<Float>,
    c: PhotoEditorController, onChange: (Float) -> Unit
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(value, style = MaterialTheme.typography.labelLarge)
        }
        Slider(
            value = position.coerceIn(range.start, range.endInclusive), onValueChange = onChange,
            onValueChangeFinished = { c.commit() }, valueRange = range,
            modifier = Modifier.semantics { contentDescription = label }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TextSettings(c: PhotoEditorController, t: TextLayer) {
    OutlinedTextField(
        value = t.text,
        onValueChange = { v -> c.updateLayer(t.id, live = true) { (it as TextLayer).copy(text = Layers.safeText(v)) } },
        label = { Text(tr("Text")) },
        minLines = 2, maxLines = 6,
        modifier = Modifier.fillMaxWidth()
    )
    // Typing makes one undo step after a short pause, not one per letter.
    LaunchedEffect(t.id, t.text) {
        delay(700)
        c.commit()
    }
    FontPicker(t.font) { f -> c.updateLayer(t.id) { (it as TextLayer).copy(font = f) } }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(selected = t.bold, onClick = { c.updateLayer(t.id) { (it as TextLayer).copy(bold = !t.bold) } },
            label = { Text(tr("Bold"), fontWeight = FontWeight.Bold) })
        FilterChip(selected = t.italic, onClick = { c.updateLayer(t.id) { (it as TextLayer).copy(italic = !t.italic) } },
            label = { Text(tr("Italic")) })
        TextAlign.entries.forEach { a ->
            FilterChip(selected = t.align == a, onClick = { c.updateLayer(t.id) { (it as TextLayer).copy(align = a) } },
                label = { Text(when (a) { TextAlign.Left -> tr("Left"); TextAlign.Center -> tr("Centre"); TextAlign.Right -> tr("Right") }) })
        }
    }
    Text(tr("Colour"), style = MaterialTheme.typography.bodyMedium)
    ColourRow(tr("Text colour"), t.color) { col -> c.updateLayer(t.id) { (it as TextLayer).copy(color = col) } }

    SwitchLine(tr("Outline"), t.outline) { on -> c.updateLayer(t.id) { (it as TextLayer).copy(outline = on) } }
    if (t.outline) {
        ColourRow(tr("Outline colour"), t.outlineColor) { col -> c.updateLayer(t.id) { (it as TextLayer).copy(outlineColor = col) } }
        LabeledSlider(tr("Outline thickness"), "${(t.outlineWidth * 100).roundToInt()}", t.outlineWidth, 0.01f..0.3f, c) { v ->
            c.updateLayer(t.id, live = true) { (it as TextLayer).copy(outlineWidth = v) }
        }
    }
    SwitchLine(tr("Shadow"), t.shadow) { on -> c.updateLayer(t.id) { (it as TextLayer).copy(shadow = on) } }
    if (t.shadow) {
        LabeledSlider(tr("Shadow softness"), "${(t.shadowBlur * 100).roundToInt()}", t.shadowBlur, 0f..0.5f, c) { v ->
            c.updateLayer(t.id, live = true) { (it as TextLayer).copy(shadowBlur = v) }
        }
    }
}

@Composable
internal fun SwitchLine(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.semantics { contentDescription = label })
    }
}

@Composable
internal fun FontPicker(current: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }
    // Listing the computer's fonts can take a moment, so it is done off the screen thread.
    val families by produceState(emptyList<String>()) { value = withContext(Dispatchers.Default) { LayerFonts.families() } }
    Box {
        OutlinedButton(onClick = { open = true; filter = "" }, modifier = Modifier.fillMaxWidth().semantics { contentDescription = tr("Font: {0}", current) }) {
            Text(tr("Font: {0}", current), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 420.dp).width(300.dp)) {
            OutlinedTextField(
                value = filter, onValueChange = { filter = it.take(60) }, singleLine = true,
                label = { Text(tr("Search fonts")) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
            )
            val shown = families.filter { filter.isBlank() || it.contains(filter.trim(), ignoreCase = true) }
            shown.take(MAX_FONTS_SHOWN).forEach { f ->
                DropdownMenuItem(text = { Text(f, fontWeight = if (f == current) FontWeight.Bold else null) }, onClick = { open = false; onPick(f) })
            }
            if (shown.size > MAX_FONTS_SHOWN) {
                Text(tr("{0} more - type to search", shown.size - MAX_FONTS_SHOWN), Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private const val MAX_FONTS_SHOWN = 80

private val PALETTE = listOf(
    0xFFFFFFFF, 0xFF000000, 0xFF9E9E9E, 0xFFE53935, 0xFFFB8C00, 0xFFFDD835,
    0xFF43A047, 0xFF00897B, 0xFF1E88E5, 0xFF5E35B1, 0xFFD81B60, 0xFF6D4C41
).map { it.toInt() }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColourRow(label: String, selected: Int, onPick: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        PALETTE.forEach { col ->
            val on = (col or 0xFF000000.toInt()) == (selected or 0xFF000000.toInt())
            Box(
                Modifier.size(24.dp).clip(CircleShape).background(Color(col))
                    .border(if (on) 3.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                    .clickable { onPick((selected and 0xFF000000.toInt()) or (col and 0xFFFFFF)) }
                    .semantics { contentDescription = "$label #%06X".format(col and 0xFFFFFF); this.selected = on }
            )
        }
    }
    var hex by remember(selected) { mutableStateOf("#%06X".format(selected and 0xFFFFFF)) }
    OutlinedTextField(
        value = hex,
        onValueChange = { v ->
            hex = v.take(7)
            val m = Regex("^#?([0-9a-fA-F]{6})$").find(hex.trim())
            if (m != null) onPick((selected and 0xFF000000.toInt()) or m.groupValues[1].toInt(16))
        },
        label = { Text(tr("{0} (hex)", label)) }, singleLine = true, modifier = Modifier.width(170.dp)
    )
}

/**
 * Handles for the selected layer on top of the picture: drag to move, corners to resize, the round
 * handle to turn. Clicking a layer selects it; clicking elsewhere clears the selection.
 */
@Composable
internal fun LayerOverlay(c: PhotoEditorController, image: Rect) {
    val density = LocalDensity.current
    val touch = with(density) { 12.dp.toPx() }
    val handleGap = with(density) { 28.dp.toPx() }
    val boxPad = with(density) { 5.dp.toPx() }
    val accent = MaterialTheme.colorScheme.primary
    val rect by rememberUpdatedState(image)

    fun rotateHandle(l: Layer, w: Float, h: Float): Offset {
        val (_, lh) = Layers.size(l, w, h)
        val a = Math.toRadians(l.rotation.toDouble())
        val d = lh / 2f + boxPad + handleGap
        return Offset(l.x * w + (d * sin(a)).toFloat(), l.y * h - (d * cos(a)).toFloat())
    }

    Canvas(
        Modifier.fillMaxSize().pointerInput(density) {
            awaitEachGesture {
              try {
                val down = awaitFirstDown()
                val r = rect
                val w = r.width
                val h = r.height
                if (w < 1f || h < 1f) return@awaitEachGesture
                val start = down.position - r.topLeft
                val sel = c.layer(c.selectedLayer)?.takeIf { it.visible }
                // What does this drag do?
                var mode = 0 // 1 move, 2 resize, 3 turn
                var target: Layer? = null
                if (sel != null) {
                    if ((rotateHandle(sel, w, h) - start).getDistance() <= touch * 1.3f) { mode = 3; target = sel }
                    else if (Layers.corners(sel, w, h, boxPad).any { (x, y) -> hypot(x - start.x, y - start.y) <= touch }) { mode = 2; target = sel }
                }
                if (mode == 0) {
                    val i = Layers.hit(c.layers, start.x, start.y, w, h, pad = touch / 2f)
                    if (i < 0) { c.selectedLayer = null; return@awaitEachGesture }
                    target = c.layers[i]
                    c.selectedLayer = target.id
                    if (c.panel != PanelTab.Layers) c.panel = PanelTab.Layers
                    mode = 1
                }
                val t = target ?: return@awaitEachGesture
                down.consume()
                var moved = false
                var lastSet: Layer = t
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) break
                    if (ch.positionChange() == Offset.Zero) continue
                    ch.consume()
                    // Something else (Undo, the panel) changed the layer: stop this drag.
                    if (c.layer(t.id) != lastSet) { moved = false; break }
                    moved = true
                    val p = ch.position - r.topLeft
                    c.updateLayer(t.id, live = true) { cur ->
                        when (mode) {
                            1 -> cur.with(x = t.x + (p.x - start.x) / w, y = t.y + (p.y - start.y) / h)
                            2 -> cur.with(scale = Layers.scaleFor(t, t.scale, start.x, start.y, p.x, p.y, w, h))
                            else -> cur.with(rotation = Layers.rotationFor(t, p.x, p.y, w, h))
                        }
                    }
                    lastSet = c.layer(t.id) ?: break
                }
                if (moved) c.commit()
              } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
              } catch (e: Exception) {
                c.selectedLayer = null
                c.message = tr("Could not change the layer: {0}", e.message ?: e.javaClass.simpleName)
              }
            }
        }.semantics { contentDescription = tr("Layer handles") }
    ) {
        val l = c.layer(c.selectedLayer)?.takeIf { it.visible } ?: return@Canvas
        drawSelection(l, image, accent, boxPad) { rotateHandle(l, image.width, image.height) }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSelection(
    l: Layer, image: Rect, accent: Color, boxPad: Float, handleAt: () -> Offset
) {
    runCatching {
        val w = image.width
        val h = image.height
        if (w < 1f || h < 1f) return@runCatching
        val o = image.topLeft
        val corners = Layers.corners(l, w, h, boxPad).map { (x, y) -> Offset(x, y) + o }
        val path = Path().apply {
            moveTo(corners[0].x, corners[0].y)
            corners.drop(1).forEach { lineTo(it.x, it.y) }
            close()
        }
        drawPath(path, Color.Black.copy(alpha = 0.45f), style = Stroke(4f))
        drawPath(path, accent, style = Stroke(2f))
        val topMid = Offset((corners[0].x + corners[1].x) / 2f, (corners[0].y + corners[1].y) / 2f)
        val handle = handleAt() + o
        drawLine(accent, topMid, handle, strokeWidth = 2f)
        drawCircle(Color.White, radius = 7f, center = handle)
        drawCircle(accent, radius = 7f, center = handle, style = Stroke(2.5f))
        val s = 9f
        corners.forEach {
            drawRect(Color.White, Offset(it.x - s / 2, it.y - s / 2), Size(s, s))
            drawRect(accent, Offset(it.x - s / 2, it.y - s / 2), Size(s, s), style = Stroke(2f))
        }
    }
}
