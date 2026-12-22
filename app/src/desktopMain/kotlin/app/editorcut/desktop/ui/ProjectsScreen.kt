package app.editorcut.desktop.ui

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.editorcut.desktop.core.video.RecentProject
import app.editorcut.desktop.core.video.formatTime
import app.editorcut.desktop.projects.ProjectsController
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Recent video projects, and buttons to start or open one. */
@Composable
fun ProjectsScreen(p: ProjectsController, onNew: () -> Unit, onOpen: () -> Unit, onOpenRecent: (RecentProject) -> Unit, dropTarget: Modifier = Modifier) {
    Column(Modifier.fillMaxSize().then(dropTarget).padding(40.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Projects", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = onOpen) { Text("Open project...") }
            Spacer(Modifier.width(8.dp))
            Button(onClick = onNew) { Text("New video") }
        }
        Spacer(Modifier.height(24.dp))
        if (p.recent.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("No projects yet", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Video projects you save (Ctrl+S in the video editor) show up here.\nYou can also drop a project file here.",
                    style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(p.recent, key = { it.path }) { r -> RecentRow(r, onClick = { onOpenRecent(r) }, onRemove = { p.removeRecent(r) }) }
            }
        }
        p.message?.let {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                TextButton(onClick = { p.message = null }) { Text("OK") }
            }
        }
    }
}

@Composable
internal fun RecentRow(r: RecentProject, onClick: () -> Unit, onRemove: (() -> Unit)?) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer, shape = MaterialTheme.shapes.small) {
                Icon(EcIcons.Movie, contentDescription = null, Modifier.padding(8.dp).size(22.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(r.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${r.clips} clip${if (r.clips == 1) "" else "s"} · ${formatTime(r.durationUs, tenths = false)} · ${File(r.path).parent.orEmpty()}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(dateText(r.savedAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (onRemove != null) IconButton(onClick = onRemove) { Icon(Icons.Outlined.Close, "Remove ${r.name} from this list (the file stays)", Modifier.size(18.dp)) }
        }
    }
}

private fun dateText(ms: Long): String = if (ms <= 0) "" else runCatching {
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
}.getOrDefault("")

/** Questions and progress about project files; shown over any screen. */
@Composable
fun ProjectDialogs(p: ProjectsController, onRestored: () -> Unit) {
    val work = p.work
    when {
        work != null -> AlertDialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            title = { Text(work.title) },
            text = {
                val done = work.progress
                if (done == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator(progress = { done }, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = p::stopWork) { Text("Stop") } }
        )
        p.pending != null -> AlertDialog(
            onDismissRequest = p::pendingCancel,
            title = { Text("Save your video project?") },
            text = { Text("\"${p.name ?: "Your video"}\" has changes that are not saved.", Modifier.widthIn(max = 420.dp)) },
            confirmButton = { Button(onClick = p::pendingSave) { Text("Save") } },
            dismissButton = {
                Row {
                    TextButton(onClick = p::pendingDiscard) { Text("Don't save") }
                    TextButton(onClick = p::pendingCancel) { Text("Cancel") }
                }
            }
        )
        p.lost != null -> AlertDialog(
            onDismissRequest = p::postponeLost,
            title = { Text("Restore your unsaved video?") },
            text = {
                Text(
                    "EditorCut closed unexpectedly. A copy of your video project from ${dateText(p.lost!!.lastModified())} was kept.",
                    Modifier.widthIn(max = 420.dp)
                )
            },
            confirmButton = { Button(onClick = { p.restoreLost(onRestored) }) { Text("Restore") } },
            dismissButton = {
                Row {
                    TextButton(onClick = p::deleteLost) { Text("Delete the copy") }
                    TextButton(onClick = p::postponeLost) { Text("Ask later") }
                }
            }
        )
    }
}

/** Shown above the preview when files of the project were moved or deleted. */
@Composable
fun MissingFilesBar(p: ProjectsController, onFind: () -> Unit) {
    val missing = p.missing
    if (missing.isEmpty()) return
    Surface(color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            val names = missing.take(3).joinToString { it.substringAfterLast('/').substringAfterLast('\\') }
            Text(
                (if (missing.size == 1) "1 file was not found: " else "${missing.size} files were not found: ") + names + if (missing.size > 3) "..." else "",
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            TextButton(onClick = onFind) { Text("Look in a folder...") }
        }
    }
}
