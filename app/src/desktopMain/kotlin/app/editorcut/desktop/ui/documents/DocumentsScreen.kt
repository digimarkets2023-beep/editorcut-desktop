package app.editorcut.desktop.ui.documents

import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.editorcut.desktop.core.designsystem.Button
import app.editorcut.desktop.core.designsystem.EditorCutColors
import app.editorcut.desktop.core.designsystem.FilledTonalButton
import app.editorcut.desktop.core.designsystem.IconButton
import app.editorcut.desktop.core.designsystem.Motion
import app.editorcut.desktop.core.designsystem.OutlinedButton
import app.editorcut.desktop.core.designsystem.TextButton
import app.editorcut.desktop.core.designsystem.i18n.tr
import app.editorcut.desktop.core.designsystem.isMotionOff
import app.editorcut.desktop.core.designsystem.mascot.TaskOverlay
import app.editorcut.desktop.core.documents.Area
import app.editorcut.desktop.core.documents.DocFont
import app.editorcut.desktop.core.documents.DocKind
import app.editorcut.desktop.core.documents.DocPage
import app.editorcut.desktop.core.documents.FieldKind
import app.editorcut.desktop.core.documents.FormBox
import app.editorcut.desktop.core.documents.LineStyle
import app.editorcut.desktop.core.documents.Mark
import app.editorcut.desktop.core.documents.MarkPainter
import app.editorcut.desktop.core.documents.NoteMark
import app.editorcut.desktop.core.documents.PageImages
import app.editorcut.desktop.core.documents.PageRanges
import app.editorcut.desktop.core.documents.PenMark
import app.editorcut.desktop.core.documents.PictureMark
import app.editorcut.desktop.core.documents.ShapeKind
import app.editorcut.desktop.core.documents.ShapeMark
import app.editorcut.desktop.core.documents.SignatureMark
import app.editorcut.desktop.core.documents.Spot
import app.editorcut.desktop.core.documents.TextMark
import app.editorcut.desktop.core.documents.WebLink
import app.editorcut.desktop.core.documents.Word
import app.editorcut.desktop.core.documents.WordsMark
import app.editorcut.desktop.core.documents.WriteOptions
import app.editorcut.desktop.core.documents.sized
import app.editorcut.desktop.documents.DocTool
import app.editorcut.desktop.documents.DocumentController
import app.editorcut.desktop.ui.AlertDialog
import app.editorcut.desktop.ui.EcIcons
import app.editorcut.desktop.ui.photo.DiscardDialog
import app.editorcut.desktop.ui.photo.SwitchRow
import kotlinx.coroutines.delay
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the window does for this screen (file dialogs need it). */
class DocumentActions(
    val open: () -> Unit = {},
    val addPages: () -> Unit = {},
    val addPicture: () -> Unit = {},
    val savePdf: (WriteOptions, List<List<Int>>?) -> Unit = { _, _ -> },
    val saveText: () -> Unit = {},
    val exportText: () -> Unit = {}
)

@Composable
fun DocumentsScreen(c: DocumentController, actions: DocumentActions, dropTarget: Modifier = Modifier) {
    Box(Modifier.fillMaxSize().then(dropTarget)) {
        val doc = c.doc
        Column(Modifier.fillMaxSize()) {
            when {
                doc == null -> Empty(c, actions, Modifier.weight(1f))
                doc.kind == DocKind.Pdf -> PdfEditor(c, actions, Modifier.weight(1f))
                else -> TextEditor(c, actions, Modifier.weight(1f))
            }
            c.message?.let {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(it, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    TextButton(onClick = { c.message = null }) { Text(tr("OK")) }
                }
            }
        }
        c.work?.let { TaskOverlay(it.title, it.progress, it.mood, onCancel = c::cancel) }
    }
    Questions(c)
}

@Composable
private fun Empty(c: DocumentController, actions: DocumentActions, modifier: Modifier) {
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Surface(color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer, shape = MaterialTheme.shapes.large) {
            Icon(EcIcons.Document, contentDescription = null, Modifier.padding(20.dp).size(40.dp))
        }
        Spacer(Modifier.height(20.dp))
        Text(tr("Open a document to start"), style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            tr("PDF, text, Markdown and Word files, or photos to make a PDF from. You can also drop a file here.\nYour original file is never changed, and nothing is uploaded."),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = actions.open) { Text(tr("Open document...")) }
            OutlinedButton(onClick = { c.newText() }) { Text(tr("New text")) }
        }
    }
}

@Composable
private fun TopBar(c: DocumentController, subtitle: String, buttons: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(c.doc?.name.orEmpty() + if (c.unsaved) " *" else "", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = c::undo, enabled = c.canUndo) { Icon(EcIcons.Undo, contentDescription = tr("Undo")) }
        IconButton(onClick = c::redo, enabled = c.canRedo) { Icon(EcIcons.Redo, contentDescription = tr("Redo")) }
        Spacer(Modifier.width(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { buttons() }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

// ---------------------------------------------------------------- PDF

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PdfEditor(c: DocumentController, actions: DocumentActions, modifier: Modifier) {
    val doc = c.doc ?: return
    val images = c.images ?: return
    var signing by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    Column(modifier.fillMaxWidth()) {
        TopBar(c, tr("Page {0} of {1}", c.current + 1, doc.pages.size)) {
            OutlinedButton(onClick = actions.open) { Text(tr("Open")) }
            OutlinedButton(onClick = actions.addPages) { Text(tr("Add pages...")) }
            Button(onClick = { c.saveDialogOpen = true }) { Icon(EcIcons.Save, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(tr("Save as PDF...")) }
        }
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DocTool.entries.forEach { t -> FilterChip(selected = c.tool == t, onClick = { c.tool = t; c.selected = null; c.field = null }, label = { Text(tr(t.label)) }) }
            FilterChip(selected = false, onClick = actions.addPicture, label = { Text(tr("Picture...")) })
            FilterChip(selected = false, onClick = { signing = true }, label = { Text(tr("Signature...")) })
            FilterChip(selected = false, onClick = { c.addStamp(tr("APPROVED")) }, label = { Text(tr("Stamp")) })
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.weight(1f)) {
            Thumbnails(c, images, list, Modifier.width(150.dp).fillMaxHeight())
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Pages(c, images, list, Modifier.weight(1f).fillMaxHeight())
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(Modifier.width(300.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { SidePanel(c) }
        }
    }
    if (signing) SignatureDialog(c.signature, onDismiss = { signing = false }) { signing = false; c.addSignature(it) }
    if (c.saveDialogOpen) SaveDialog(c, onDismiss = { c.saveDialogOpen = false }) { o, parts -> c.saveDialogOpen = false; actions.savePdf(o, parts) }
}

/** The sharpest picture there is for [page]; a new one is drawn when the size on screen changes. */
@Composable
private fun pagePicture(images: PageImages, page: DocPage, width: Int): Image? {
    val state = produceState(images.ready(page), images, page.source, page.index, width) {
        if (width < 8) return@produceState
        if (value != null) delay(150) // while zooming, the picture at hand is good enough
        value = images.page(page, width) ?: value
    }
    return state.value
}

/** Canvas work with 0,0 at the page's own top left corner, [scale] pixels per point, whatever way the page is turned. */
private fun DrawScope.onPage(page: DocPage, draw: (org.jetbrains.skia.Canvas) -> Unit) = drawIntoCanvas { canvas ->
    val n = canvas.nativeCanvas
    n.save()
    when (page.turn) {
        1 -> { n.translate(size.width, 0f); n.rotate(90f) }
        2 -> { n.translate(size.width, size.height); n.rotate(180f) }
        3 -> { n.translate(0f, size.height); n.rotate(270f) }
    }
    val scale = (if (page.turn % 2 == 0) size.width else size.height) / page.width
    n.scale(scale, scale)
    draw(n)
    n.restore()
}

private fun drawPicture(n: org.jetbrains.skia.Canvas, page: DocPage, image: Image?) {
    if (image != null) n.drawImageRect(image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()), Rect.makeWH(page.width, page.height), SamplingMode.LINEAR, null, true)
}

/** From a place on the turned page to shares of the page itself, and back. */
internal fun toPage(p: Offset, size: IntSize, turn: Int): Spot {
    val u = (p.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
    val v = (p.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
    return when (turn) { 0 -> Spot(u, v); 1 -> Spot(v, 1 - u); 2 -> Spot(1 - u, 1 - v); else -> Spot(1 - v, u) }
}

private val DocPage.seenRatio: Float get() = if (turn % 2 == 0) width / height else height / width

@Composable
private fun Thumbnails(c: DocumentController, images: PageImages, list: LazyListState, modifier: Modifier) {
    val doc = c.doc ?: return
    val scroll = rememberLazyListState()
    var jump by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(jump) { jump?.let { list.scrollToItem(it); jump = null } }
    LazyColumn(modifier, scroll, contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        itemsIndexed(doc.pages, key = { _, p -> p.id }) { i, page ->
            val on = i == c.current
            Column((if (isMotionOff) Modifier else Modifier.animateItem()).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                val picture = pagePicture(images, page, 160)
                val edge by animateFloatAsState(if (on) 3f else 1f, Motion.fade(), label = "page")
                Canvas(
                    Modifier.fillMaxWidth().aspectRatio(page.seenRatio.coerceIn(0.2f, 5f)).background(Color.White)
                        .border(edge.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
                        .clickable { c.current = i; jump = i }.semantics { contentDescription = tr("Page {0}", i + 1) }
                ) {
                    onPage(page) { n ->
                        drawPicture(n, page, picture)
                        MarkPainter.paint(n, MarkPainter.ink(doc.marksOn(page), page.width, page.height) + MarkPainter.decor(page.width, page.height, page.turn, null, doc.watermark), images::picture)
                    }
                }
                Text("${i + 1}", style = MaterialTheme.typography.labelSmall, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Pages(c: DocumentController, images: PageImages, list: LazyListState, modifier: Modifier) {
    val doc = c.doc ?: return
    // Scrolling tells which page is the current one.
    LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo.let { l -> l.visibleItemsInfo.maxByOrNull { minOf(it.offset + it.size, l.viewportEndOffset) - maxOf(it.offset, 0) }?.index } }
            .collect { i -> if (i != null && list.isScrollInProgress) c.current = i }
    }
    LaunchedEffect(c.current, doc.pages.size) {
        val seen = list.layoutInfo.visibleItemsInfo.map { it.index }
        if (!list.isScrollInProgress && seen.isNotEmpty() && c.current !in seen) list.scrollToItem(c.current)
    }
    val focus = remember { FocusRequester() }
    Column(
        modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest).focusRequester(focus).focusable()
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) false
                else when (e.key) {
                    Key.Delete, Key.Backspace -> if (c.selected != null) { c.deleteSelected(); true } else false
                    Key.Escape -> { c.selected = null; c.field = null; c.tool = DocTool.Select; true }
                    else -> false
                }
            }
    ) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val width = minOf(maxWidth - 48.dp, 900.dp).coerceAtLeast(100.dp) * c.zoom
            LazyColumn(
                Modifier.fillMaxHeight().horizontalScroll(rememberScrollState()).widthIn(min = maxWidth), list,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(20.dp), horizontalAlignment = Alignment.CenterHorizontally
            ) {
                itemsIndexed(doc.pages, key = { _, p -> p.id }) { i, page -> PageView(c, images, page, i, Modifier.width(width)) { runCatching { focus.requestFocus() } } }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(hint(c.tool), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${(c.zoom * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium)
            Slider(c.zoom, { c.zoom = (it * 20).roundToInt() / 20f }, valueRange = 0.4f..3f, modifier = Modifier.width(150.dp).semantics { contentDescription = tr("Zoom") })
        }
    }
}

@Composable
private fun hint(t: DocTool): String = when (t) {
    DocTool.Select -> tr("Click something you added to change or move it. Click form fields to fill them in.")
    DocTool.Text -> tr("Click where the text should start.")
    DocTool.Highlight, DocTool.Underline, DocTool.Strike -> tr("Drag over the words.")
    DocTool.Note -> tr("Click where the note should be.")
    else -> tr("Drag on the page to draw.")
}

/** The words from [a] to [b] in reading order, one box for each line. */
internal fun wordLines(words: List<Word>, a: Spot, b: Spot): List<Area> {
    if (words.isEmpty()) return emptyList()
    fun near(p: Spot) = words.indices.minByOrNull { i ->
        val w = words[i].area
        val dy = maxOf(w.top - p.y, p.y - w.bottom, 0f)
        val dx = maxOf(w.left - p.x, p.x - w.right, 0f)
        dy * 6 + dx
    }!!
    val from = minOf(near(a), near(b))
    val to = maxOf(near(a), near(b))
    val lines = ArrayList<Area>()
    for (i in from..to) {
        val w = words[i].area
        val last = lines.lastOrNull()
        if (last != null && abs((last.top + last.bottom) / 2 - (w.top + w.bottom) / 2) < w.height * 0.5f && w.left >= last.left)
            lines[lines.lastIndex] = Area(last.left, minOf(last.top, w.top), maxOf(last.right, w.right), maxOf(last.bottom, w.bottom))
        else lines += w
    }
    return lines
}

@Composable
private fun PageView(c: DocumentController, images: PageImages, page: DocPage, index: Int, modifier: Modifier, onTouch: () -> Unit) {
    val doc = c.doc ?: return
    var size by remember { mutableStateOf(IntSize.Zero) }
    val picture = pagePicture(images, page, if (page.turn % 2 == 0) size.width else size.height)
    val words by produceState(emptyList<Word>(), images, page.source, page.index) { value = images.words(page) }
    val links by produceState(emptyList<WebLink>(), images, page.source, page.index) { value = images.links(page) }
    val form = page.source?.let { c.forms[it] }.orEmpty().filter { it.page == page.index }
    /** The mark being drawn, moved or sized right now. */
    var live by remember { mutableStateOf<Mark?>(null) }
    val latestPage by rememberUpdatedState(page)
    val latestForm by rememberUpdatedState(form)
    val accent = EditorCutColors.Violet
    Canvas(
        modifier.aspectRatio(page.seenRatio.coerceIn(0.05f, 20f)).shadow(3.dp).background(Color.White).onSizeChanged { size = it }
            .semantics { contentDescription = tr("Page {0}", index + 1) }
            .pointerInput(c.tool, page.id, words, links) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val p = latestPage
                    fun spot(o: Offset) = toPage(o, this.size, p.turn)
                    val start = spot(down.position)
                    c.current = index
                    onTouch()
                    val slack = 8f / this.size.width
                    val chosen = c.selected?.takeIf { it.first == p.id }?.let { s -> c.marks(p).firstOrNull { it.id == s.second } }
                    val corner = chosen?.takeIf { it !is WordsMark && it !is PenMark && it !is NoteMark && abs(it.area.right - start.x) < slack * 2 && abs(it.area.bottom - start.y) < slack * 2 }
                    val hit = if (c.tool == DocTool.Select) corner ?: c.marks(p).lastOrNull { it.area.contains(start, slack) } else null
                    val pen = ArrayList<Spot>().apply { add(start) }
                    var moved = false
                    fun make(now: Spot): Mark? = when (c.tool) {
                        DocTool.Select -> if (hit == null) null else if (corner != null) hit.sized(now.x, now.y, p.width / p.height) else hit.moved(now.x - start.x, now.y - start.y)
                        DocTool.Pen -> PenMark("live", pen.toList(), c.lineWidth, c.color)
                        DocTool.Highlight, DocTool.Underline, DocTool.Strike -> {
                            val style = when (c.tool) { DocTool.Highlight -> LineStyle.Highlight; DocTool.Underline -> LineStyle.Underline; else -> LineStyle.Strike }
                            // Scanned pages have no words: the box itself is marked.
                            val lines = wordLines(words, start, now).ifEmpty { listOf(Area(minOf(start.x, now.x), minOf(start.y, now.y), maxOf(start.x, now.x), maxOf(start.y, now.y))) }
                            WordsMark("live", style, lines, if (style == LineStyle.Highlight) c.markerColor else c.color)
                        }
                        DocTool.Rectangle -> ShapeMark("live", ShapeKind.Rectangle, start, now, c.lineWidth, c.color, c.filled)
                        DocTool.Oval -> ShapeMark("live", ShapeKind.Oval, start, now, c.lineWidth, c.color, c.filled)
                        DocTool.Line -> ShapeMark("live", ShapeKind.Line, start, now, c.lineWidth, c.color)
                        DocTool.Arrow -> ShapeMark("live", ShapeKind.Arrow, start, now, c.lineWidth, c.color)
                        DocTool.Text, DocTool.Note -> null
                    }
                    var end = start
                    while (true) {
                        val e = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        end = spot(e.position)
                        if (!moved && (e.position - down.position).getDistance() > viewConfiguration.touchSlop / 3) moved = true
                        if (moved) { if (c.tool == DocTool.Pen) pen += end; live = make(end) }
                        e.consume()
                        if (!e.pressed) break
                    }
                    val made = live
                    live = null
                    if (c.tool == DocTool.Select) {
                        c.field = null
                        if (hit != null) {
                            c.selected = p.id to hit.id
                            if (moved && made != null) c.change(p.id, made.withHeight(p))
                        } else {
                            c.selected = null
                            val box = latestForm.firstOrNull { it.area.contains(start, slack / 2) }
                            if (box != null) touchField(c, p.source!!, box)
                            else if (!moved) links.firstOrNull { it.area.contains(start) }?.let { c.linkToOpen = it.address }
                        }
                    } else when (c.tool) {
                        DocTool.Text -> {
                            val x = start.x.coerceAtMost(0.85f)
                            c.add(p, TextMark(c.newId(), Area(x, start.y, (x + 0.45f).coerceAtMost(0.98f), start.y + 0.05f), tr("Text"), c.textSize, c.color, c.font, c.bold).withHeight(p))
                            c.tool = DocTool.Select
                        }
                        DocTool.Note -> {
                            val w = 0.045f
                            val x = start.x.coerceAtMost(1 - w); val h = w * p.width / p.height
                            c.add(p, NoteMark(c.newId(), Area(x, start.y.coerceAtMost(1 - h), x + w, start.y.coerceAtMost(1 - h) + h), ""))
                            c.tool = DocTool.Select
                        }
                        else -> (made ?: if (c.tool == DocTool.Pen || c.tool.isWords) make(end) else null)?.let { m ->
                            val id = c.newId()
                            c.add(p, when (m) { is PenMark -> m.copy(id = id); is ShapeMark -> m.copy(id = id); is WordsMark -> m.copy(id = id); else -> m }, select = false)
                        }
                    }
                }
            }
    ) {
        val now = live
        val marks = doc.marksOn(page).map { if (now != null && it.id == now.id) now else it } + listOfNotNull(now?.takeIf { it.id == "live" })
        onPage(page) { n ->
            drawPicture(n, page, picture)
            val changed = form.filter { f -> doc.form.containsKey("${page.source}|${f.name}") }
            val fields = changed.flatMap { f ->
                val v = doc.form["${page.source}|${f.name}"].orEmpty()
                MarkPainter.field(f.area, if (f.kind == FieldKind.Radio && v != f.onValue) "" else v, f.kind, page.width, page.height, paper = true)
            }
            val number = if (doc.pageNumbers) "${index + 1} / ${doc.pages.size}" else null
            MarkPainter.paint(n, fields + MarkPainter.ink(marks, page.width, page.height) + MarkPainter.decor(page.width, page.height, page.turn, number, doc.watermark), images::picture)
        }
        // Frames are drawn on the turned page, straight in screen pixels.
        fun seen(a: Area): androidx.compose.ui.geometry.Rect {
            val (l, t, r, b) = when (page.turn) { 0 -> listOf(a.left, a.top, a.right, a.bottom); 1 -> listOf(1 - a.bottom, a.left, 1 - a.top, a.right); 2 -> listOf(1 - a.right, 1 - a.bottom, 1 - a.left, 1 - a.top); else -> listOf(a.top, 1 - a.right, a.bottom, 1 - a.left) }
            return androidx.compose.ui.geometry.Rect(l * this.size.width, t * this.size.height, r * this.size.width, b * this.size.height)
        }
        form.forEach { f -> seen(f.area).let { drawRect(accent.copy(alpha = if (c.field?.second == f) 0.3f else 0.12f), it.topLeft, it.size) } }
        c.selected?.takeIf { it.first == page.id }?.let { s -> marks.firstOrNull { it.id == s.second } }?.let { m ->
            val r = seen(m.area).inflate(4f)
            drawRect(accent, r.topLeft, r.size, style = Stroke(2f))
            if (m !is WordsMark && m !is PenMark && m !is NoteMark) {
                val k = seen(Area(m.area.right, m.area.bottom, m.area.right, m.area.bottom)).topLeft
                drawCircle(Color.White, 7f, k); drawCircle(accent, 5f, k)
            }
        }
    }
}

private val DocTool.isWords get() = this == DocTool.Highlight || this == DocTool.Underline || this == DocTool.Strike

/** Text boxes are as high as their words need. */
internal fun Mark.withHeight(page: DocPage): Mark =
    if (this is TextMark) copy(area = area.copy(bottom = area.top + MarkPainter.textHeight(this, page.width, page.height))) else this

private fun touchField(c: DocumentController, source: String, box: FormBox) {
    val now = c.fieldValue(source, box)
    when (box.kind) {
        FieldKind.Check -> c.setField(source, box.name, if (now == box.onValue) MarkPainter.OFF else box.onValue)
        FieldKind.Radio -> c.setField(source, box.name, box.onValue)
        else -> c.field = source to box
    }
}

private val INKS = listOf(0xFF000000, 0xFF1565C0, 0xFFC62828, 0xFF2E7D32, 0xFF7C5CFF, 0xFFEF6C00, 0xFFFFFFFF).map { it.toInt() }
private val MARKERS = listOf(0xFFFFEB3B, 0xFFA5F28B, 0xFF8BE0F2, 0xFFFFB3C7, 0xFFFFC46B).map { it.toInt() }

@Composable
private fun Swatches(colors: List<Int>, selected: Int, onPick: (Int) -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    colors.forEach { k ->
        Box(
            Modifier.size(28.dp).clip(CircleShape).background(Color(k))
                .border(if (k == selected) 3.dp else 1.dp, if (k == selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                .clickable { onPick(k) }.semantics { contentDescription = "#%06X".format(k and 0xFFFFFF) }
        )
    }
}

@Composable
private fun Title(text: String) = Text(text, style = MaterialTheme.typography.titleSmall)

@Composable
private fun SidePanel(c: DocumentController) {
    val mark = c.selectedMark
    val pageId = c.selected?.first
    val page = c.doc?.pages?.firstOrNull { it.id == pageId }
    val field = c.field
    when {
        mark != null && page != null -> MarkPanel(c, page, mark)
        field != null -> FieldPanel(c, field.first, field.second)
        c.tool != DocTool.Select -> ToolPanel(c)
        else -> PagePanel(c)
    }
}

@Composable
private fun WidthSlider(value: Float, onChange: (Float) -> Unit) {
    Text(tr("Thickness"), style = MaterialTheme.typography.labelLarge)
    Slider(value, onChange, valueRange = 0.001f..0.02f, modifier = Modifier.semantics { contentDescription = tr("Thickness") })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LetterChoices(size: Float, bold: Boolean, font: DocFont, onSize: (Float) -> Unit, onBold: (Boolean) -> Unit, onFont: (DocFont) -> Unit) {
    Text(tr("Letter size"), style = MaterialTheme.typography.labelLarge)
    Slider(size, onSize, valueRange = 0.01f..0.1f, modifier = Modifier.semantics { contentDescription = tr("Letter size") })
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(bold, { onBold(!bold) }, { Text(tr("Bold")) })
        DocFont.entries.forEach { f -> FilterChip(font == f, { onFont(f) }, { Text(tr(when (f) { DocFont.Sans -> "Plain"; DocFont.Serif -> "Book"; DocFont.Mono -> "Typewriter" })) }) }
    }
}

@Composable
private fun ToolPanel(c: DocumentController) {
    Title(tr(c.tool.label))
    if (c.tool == DocTool.Note) return
    if (c.tool == DocTool.Highlight) Swatches(MARKERS, c.markerColor) { c.markerColor = it } else Swatches(INKS, c.color) { c.color = it }
    if (c.tool == DocTool.Text) LetterChoices(c.textSize, c.bold, c.font, { c.textSize = it }, { c.bold = it }, { c.font = it })
    else if (!c.tool.isWords) WidthSlider(c.lineWidth) { c.lineWidth = it }
    if (c.tool == DocTool.Rectangle || c.tool == DocTool.Oval) SwitchRow(tr("Filled"), "", c.filled) { c.filled = it }
}

@Composable
private fun MarkPanel(c: DocumentController, page: DocPage, m: Mark) {
    fun set(n: Mark, what: String) = c.change(page.id, n.withHeight(page), "${m.id} $what")
    when (m) {
        is TextMark -> {
            Title(tr("Text"))
            OutlinedTextField(m.text, { set(m.copy(text = it.take(5_000)), "text") }, Modifier.fillMaxWidth(), minLines = 3, maxLines = 10)
            Swatches(INKS, m.color) { set(m.copy(color = it), "color") }
            LetterChoices(m.size, m.bold, m.font, { set(m.copy(size = it), "size") }, { set(m.copy(bold = it), "bold") }, { set(m.copy(font = it), "font") })
        }
        is NoteMark -> {
            Title(tr("Note"))
            OutlinedTextField(m.text, { set(m.copy(text = it.take(5_000)), "text") }, Modifier.fillMaxWidth(), minLines = 4, maxLines = 12)
        }
        is WordsMark -> { Title(tr(when (m.style) { LineStyle.Highlight -> "Highlight"; LineStyle.Underline -> "Underline"; LineStyle.Strike -> "Strike out" })); Swatches(if (m.style == LineStyle.Highlight) MARKERS else INKS, m.color) { set(m.copy(color = it), "color") } }
        is PenMark -> { Title(tr("Draw")); Swatches(INKS, m.color) { set(m.copy(color = it), "color") }; WidthSlider(m.width) { set(m.copy(width = it), "width") } }
        is ShapeMark -> {
            Title(tr(m.kind.name)); Swatches(INKS, m.color) { set(m.copy(color = it), "color") }; WidthSlider(m.width) { set(m.copy(width = it), "width") }
            if (m.kind == ShapeKind.Rectangle || m.kind == ShapeKind.Oval) SwitchRow(tr("Filled"), "", m.filled) { set(m.copy(filled = it), "filled") }
        }
        is SignatureMark -> { Title(tr("Signature")); Swatches(INKS, m.color) { set(m.copy(color = it), "color") } }
        is PictureMark -> {
            Title(tr(if (m.stamp != null) "Stamp" else "Picture"))
            m.stamp?.let { words ->
                OutlinedTextField(words, { set(m.copy(stamp = it.replace('\n', ' ').take(60)), "text") }, Modifier.fillMaxWidth(), singleLine = true)
                Swatches(INKS, m.color) { set(m.copy(color = it), "color") }
            }
        }
    }
    OutlinedButton(onClick = c::deleteSelected, modifier = Modifier.fillMaxWidth()) { Icon(EcIcons.Delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(tr("Delete")) }
}

@Composable
private fun FieldPanel(c: DocumentController, source: String, box: FormBox) {
    Title(tr("Form field"))
    val value = c.fieldValue(source, box)
    if (box.kind == FieldKind.Choice && box.options.isNotEmpty()) box.options.forEach { o ->
        FilterChip(value == o, { c.setField(source, box.name, o) }, { Text(o, maxLines = 2) })
    } else OutlinedTextField(value, { c.setField(source, box.name, it.take(5_000)) }, Modifier.fillMaxWidth(), singleLine = box.kind != FieldKind.Lines, maxLines = 8)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PagePanel(c: DocumentController) {
    val doc = c.doc ?: return
    val i = c.current
    Title(tr("Page {0}", i + 1))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        @Composable fun tool(icon: ImageVector, label: String, enabled: Boolean = true, action: () -> Unit) =
            FilledTonalButton(onClick = action, enabled = enabled, contentPadding = androidx.compose.foundation.layout.PaddingValues(10.dp)) { Icon(icon, label, Modifier.size(20.dp)) }
        tool(EcIcons.RotateLeft, tr("Rotate left")) { c.turnPage(i, -1) }
        tool(EcIcons.RotateRight, tr("Rotate right")) { c.turnPage(i, 1) }
        tool(EcIcons.ArrowUp, tr("Move up"), i > 0) { c.movePage(i, i - 1) }
        tool(EcIcons.ArrowDown, tr("Move down"), i < doc.pages.size - 1) { c.movePage(i, i + 1) }
        tool(EcIcons.Delete, tr("Delete page"), doc.pages.size > 1) { c.deletePage(i) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { c.duplicatePage(i) }) { Text(tr("Duplicate")) }
        TextButton(onClick = { c.blankPage(i) }) { Text(tr("Insert blank page")) }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Title(tr("Whole document"))
    SwitchRow(tr("Page numbers"), "", doc.pageNumbers) { c.commit(doc.copy(pageNumbers = it)) }
    OutlinedTextField(doc.watermark, { c.commit(doc.copy(watermark = it.replace('\n', ' ').take(60)), "watermark") }, Modifier.fillMaxWidth(), label = { Text(tr("Watermark")) }, singleLine = true)
    Text(tr("Scripts, hidden files and anything that could start by itself are removed. Links open only after you agree."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SignatureDialog(last: List<List<Spot>>?, onDismiss: () -> Unit, onDone: (List<List<Spot>>) -> Unit) {
    var strokes by remember { mutableStateOf(last.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Draw your signature")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Canvas(
                    Modifier.size(460.dp, 180.dp).background(Color.White).border(1.dp, MaterialTheme.colorScheme.outline)
                        .pointerInput(Unit) { detectDragGestures(onDragStart = { strokes = strokes + listOf(listOf(Spot(it.x, it.y))) }) { e, _ -> e.consume(); strokes = strokes.dropLast(1) + listOf(strokes.last() + Spot(e.position.x, e.position.y)) } }
                        .semantics { contentDescription = tr("Draw your signature") }
                ) {
                    strokes.forEach { s -> for (i in 1 until s.size) drawLine(Color(0xFF12205C), Offset(s[i - 1].x, s[i - 1].y), Offset(s[i].x, s[i].y), 4f, androidx.compose.ui.graphics.StrokeCap.Round) }
                }
                Text(tr("It is only kept until you close the app."), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { Button(onClick = { onDone(strokes) }, enabled = strokes.sumOf { it.size } > 2) { Text(tr("Add")) } },
        dismissButton = { Row { TextButton(onClick = { strokes = emptyList() }) { Text(tr("Clear")) }; TextButton(onClick = onDismiss) { Text(tr("Cancel")) } } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SaveDialog(c: DocumentController, onDismiss: () -> Unit, onSave: (WriteOptions, List<List<Int>>?) -> Unit) {
    val doc = c.doc ?: return
    var pages by remember { mutableStateOf("") }
    var split by remember { mutableStateOf(false) }
    var side by remember { mutableStateOf(0) }
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var hidden by remember { mutableStateOf(false) }
    var lock by remember { mutableStateOf(false) }
    val parts = PageRanges.parse(pages, doc.pages.size)
    val samePassword = password == again
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Save as PDF")) },
        text = {
            Column(Modifier.width(440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    pages, { pages = it.take(300) }, Modifier.fillMaxWidth(), singleLine = true, isError = parts == null,
                    label = { Text(tr("Pages (empty = all)")) }, supportingText = { Text(if (parts == null) tr("Write pages like this: 1-3, 5") else tr("For example 1-3, 5")) }
                )
                if ((parts?.size ?: 0) > 1) SwitchRow(tr("Split"), tr("Make a file of its own for each part"), split) { split = it }
                Text(tr("Pictures"), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0 to "As they are", 1600 to "Smaller", 1000 to "Smallest").forEach { (s, label) -> FilterChip(side == s, { side = s }, { Text(tr(label)) }) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val keys = KeyboardOptions(keyboardType = KeyboardType.Password)
                    OutlinedTextField(password, { password = it.take(100) }, Modifier.weight(1f), singleLine = true, label = { Text(tr("Password (optional)")) }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = keys)
                    if (password.isNotEmpty()) OutlinedTextField(again, { again = it.take(100) }, Modifier.weight(1f), singleLine = true, isError = !samePassword, label = { Text(tr("Repeat it")) }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = keys)
                }
                if (password.isEmpty() && c.hadPassword) Text(tr("This document had a password. The saved file has none unless you type one here."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                if (password.isNotEmpty()) Text(tr("Nobody can open the file without this password, also not you. Keep it safe."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SwitchRow(tr("Remove hidden details"), tr("Author, program and dates"), hidden) { hidden = it }
                if (c.forms.isNotEmpty()) SwitchRow(tr("Lock the form"), tr("Filled-in fields can no longer be changed"), lock) { lock = it }
            }
        },
        confirmButton = {
            Button(enabled = parts != null && (password.isEmpty() || samePassword), onClick = {
                val list = parts!!
                onSave(WriteOptions(if (pages.isBlank()) null else list.flatten(), side, password, hidden, lock), if (split && list.size > 1) list else null)
            }) { Text(tr("Choose where to save...")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } }
    )
}

@Composable
private fun Questions(c: DocumentController) {
    c.locked?.let { f ->
        var password by remember(f, c.passwordWrong) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = c::cancelUnlock,
            title = { Text(tr("This document has a password")) },
            text = {
                Column(Modifier.widthIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(f.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), singleLine = true, isError = c.passwordWrong, label = { Text(tr("Password")) },
                        supportingText = if (c.passwordWrong) { { Text(tr("This password is not right.")) } } else null, visualTransformation = PasswordVisualTransformation())
                }
            },
            confirmButton = { Button(onClick = { c.unlock(password) }, enabled = password.isNotEmpty()) { Text(tr("Open")) } },
            dismissButton = { TextButton(onClick = c::cancelUnlock) { Text(tr("Cancel")) } }
        )
    }
    c.linkToOpen?.let { address ->
        val browser = LocalUriHandler.current
        AlertDialog(
            onDismissRequest = { c.linkToOpen = null },
            title = { Text(tr("Open this link?")) },
            text = { Column(Modifier.widthIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(address); Text(tr("It opens in your web browser. Only open links you trust."), style = MaterialTheme.typography.bodySmall) } },
            confirmButton = { Button(onClick = { c.linkToOpen = null; runCatching { browser.openUri(address) } }) { Text(tr("Open link")) } },
            dismissButton = { TextButton(onClick = { c.linkToOpen = null }) { Text(tr("Cancel")) } }
        )
    }
    if (c.pendingOpen != null) DiscardDialog(onDiscard = c::confirmPending, onKeep = { c.pendingOpen = null }, document = true)
}

// ---------------------------------------------------------------- text, Markdown, Word

@Composable
private fun TextEditor(c: DocumentController, actions: DocumentActions, modifier: Modifier) {
    val doc = c.doc ?: return
    var value by remember(c.images) { mutableStateOf(TextFieldValue(doc.text)) }
    if (value.text != doc.text) value = TextFieldValue(doc.text, TextRange(value.selection.start.coerceAtMost(doc.text.length))) // undo, redo
    fun set(v: TextFieldValue) { value = v; c.setText(v.text); if (c.doc?.text != v.text) value = TextFieldValue(c.doc?.text.orEmpty()) }
    fun around(mark: String) = value.selection.let { s -> set(TextFieldValue(value.text.replaceRange(s.min, s.max, mark + value.text.substring(s.min, s.max) + mark), TextRange(s.min + mark.length, s.max + mark.length))) }
    fun before(mark: String) {
        val at = value.text.lastIndexOf('\n', (value.selection.min - 1).coerceAtLeast(0)).let { if (value.selection.min == 0) 0 else it + 1 }
        set(TextFieldValue(value.text.replaceRange(at, at, mark), TextRange(value.selection.max + mark.length)))
    }
    Column(modifier.fillMaxWidth()) {
        TopBar(c, if (doc.kind == DocKind.Word) tr("Word file: its words can be edited and saved as PDF or text") else tr("{0} letters", doc.text.length)) {
            OutlinedButton(onClick = actions.open) { Text(tr("Open")) }
            OutlinedButton(onClick = actions.saveText) { Text(tr("Save text...")) }
            Button(onClick = actions.exportText) { Text(tr("Save as PDF...")) }
        }
        if (doc.kind != DocKind.Text) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { before("# ") }) { Text(tr("Heading")) }
                TextButton(onClick = { around("**") }) { Text(tr("Bold")) }
                TextButton(onClick = { around("*") }) { Text(tr("Italic")) }
                TextButton(onClick = { before("- ") }) { Text(tr("List")) }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        Row(Modifier.weight(1f)) {
            OutlinedTextField(value, ::set, Modifier.weight(1f).fillMaxHeight().padding(12.dp), textStyle = MaterialTheme.typography.bodyLarge, placeholder = { Text(tr("Write here")) })
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Preview(c, Modifier.weight(1f).fillMaxHeight())
        }
    }
}

/** The pages as they will be saved; made again a moment after the last change. */
@Composable
private fun Preview(c: DocumentController, modifier: Modifier) {
    val images = c.images ?: return
    val text = c.doc?.text
    var pages by remember(images) { mutableStateOf<List<DocPage>>(emptyList()) }
    LaunchedEffect(images, text) { if (pages.isNotEmpty()) delay(500); c.preview()?.let { pages = it } }
    LazyColumn(modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest), contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        itemsIndexed(pages) { i, page ->
            var size by remember { mutableStateOf(IntSize.Zero) }
            val picture = pagePicture(images, page, size.width)
            Canvas(Modifier.widthIn(max = 700.dp).fillMaxWidth().aspectRatio(page.width / page.height).shadow(3.dp).background(Color.White).onSizeChanged { size = it }.semantics { contentDescription = tr("Page {0}", i + 1) }) {
                onPage(page) { drawPicture(it, page, picture) }
            }
        }
    }
}
