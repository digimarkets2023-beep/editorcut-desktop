package app.editorcut.desktop.ui

import app.editorcut.desktop.core.designsystem.i18n.tr
import app.editorcut.desktop.core.designsystem.flyIn
import app.editorcut.desktop.core.designsystem.isMotionOff
import app.editorcut.desktop.core.designsystem.mascot.CuttoMood
import app.editorcut.desktop.core.designsystem.mascot.TaskDialog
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import app.editorcut.desktop.ui.AlertDialog
import app.editorcut.desktop.core.designsystem.Button
import app.editorcut.desktop.core.designsystem.Card
import androidx.compose.material3.Icon
import app.editorcut.desktop.core.designsystem.IconButton
import androidx.compose.material3.MaterialTheme
import app.editorcut.desktop.core.designsystem.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import app.editorcut.desktop.core.designsystem.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
            Text(tr("Projects"), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = onOpen) { Text(tr("Open project...")) }
            Spacer(Modifier.width(8.dp))
            Button(onClick = onNew) { Text(tr("New video")) }
        }
        Spacer(Modifier.height(24.dp))
        if (p.recent.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(tr("No projects yet"), style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(8.dp))
                Text(
                    tr("Video projects you save (Ctrl+S in the video editor) show up here.\nYou can also drop a project file here."),
                    style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(p.recent, key = { _, r -> r.path }) { i, r -> RecentRow(r, onClick = { onOpenRecent(r) }, onRemove = { p.removeRecent(r) }, modifier = (if (isMotionOff) Modifier else Modifier.animateItem()).flyIn(i)) }
            }
        }
        p.message?.let {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                TextButton(onClick = { p.message = null }) { Text(tr("OK")) }
            }
        }
    }
}

@Composable
internal fun RecentRow(r: RecentProject, onClick: () -> Unit, onRemove: (() -> Unit)?, modifier: Modifier = Modifier) {
    Card(onClick = onClick, modifier = modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer, shape = MaterialTheme.shapes.small) {
                Icon(EcIcons.Movie, contentDescription = null, Modifier.padding(8.dp).size(22.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(r.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    tr("Clips: {0} · {1} · {2}", r.clips, formatTime(r.durationUs, tenths = false), File(r.path).parent.orEmpty()),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(dateText(r.savedAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (onRemove != null) IconButton(onClick = onRemove) { Icon(Icons.Outlined.Close, tr("Remove {0} from this list (the file stays)", r.name), Modifier.size(18.dp)) }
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
        work != null -> TaskDialog(work.title, work.progress, CuttoMood.Cutting, onCancel = p::stopWork)
        p.pending != null -> AlertDialog(
            onDismissRequest = p::pendingCancel,
            title = { Text(tr("Save your video project?")) },
            text = { Text(tr("\"{0}\" has changes that are not saved.", p.name ?: "Your video"), Modifier.widthIn(max = 420.dp)) },
            confirmButton = { Button(onClick = p::pendingSave) { Text(tr("Save")) } },
            dismissButton = {
                Row {
                    TextButton(onClick = p::pendingDiscard) { Text(tr("Don't save")) }
                    TextButton(onClick = p::pendingCancel) { Text(tr("Cancel")) }
                }
            }
        )
        p.lost != null -> AlertDialog(
            onDismissRequest = p::postponeLost,
            title = { Text(tr("Restore your unsaved video?")) },
            text = {
                Text(
                    tr("EditorCut closed unexpectedly. A copy of your video project from {0} was kept.", dateText(p.lost!!.lastModified())),
                    Modifier.widthIn(max = 420.dp)
                )
            },
            confirmButton = { Button(onClick = { p.restoreLost(onRestored) }) { Text(tr("Restore")) } },
            dismissButton = {
                Row {
                    TextButton(onClick = p::deleteLost) { Text(tr("Delete the copy")) }
                    TextButton(onClick = p::postponeLost) { Text(tr("Ask later")) }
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
                tr("Files not found: {0}", "") + names + if (missing.size > 3) "..." else "",
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            TextButton(onClick = onFind) { Text(tr("Look in a folder...")) }
        }
    }
}
