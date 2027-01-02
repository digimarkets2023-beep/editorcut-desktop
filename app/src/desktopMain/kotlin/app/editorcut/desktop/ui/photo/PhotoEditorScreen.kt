package app.editorcut.desktop.ui.photo

import app.editorcut.desktop.core.designsystem.i18n.tr
import app.editorcut.desktop.core.designsystem.mascot.CuttoMood
import app.editorcut.desktop.core.designsystem.mascot.TaskOverlay
import app.editorcut.desktop.core.designsystem.rememberDissolve
import app.editorcut.desktop.core.designsystem.rememberWorkSweep
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import app.editorcut.desktop.ui.AlertDialog
import app.editorcut.desktop.core.designsystem.Button
import app.editorcut.desktop.core.designsystem.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import app.editorcut.desktop.core.designsystem.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import app.editorcut.desktop.core.designsystem.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import app.editorcut.desktop.core.designsystem.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.editorcut.desktop.core.photo.CropAspect
import app.editorcut.desktop.core.photo.CropDrag
import app.editorcut.desktop.core.photo.CropHandle
import app.editorcut.desktop.core.photo.CropRect
import app.editorcut.desktop.core.photo.PhotoFormat
import app.editorcut.desktop.core.photo.PhotoGeometry
import app.editorcut.desktop.core.photo.Resize
import app.editorcut.desktop.core.photo.SaveOptions
import app.editorcut.desktop.photo.PhotoEditorController
import app.editorcut.desktop.photo.PanelTab
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import app.editorcut.desktop.ui.EcIcons
import kotlin.math.min
import kotlin.math.roundToInt

/** Photo editor: picture in the middle, tools on the right. */
@Composable
fun PhotoEditorScreen(
    controller: PhotoEditorController,
    onOpen: () -> Unit,
    onSave: (SaveOptions) -> Unit,
    dropTarget: Modifier = Modifier,
    onAddImageLayer: () -> Unit = {}
) {
    Row(Modifier.fillMaxSize().then(dropTarget)) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            TopBar(controller, onOpen, onSaveClick = { controller.saveDialogOpen = true })
            Box(
                Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLowest),
                contentAlignment = Alignment.Center
            ) {
                if (controller.photo == null) EmptyState(onOpen) else Picture(controller)
                controller.busy?.let { TaskOverlay(it, null, if (controller.saving) CuttoMood.Painting else CuttoMood.Scanning, onCancel = controller::cancelBusy) }
                AiBusyOverlay(controller)
            }
            StatusBar(controller)
        }
        if (controller.photo != null) {
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            ToolPanel(controller, Modifier.width(360.dp).fillMaxHeight(), onAddImageLayer)
        }
    }
    if (controller.saveDialogOpen && controller.photo != null) {
        SaveDialog(controller, onDismiss = { controller.saveDialogOpen = false }, onConfirm = { controller.saveDialogOpen = false; onSave(it) })
    }
    if (controller.pendingOpen != null) {
        DiscardDialog(onDiscard = controller::confirmPendingOpen, onKeep = { controller.pendingOpen = null })
    }
}

@Composable
private fun TopBar(c: PhotoEditorController, onOpen: () -> Unit, onSaveClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(c.file?.name ?: tr("Edit photo"), style = MaterialTheme.typography.titleMedium, maxLines = 1)
            c.photo?.let { p ->
                Text(
                    "${p.width} x ${p.height} - ${p.format.label}" + (c.photo?.exif?.let { e -> listOfNotNull(e.make, e.model).joinToString(" ").takeIf { it.isNotBlank() }?.let { " - $it" } } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (c.photo != null && !c.edits.isColorIdentity) {
            CompareButton(c)
            Spacer(Modifier.width(8.dp))
        }
        IconButton(onClick = c::undo, enabled = c.canUndo) { Icon(EcIcons.Undo, contentDescription = tr("Undo (Ctrl+Z)")) }
        IconButton(onClick = c::redo, enabled = c.canRedo) { Icon(EcIcons.Redo, contentDescription = tr("Redo (Ctrl+Y)")) }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(onClick = onOpen) {
            Icon(EcIcons.Photo, contentDescription = null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(tr("Open"))
        }
        Spacer(Modifier.width(8.dp))
        Button(onClick = onSaveClick, enabled = c.photo != null && c.busy == null) {
            Icon(EcIcons.Save, contentDescription = null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(tr("Save as..."))
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun EmptyState(onOpen: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
        Surface(color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer, shape = MaterialTheme.shapes.large) {
            Icon(EcIcons.Photo, contentDescription = null, Modifier.padding(20.dp).size(40.dp))
        }
        Spacer(Modifier.height(20.dp))
        Text(tr("Open a photo to start"), style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            tr("Or drop a photo here. JPEG, PNG, WebP, GIF, BMP, TIFF and ICO.\nYour original file is never changed."),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onOpen) { Text(tr("Open photo...")) }
    }
}

@Composable
private fun StatusBar(c: PhotoEditorController) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        val out = c.outputSize
        Text(
            if (out != null) tr("Saved size: {0} px", out) + (if (c.hasUnsavedChanges) "  -  " + tr("unsaved changes") else "") else tr("No photo open"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        c.message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            TextButton(onClick = { c.message = null }) { Text(tr("OK")) }
        }
    }
}

/** The picture, fitted to the space; in crop mode the whole picture with the crop box on top. */
@Composable
private fun Picture(c: PhotoEditorController) {
    val bmp = c.preview ?: return
    val dissolve = rememberDissolve(bmp, c.step)
    val sweep = rememberWorkSweep(c.aiTask != null)
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().padding(24.dp)) {
        val boxW = with(density) { maxWidth.toPx() }
        val boxH = with(density) { maxHeight.toPx() }
        if (boxW < 1f || boxH < 1f || bmp.width < 1 || bmp.height < 1) return@BoxWithConstraints
        val scale = min(boxW / bmp.width, boxH / bmp.height)
        val w = bmp.width * scale
        val h = bmp.height * scale
        val origin = Offset((boxW - w) / 2f, (boxH - h) / 2f)
        val imageRect = Rect(origin, Size(w, h))
        val description = tr("Photo preview") + if (c.cropMode) ", " + tr("crop box shown") else ""
        Canvas(Modifier.fillMaxSize().semantics { contentDescription = description }) {
            // Squares behind the picture show where it is see-through (e.g. after removing the background).
            checkerboard(imageRect, Color(0xFFF2F2F2), Color(0xFFD6D6D6), 10f)
            drawImage(
                bmp,
                srcOffset = IntOffset.Zero, srcSize = IntSize(bmp.width, bmp.height),
                dstOffset = IntOffset(origin.x.roundToInt(), origin.y.roundToInt()),
                dstSize = IntSize(w.roundToInt(), h.roundToInt()),
                filterQuality = FilterQuality.High
            )
            dissolve.draw(this, imageRect) { old ->
                drawImage(
                    old, IntOffset.Zero, IntSize(old.width, old.height), IntOffset(origin.x.roundToInt(), origin.y.roundToInt()),
                    IntSize(w.roundToInt(), h.roundToInt()), filterQuality = FilterQuality.Low
                )
            }
            sweep?.draw(this, imageRect)
        }
        if (c.cropMode) CropOverlay(c, imageRect) else LayerOverlay(c, imageRect)
    }
}

@Composable
private fun CropOverlay(c: PhotoEditorController, image: Rect) {
    val frame = c.frameSize ?: return
    val accent = MaterialTheme.colorScheme.primary
    val touch = with(LocalDensity.current) { 14.dp.toPx() }
    // Box shape in fractions (width / height), or null for free.
    val aspect = when (val a = c.cropAspect) {
        CropAspect.Free -> null
        CropAspect.Original -> 1f // the rotated picture's own shape
        else -> a.ratio!! * frame.height / frame.width
    }
    var handle by remember { mutableStateOf<CropHandle?>(null) }
    var start by remember { mutableStateOf(CropRect()) }
    var total by remember { mutableStateOf(Offset.Zero) }
    Canvas(
        Modifier.fillMaxSize().pointerInput(image, aspect) {
            detectDragGestures(
                onDragStart = { p ->
                    val r = c.edits.crop
                    handle = CropDrag.hit(
                        image.left + r.left * image.width, image.top + r.top * image.height,
                        image.left + r.right * image.width, image.top + r.bottom * image.height,
                        p.x, p.y, touch
                    )
                    start = r
                    total = Offset.Zero
                },
                onDrag = { change, amount ->
                    val h = handle ?: return@detectDragGestures
                    change.consume()
                    total += amount
                    c.preview(c.edits.copy(crop = CropDrag.drag(start, h, total.x / image.width, total.y / image.height, aspect)))
                },
                onDragEnd = { if (handle != null) c.commit(); handle = null },
                onDragCancel = { if (handle != null) c.commit(); handle = null }
            )
        }
    ) {
        val r = c.edits.crop
        val box = Rect(image.left + r.left * image.width, image.top + r.top * image.height, image.left + r.right * image.width, image.top + r.bottom * image.height)
        val dim = Color.Black.copy(alpha = 0.55f)
        // Darken everything outside the box (one shape with a hole, so no seams).
        val outside = androidx.compose.ui.graphics.Path().apply {
            fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
            addRect(image)
            addRect(box)
        }
        drawPath(outside, dim)
        // Rule-of-thirds guides.
        val guide = Color.White.copy(alpha = 0.6f)
        for (i in 1..2) {
            val x = box.left + box.width * i / 3f
            val y = box.top + box.height * i / 3f
            drawLine(guide, Offset(x, box.top), Offset(x, box.bottom), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
            drawLine(guide, Offset(box.left, y), Offset(box.right, y), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        }
        drawRect(Color.White, box.topLeft, box.size, style = Stroke(2f))
        // Corner handles.
        val l = 22f
        val t = 5f
        for ((x, y) in listOf(box.left to box.top, box.right to box.top, box.left to box.bottom, box.right to box.bottom)) {
            val sx = if (x == box.left) 1f else -1f
            val sy = if (y == box.top) 1f else -1f
            drawRect(accent, Offset(if (sx > 0) x - t / 2 else x - l + t / 2, y - t / 2), Size(l, t))
            drawRect(accent, Offset(x - t / 2, if (sy > 0) y - t / 2 else y - l + t / 2), Size(t, l))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolPanel(c: PhotoEditorController, modifier: Modifier, onAddImage: () -> Unit) {
    Column(modifier) {
        PrimaryTabRow(selectedTabIndex = c.panel.ordinal) {
            PanelTab.entries.forEach { t ->
                Tab(selected = c.panel == t, onClick = { c.panel = t; if (t != PanelTab.Crop && c.cropMode) c.toggleCrop() }) {
                    Text(tr(t.label), Modifier.padding(vertical = 14.dp), maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        // Each tab keeps its own scroll position.
        val scroll = remember(c.panel) { androidx.compose.foundation.ScrollState(0) }
        Column(Modifier.weight(1f).verticalScroll(scroll).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (c.panel) {
                PanelTab.Crop -> ShapePanel(c)
                PanelTab.Adjust -> AdjustPanel(c)
                PanelTab.Curves -> CurvesPanel(c)
                PanelTab.Filters -> FiltersPanel(c)
                PanelTab.Layers -> LayersPanel(c, onAddImage)
                PanelTab.Ai -> AiPanel(c)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            TextButton(onClick = c::resetAll, enabled = !c.edits.isIdentity) { Text(tr("Undo all edits")) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShapePanel(c: PhotoEditorController) {
    run {
        Section(tr("Crop"), EcIcons.Crop)
        if (c.cropMode) {
            Button(onClick = c::toggleCrop, modifier = Modifier.fillMaxWidth()) { Text(tr("Done cropping")) }
        } else {
            FilledTonalButton(onClick = c::toggleCrop, modifier = Modifier.fillMaxWidth()) { Text(tr("Crop")) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CropAspect.entries.forEach { a ->
                FilterChip(
                    selected = c.cropAspect == a,
                    onClick = {
                        c.cropAspect = a
                        val frame = c.frameSize ?: return@FilterChip
                        val ratio = when (a) {
                            CropAspect.Free -> null
                            CropAspect.Original -> frame.width.toFloat() / frame.height
                            else -> a.ratio
                        }
                        if (ratio != null) c.commit(c.edits.copy(crop = PhotoGeometry.cropForRatio(frame, ratio, c.edits.crop)))
                        if (!c.cropMode) c.toggleCrop()
                    },
                    label = { Text(tr(a.label)) }
                )
            }
        }
        TextButton(onClick = { c.commit(c.edits.copy(crop = CropRect())) }, enabled = !c.edits.crop.isFull) { Text(tr("Reset crop")) }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Section(tr("Rotate and flip"), EcIcons.RotateRight)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ToolButton(EcIcons.RotateLeft, tr("Rotate left (Ctrl+Shift+R)")) { c.commit(c.edits.rotateLeft()) }
            ToolButton(EcIcons.RotateRight, tr("Rotate right (Ctrl+R)")) { c.commit(c.edits.rotateRight()) }
            ToolButton(EcIcons.Flip, tr("Flip left to right")) { c.commit(c.edits.flipHorizontally()) }
            ToolButton(EcIcons.Flip, tr("Flip top to bottom"), rotate = true) { c.commit(c.edits.flipVertically()) }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Section(tr("Straighten"), EcIcons.Straighten)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Slider(
                value = c.edits.straighten,
                onValueChange = { c.preview(c.edits.copy(straighten = (it * 10).roundToInt() / 10f)) },
                onValueChangeFinished = { c.commit() },
                valueRange = -45f..45f,
                modifier = Modifier.weight(1f).semantics { contentDescription = tr("Straighten angle") }
            )
            Text("%.1f°".format(c.edits.straighten), Modifier.width(52.dp), textAlign = TextAlign.End)
        }
        TextButton(onClick = { c.commit(c.edits.copy(straighten = 0f)) }, enabled = c.edits.straighten != 0f) { Text(tr("Reset straighten")) }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Section(tr("Resize"), EcIcons.Resize)
        ResizeTool(c)
    }
}

@Composable
internal fun Section(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(title, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun ToolButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, rotate: Boolean = false, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, contentPadding = androidx.compose.foundation.layout.PaddingValues(10.dp)) {
        Icon(
            icon, contentDescription = label,
            modifier = Modifier.size(20.dp).then(if (rotate) Modifier.rotate(90f) else Modifier)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResizeTool(c: PhotoEditorController) {
    val photo = c.photo ?: return
    val cropped = PhotoGeometry.croppedSize(photo.width, photo.height, c.edits)
    val out = c.outputSize ?: cropped
    var lock by remember { mutableStateOf(true) }
    var w by remember(out) { mutableStateOf(out.width.toString()) }
    var h by remember(out) { mutableStateOf(out.height.toString()) }
    fun apply(changed: Char) {
        val wi = w.toIntOrNull()?.takeIf { it in 1..PhotoGeometry.MAX_SIDE }
        val hi = h.toIntOrNull()?.takeIf { it in 1..PhotoGeometry.MAX_SIDE }
        val r: Resize? = when {
            lock && changed == 'w' && wi != null -> Resize.Width(wi)
            lock && changed == 'h' && hi != null -> Resize.Height(hi)
            !lock && wi != null && hi != null -> Resize.Exact(wi, hi)
            else -> null
        }
        if (r != null) c.commit(c.edits.copy(resize = if (r == Resize.Width(cropped.width) || r == Resize.Height(cropped.height)) null else r))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = w, onValueChange = { v -> w = v.filter(Char::isDigit).take(5) },
            label = { Text(tr("Width")) }, singleLine = true, modifier = Modifier.weight(1f),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { apply('w') })
        )
        IconToggleButton(checked = lock, onCheckedChange = { lock = it }) {
            Icon(if (lock) EcIcons.Lock else EcIcons.LockOpen, contentDescription = if (lock) tr("Keep shape: on") else tr("Keep shape: off"))
        }
        OutlinedTextField(
            value = h, onValueChange = { v -> h = v.filter(Char::isDigit).take(5) },
            label = { Text(tr("Height")) }, singleLine = true, modifier = Modifier.weight(1f),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { apply('h') })
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val changedW = w != out.width.toString()
        val changedH = h != out.height.toString()
        FilledTonalButton(onClick = { apply(if (changedH && !changedW) 'h' else 'w') }, enabled = changedW || changedH) { Text(tr("Apply size")) }
        TextButton(onClick = { c.commit(c.edits.copy(resize = null)) }, enabled = c.edits.resize != null) { Text(tr("Original size")) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(25, 50, 75).forEach { p ->
            FilterChip(selected = c.edits.resize == Resize.Percent(p), onClick = { c.commit(c.edits.copy(resize = Resize.Percent(p))) }, label = { Text("$p%") })
        }
        listOf(3840, 1920, 1280).forEach { px ->
            FilterChip(
                selected = c.edits.resize == Resize.LongSide(px),
                onClick = { c.commit(c.edits.copy(resize = Resize.LongSide(px))) },
                label = { Text(if (px == 3840) "4K" else "${px}px") }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SaveDialog(c: PhotoEditorController, onDismiss: () -> Unit, onConfirm: (SaveOptions) -> Unit) {
    var o by remember { mutableStateOf(c.saveOptions) }
    val exif = c.photo?.exif
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Save as")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.width(420.dp)) {
                Text(tr("Format"), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PhotoFormat.writable.forEach { f ->
                        FilterChip(selected = o.format == f, onClick = { o = o.copy(format = f) }, label = { Text(f.label) })
                    }
                }
                if (!o.format.alpha && c.photo?.hasAlpha == true) {
                    Text(tr("{0} has no transparency: see-through parts become white.", o.format.label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (o.format.quality) {
                    Text(tr("Quality: {0}", o.quality), style = MaterialTheme.typography.labelLarge)
                    Slider(
                        value = o.quality.toFloat(), onValueChange = { o = o.copy(quality = it.roundToInt()) }, valueRange = 1f..100f,
                        modifier = Modifier.semantics { contentDescription = tr("Quality") }
                    )
                }
                if (o.format.metadata && exif != null && exif.hasKeepable(true)) {
                    SwitchRow(tr("Keep camera details"), tr("Camera, date, exposure and copyright. Thumbnails, owner names and maker notes are always removed."), o.keepCameraDetails) {
                        o = o.copy(keepCameraDetails = it, keepLocation = o.keepLocation && it)
                    }
                    if (exif.hasLocation && o.keepCameraDetails) {
                        SwitchRow(tr("Keep location (GPS)"), tr("Anyone you share the photo with can see where it was taken."), o.keepLocation) {
                            o = o.copy(keepLocation = it)
                        }
                    }
                } else if (!o.format.metadata) {
                    Text(tr("Camera details are not saved in {0}.", o.format.label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text(tr("Camera details: none in this photo."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(tr("Size: {0} px", c.outputSize), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { Button(onClick = { onConfirm(o) }) { Text(tr("Choose where to save...")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } }
    )
}

@Composable
internal fun SwitchRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.semantics { contentDescription = title })
    }
}

/** Asks before throwing away unsaved edits. */
@Composable
fun DiscardDialog(onDiscard: () -> Unit, onKeep: () -> Unit, text: String? = null, document: Boolean = false) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(if (text == null) tr("Discard changes?") else tr("Close EditorCut?")) },
        text = { Text(text ?: if (document) tr("Your changes to this document are not saved.") else tr("Your edits to this photo are not saved.")) },
        confirmButton = { TextButton(onClick = onDiscard) { Text(tr("Discard")) } },
        dismissButton = { Button(onClick = onKeep) { Text(tr("Keep editing")) } }
    )
}
