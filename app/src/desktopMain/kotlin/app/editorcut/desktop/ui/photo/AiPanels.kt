package app.editorcut.desktop.ui.photo

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.editorcut.desktop.core.ai.AiModel
import app.editorcut.desktop.core.ai.AiModels
import app.editorcut.desktop.core.ai.AiTask
import app.editorcut.desktop.core.ai.ModelStore
import app.editorcut.desktop.photo.PhotoEditorController
import app.editorcut.desktop.ui.EcIcons

/** AI tools: remove background and upscale. Everything runs on this computer. */
@Composable
internal fun AiPanel(c: PhotoEditorController) {
    if (c.ai == null) {
        Text("AI tools are not available in this build.", style = MaterialTheme.typography.bodyMedium)
        return
    }
    Text(
        "AI runs on this computer. Your photo is never uploaded.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    var bgModel by remember { mutableStateOf(AiModels.U2NETP.id) }
    Section("Remove background", EcIcons.Photo)
    ModelChoices(c, AiTask.RemoveBackground, bgModel) { bgModel = it }
    val bg = AiModels.byId(bgModel) ?: AiModels.U2NETP
    RunOrDownload(c, bg, "Remove background") { c.removeBackground(bg) }

    Spacer(Modifier.height(8.dp))
    var upModel by remember { mutableStateOf("esrgan-fast") }
    var times by remember { mutableStateOf(2) }
    Section("Upscale", EcIcons.Resize)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(2, 4).forEach { t ->
            FilterChip(selected = times == t, onClick = { times = t }, label = { Text("$t× bigger") })
        }
    }
    ModelChoices(c, AiTask.Upscale, upModel, only = { it.scale >= times }) { upModel = it }
    val up = AiModels.byId(upModel)?.takeIf { it.scale >= times } ?: AiModels.byId("esrgan-fast")!!
    val size = c.upscaledSize(times)
    Text(
        if (size == null) "Too big to make $times× bigger. Make the photo smaller first (Crop tab > Resize)."
        else "Result: ${size.width} × ${size.height} px",
        style = MaterialTheme.typography.bodySmall,
        color = if (size == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    )
    RunOrDownload(c, up, "Upscale", enabled = size != null) { c.upscale(up, times) }
    Text(
        "Upscaling works in small pieces and can take a few minutes for big photos. You can stop it at any time.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun ModelChoices(c: PhotoEditorController, task: AiTask, selected: String, only: (AiModel) -> Boolean = { true }, onSelect: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)).padding(vertical = 4.dp)) {
        AiModels.forTask(task).filter(only).forEach { m ->
            val on = m.id == selected
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onSelect(m.id) }
                    .semantics { contentDescription = "${m.title} model"; this.selected = on }
                    .padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = on, onClick = { onSelect(m.id) })
                Column(Modifier.weight(1f)) {
                    Text(m.title, style = MaterialTheme.typography.bodyMedium)
                    Text(m.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    when {
                        m.bundled -> "Built in"
                        m.id in c.readyModels -> "Ready"
                        else -> ModelStore.mb(m.size)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (m.bundled || m.id in c.readyModels) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun RunOrDownload(c: PhotoEditorController, m: AiModel, action: String, enabled: Boolean = true, onRun: () -> Unit) {
    val progress = c.downloads[m.id]
    when {
        progress != null -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Downloading ${m.title}... ${(progress * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = { c.cancelDownload(m) }) { Text("Stop download") }
        }
        m.bundled || m.id in c.readyModels -> Button(onClick = onRun, enabled = enabled && c.aiTask == null, modifier = Modifier.fillMaxWidth()) { Text(action) }
        else -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(onClick = { c.downloadModel(m) }, modifier = Modifier.fillMaxWidth()) { Text("Download ${m.title} (${ModelStore.mb(m.size)})") }
            Text(
                "Downloaded once from Hugging Face and checked before use. ${m.licence} licence.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Covers the editor while an AI tool works: progress and a Stop button. */
@Composable
internal fun AiBusyOverlay(c: PhotoEditorController) {
    val task = c.aiTask ?: return
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))
            // Swallow clicks so the photo is not changed while the tool works.
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false).consume() } },
        contentAlignment = Alignment.Center
    ) {
        Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp, shadowElevation = 8.dp) {
            Column(Modifier.padding(24.dp).widthIn(min = 320.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(task.label + "...", style = MaterialTheme.typography.titleMedium)
                val p = task.progress
                if (p == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else {
                    LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                    Text("${(p * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    OutlinedButton(onClick = c::cancelAi) { Text("Stop") }
                }
            }
        }
    }
}

/** Grey and white squares shown behind see-through parts of the picture. */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.checkerboard(
    rect: androidx.compose.ui.geometry.Rect, light: Color, dark: Color, cell: Float
) {
    drawRect(light, rect.topLeft, rect.size)
    var y = rect.top
    var row = 0
    while (y < rect.bottom) {
        var x = rect.left + if (row % 2 == 0) 0f else cell
        val h = minOf(cell, rect.bottom - y)
        while (x < rect.right) {
            drawRect(dark, androidx.compose.ui.geometry.Offset(x, y), androidx.compose.ui.geometry.Size(minOf(cell, rect.right - x), h))
            x += cell * 2
        }
        y += cell
        row++
    }
}
