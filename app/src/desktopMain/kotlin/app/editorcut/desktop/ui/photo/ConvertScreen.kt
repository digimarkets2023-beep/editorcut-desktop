package app.editorcut.desktop.ui.photo

import app.editorcut.desktop.core.designsystem.i18n.trMessage
import app.editorcut.desktop.core.designsystem.mascot.CuttoMood
import app.editorcut.desktop.core.designsystem.mascot.TaskBar
import app.editorcut.desktop.core.designsystem.mascot.TaskMascot
import app.editorcut.desktop.core.designsystem.mascot.timeLeft
import app.editorcut.desktop.core.designsystem.i18n.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import app.editorcut.desktop.core.designsystem.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import app.editorcut.desktop.core.designsystem.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import app.editorcut.desktop.core.designsystem.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.editorcut.desktop.core.photo.BatchResult
import app.editorcut.desktop.core.photo.PhotoFormat
import app.editorcut.desktop.photo.ConvertController
import app.editorcut.desktop.ui.EcIcons
import java.io.File
import kotlin.math.roundToInt

/** Convert many photos at once: pick photos, pick format and size, go. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConvertScreen(
    c: ConvertController,
    onAddFiles: () -> Unit,
    onAddFolder: () -> Unit,
    onChooseOutput: () -> Unit,
    onOpenFolder: (File) -> Unit,
    dropTarget: Modifier = Modifier
) {
    Column(Modifier.fillMaxSize().then(dropTarget).verticalScroll(rememberScrollState()).padding(40.dp)) {
        Text(tr("Convert photos"), style = MaterialTheme.typography.headlineLarge)
        Spacer(Modifier.size(8.dp))
        Text(
            tr("Change the format or size of many photos at once. Your originals are never changed and no file is overwritten."),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.size(24.dp))

        Card(tr("1. Photos")) {
            Text(
                if (c.inputs.isEmpty()) tr("No photos yet. Add photos or a folder, or drop them here.")
                else tr("{0} photo(s):", c.inputs.size) + " " + c.inputs.take(4).joinToString(", ") { it.name } + if (c.inputs.size > 4) ", ..." else "",
                style = MaterialTheme.typography.bodyMedium
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = onAddFiles, enabled = !c.running) { Text(tr("Add photos...")) }
                OutlinedButton(onClick = onAddFolder, enabled = !c.running) { Text(tr("Add folder...")) }
                Checkbox(checked = c.includeSubfolders, onCheckedChange = { c.includeSubfolders = it }, enabled = !c.running,
                    modifier = Modifier.semantics { contentDescription = tr("Include subfolders") })
                Text(tr("Include subfolders"))
                Spacer(Modifier.weight(1f))
                TextButton(onClick = c::clear, enabled = !c.running && c.inputs.isNotEmpty()) { Text(tr("Clear list")) }
            }
        }

        Card(tr("2. Format and size")) {
            val o = c.options
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PhotoFormat.writable.forEach { f ->
                    FilterChip(selected = o.save.format == f, enabled = !c.running, onClick = { c.options = o.copy(save = o.save.copy(format = f)) }, label = { Text(f.label) })
                }
            }
            if (o.save.format.quality) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Quality {0}", o.save.quality), Modifier.width(100.dp))
                    Slider(
                        value = o.save.quality.toFloat(), valueRange = 1f..100f, enabled = !c.running,
                        onValueChange = { c.options = o.copy(save = o.save.copy(quality = it.roundToInt())) },
                        modifier = Modifier.widthIn(max = 360.dp).semantics { contentDescription = tr("Quality") }
                    )
                }
            }
            Text(tr("Size"), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(null to tr("Keep size"), 3840 to "4K (3840)", 1920 to "1920 px", 1280 to "1280 px", 1080 to "1080 px", 640 to "640 px").forEach { (px, label) ->
                    FilterChip(selected = o.maxLongSide == px, enabled = !c.running, onClick = { c.options = o.copy(maxLongSide = px) }, label = { Text(label) })
                }
            }
            Text(tr("Longest side at most this size. Smaller photos are not enlarged."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (o.save.format.metadata) {
                SwitchRow(tr("Keep camera details"), tr("Camera, date, exposure and copyright. Thumbnails, owner names and maker notes are always removed."), o.save.keepCameraDetails) {
                    c.options = o.copy(save = o.save.copy(keepCameraDetails = it, keepLocation = o.save.keepLocation && it))
                }
                if (o.save.keepCameraDetails) {
                    SwitchRow(tr("Keep location (GPS)"), tr("Anyone you share the photos with can see where they were taken."), o.save.keepLocation) {
                        c.options = o.copy(save = o.save.copy(keepLocation = it))
                    }
                }
            }
        }

        Card(tr("3. Save to")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(EcIcons.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(c.outputDir?.path ?: tr("Add photos first"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = onChooseOutput, enabled = !c.running) { Text(tr("Change...")) }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (c.running) {
                Button(onClick = c::cancel) { Text(tr("Stop")) }
            } else {
                Button(onClick = { c.start() }, enabled = c.inputs.isNotEmpty() && c.outputDir != null) {
                    Icon(EcIcons.Convert, contentDescription = null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                    Text(tr("Convert {0} photo(s)", c.inputs.size))
                }
            }
            if (c.total > 0) {
                val part = c.done.toFloat() / c.total
                if (c.running) TaskMascot(CuttoMood.Painting, 72.dp)
                TaskBar(part, Modifier.width(240.dp))
                Text(listOfNotNull(tr("{0} of {1}", c.done, c.total), if (c.running) timeLeft(part) else null).joinToString("  ·  "))
            }
        }
        c.message?.let { Text(it, Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.primary) }

        if (c.results.isNotEmpty()) {
            Spacer(Modifier.size(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("{0} converted, {1} could not be converted", c.succeeded, c.failed), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(12.dp))
                c.outputDir?.let { dir -> TextButton(onClick = { onOpenFolder(dir) }, enabled = dir.isDirectory) { Text(tr("Open folder")) } }
            }
            c.results.filterIsInstance<BatchResult.Failed>().take(50).forEach { f ->
                Text("${f.input.name}: ${trMessage(f.reason)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun Card(title: String, content: @Composable () -> Unit) {
    ElevatedCard(Modifier.widthIn(max = 900.dp).fillMaxWidth().padding(bottom = 16.dp), shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}
