package app.editorcut.desktop.ui

import app.editorcut.desktop.core.designsystem.flyIn
import app.editorcut.desktop.core.designsystem.i18n.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Star
import app.editorcut.desktop.core.designsystem.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp

private data class Tool(val title: String, val summary: String, val icon: ImageVector, val comingIn: String?, val opens: Destination? = null)

private val tools by lazy {
    listOf(
        Tool("Edit photo", "Crop, rotate, resize, filters, curves, text and picture layers.", Icons.Outlined.Edit, null, Destination.Photo),
        Tool("Create video", "Clips and photos, text, music, transitions. Export MP4 up to 4K.", Icons.Outlined.PlayArrow, null, Destination.Video),
        Tool("Edit audio", "Trim, fade, even out loudness, and convert many sound files at once", MusicNoteIcon, null, Destination.Audio),
        Tool("Edit documents", "PDF, text and Word: write, highlight, sign, fill in forms, arrange pages.", EcIcons.Document, null, Destination.Documents),
        Tool("AI tools", "Remove background, upscale - in the photo editor's AI tab, on your computer", Icons.Outlined.Star, null, Destination.Photo),
        Tool("Convert photos", "Change the format and size of many photos at once", EcIcons.Convert, null, Destination.Convert)
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    onOpen: (Destination) -> Unit = {},
    recent: List<app.editorcut.desktop.core.video.RecentProject> = emptyList(),
    onOpenRecent: (app.editorcut.desktop.core.video.RecentProject) -> Unit = {},
    aiPlan: app.editorcut.desktop.photo.AiPlan? = null,
    onPlan: () -> Unit = {}
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(40.dp)
    ) {
        Text(tr("What do you want to make?"), style = MaterialTheme.typography.headlineLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            tr("Free and offline. No account. Your files stay on your computer."),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (aiPlan != null) {
            Spacer(Modifier.height(24.dp))
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.large, modifier = Modifier.widthIn(max = 872.dp).fillMaxWidth().flyIn(0)) {
                Column(Modifier.padding(20.dp)) {
                    Text(tr("Tell the AI what you want"), style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        tr("Say what should change in a photo. The app plans the steps, you can change them, and everything runs on this computer."),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    app.editorcut.desktop.ui.photo.RequestBox(aiPlan, onPlan = onPlan)
                }
            }
        }
        Spacer(Modifier.height(32.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            tools.forEachIndexed { i, t -> ToolCard(t, Modifier.flyIn(i), onClick = t.opens?.let { d -> { onOpen(d) } }) }
        }
        if (recent.isNotEmpty()) {
            Spacer(Modifier.height(32.dp))
            Text(tr("Recent projects"), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(12.dp))
            Column(Modifier.widthIn(max = 872.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                recent.take(4).forEachIndexed { i, r -> RecentRow(r, onClick = { onOpenRecent(r) }, onRemove = null, modifier = Modifier.flyIn(tools.size + i)) }
            }
        }
    }
}

@Composable
private fun ToolCard(tool: Tool, modifier: Modifier, onClick: (() -> Unit)?) {
    val content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = { ToolCardContent(tool) }
    ElevatedCard(onClick = onClick ?: {}, enabled = onClick != null, modifier = modifier.width(280.dp), shape = MaterialTheme.shapes.large, content = content)
}

@Composable
private fun ToolCardContent(tool: Tool) {
    run {
        Column(Modifier.padding(20.dp)) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                shape = MaterialTheme.shapes.medium
            ) {
                Icon(tool.icon, contentDescription = null, modifier = Modifier.padding(12.dp).size(28.dp))
            }
            Spacer(Modifier.height(16.dp))
            Text(tr(tool.title), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(4.dp))
            Text(
                tr(tool.summary),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.widthIn(max = 240.dp).heightIn(min = 60.dp)
            )
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    color = if (tool.comingIn == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = if (tool.comingIn == null) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(
                        tool.comingIn?.let { tr("Coming - {0}", it) } ?: tr("Open"),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

/** Material "music note" icon (Apache-2.0); not part of the core icon set. */
private val MusicNoteIcon: ImageVector by lazy {
    ImageVector.Builder("MusicNote", 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString(
            "M12,3v10.55c-0.59,-0.34 -1.27,-0.55 -2,-0.55 -2.21,0 -4,1.79 -4,4s1.79,4 4,4 4,-1.79 4,-4V7h4V3h-6z"
        ).toNodes(),
        fill = SolidColor(Color.Black)
    ).build()
}
