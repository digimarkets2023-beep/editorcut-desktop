package app.editorcut.desktop.ui

import app.editorcut.desktop.settings.MotionMode
import app.editorcut.desktop.core.designsystem.mascot.CuttoMood
import app.editorcut.desktop.core.designsystem.mascot.TaskBar
import app.editorcut.desktop.core.designsystem.mascot.TaskMascot
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import app.editorcut.desktop.core.designsystem.Button
import androidx.compose.material3.MaterialTheme
import app.editorcut.desktop.core.designsystem.OutlinedButton
import app.editorcut.desktop.core.designsystem.TextButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import app.editorcut.desktop.APP_VERSION
import app.editorcut.desktop.SOURCE_URL
import app.editorcut.desktop.core.designsystem.ThemeMode
import app.editorcut.desktop.core.media.ffmpeg.FfmpegStatus
import app.editorcut.desktop.core.media.openh264.OpenH264Release
import app.editorcut.desktop.media.OpenH264State
import app.editorcut.desktop.settings.AppSettings

/** What the Settings screen shows about the video engine, and what its buttons do. */
data class EngineUi(
    val ffmpeg: FfmpegStatus? = null,
    val openH264: OpenH264State = OpenH264State.Checking,
    val onDownloadOpenH264: () -> Unit = {},
    val onRemoveOpenH264: () -> Unit = {},
    val onOpenFfmpegFolder: (() -> Unit)? = null
)

@Composable
fun SettingsScreen(
    settings: AppSettings, onSettingsChange: (AppSettings) -> Unit, engine: EngineUi = EngineUi(),
    photo: app.editorcut.desktop.photo.PhotoEditorController? = null
) {
    var licences by remember { mutableStateOf(false) }
    if (licences) { LicencesScreen(onBack = { licences = false }); return }
    Column(
        Modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(40.dp).widthIn(max = 720.dp)
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineLarge)
        Spacer(Modifier.height(24.dp))

        Section("Appearance") {
            Text("Theme", style = MaterialTheme.typography.titleMedium)
            Body("System follows the light or dark setting of your computer.")
            Spacer(Modifier.height(8.dp))
            SingleChoiceSegmentedButtonRow {
                ThemeMode.entries.forEachIndexed { i, mode ->
                    SegmentedButton(
                        selected = settings.themeMode == mode,
                        onClick = { onSettingsChange(settings.copy(themeMode = mode)) },
                        shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size)
                    ) { Text(mode.label) }
                }
            }
            Spacer(Modifier.height(20.dp))
            Text("Animations", style = MaterialTheme.typography.titleMedium)
            Body("System follows the \"reduce motion\" setting of your computer.")
            Spacer(Modifier.height(8.dp))
            SingleChoiceSegmentedButtonRow {
                MotionMode.entries.forEachIndexed { i, mode ->
                    SegmentedButton(
                        selected = settings.motion == mode,
                        onClick = { onSettingsChange(settings.copy(motion = mode)) },
                        shape = SegmentedButtonDefaults.itemShape(i, MotionMode.entries.size)
                    ) { Text(mode.label) }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TaskMascot(CuttoMood.Celebrating, 64.dp, Modifier.padding(end = 12.dp))
                Box(Modifier.weight(1f)) {
                    app.editorcut.desktop.ui.photo.SwitchRow("Show the mascot", "Cutto the fox, in the opening animation and while the app works.", settings.mascot) {
                        onSettingsChange(settings.copy(mascot = it))
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Section("Video engine") { VideoEngine(engine) }

        if (photo?.ai != null) {
            Spacer(Modifier.height(16.dp))
            Section("AI models") { AiModelsSettings(photo) }
        }

        Spacer(Modifier.height(16.dp))
        Section("About") {
            Text("EditorCut Desktop $APP_VERSION", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Body("Copyright 2026 Sarthak Agiwal")
            Body("Free and open source under the Apache License 2.0.")
            Body("No account, no ads, no tracking. Your files never leave your computer.")
            Spacer(Modifier.height(16.dp))
            OutlinedButton(onClick = { licences = true }) { Text("Open-source licences") }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    OutlinedCard(shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(24.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(16.dp))
            content()
        }
    }
}

@Composable
private fun Body(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun VideoEngine(engine: EngineUi) {
    Text("FFmpeg", style = MaterialTheme.typography.titleMedium)
    when (val f = engine.ffmpeg) {
        null -> Body("Checking...")
        is FfmpegStatus.Ready -> {
            Body("FFmpeg ${f.build.version} is ready. It is an LGPL build with network access turned off.")
            Body("Exact source code and build script (LGPL): $SOURCE_URL")
            engine.onOpenFfmpegFolder?.let { open ->
                TextButton(onClick = open, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                    Text("Show FFmpeg licence files")
                }
            }
        }
        FfmpegStatus.Missing -> Body("FFmpeg is missing, so video and audio tools will not work. Please reinstall the app.")
        is FfmpegStatus.Rejected -> Body("The FFmpeg next to the app was refused (${f.reason}). Please reinstall the app.")
    }

    Spacer(Modifier.height(20.dp))
    Text("H.264 backup encoder (OpenH264)", style = MaterialTheme.typography.titleMedium)
    Body("Only needed if your computer has no built-in H.264 video encoder. It is downloaded directly " +
        "from Cisco (about 0.5 MB) and checked before use. No other data is sent.")
    Body(OpenH264Release.NOTICE)
    val uri = LocalUriHandler.current
    TextButton(
        onClick = { runCatching { uri.openUri(OpenH264Release.LICENSE_URL) } },
        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
    ) { Text("Cisco's licence for this download") }
    Spacer(Modifier.height(4.dp))
    when (val s = engine.openH264) {
        OpenH264State.Checking -> Body("Checking...")
        OpenH264State.Unsupported -> Body("Not available for this computer.")
        OpenH264State.NotInstalled -> Button(onClick = engine.onDownloadOpenH264) { Text("Download from Cisco") }
        is OpenH264State.Downloading -> Column {
            Body("Downloading... ${(s.progress * 100).toInt()} %")
            Spacer(Modifier.height(6.dp))
            TaskBar(s.progress, Modifier.widthIn(max = 320.dp))
        }
        is OpenH264State.Installed -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Body("Installed (version ${s.version}).")
            OutlinedButton(onClick = engine.onRemoveOpenH264) { Text("Remove") }
        }
        is OpenH264State.Failed -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Body(s.message)
            Button(onClick = engine.onDownloadOpenH264) { Text("Try again") }
        }
    }
}

@Composable
private fun AiModelsSettings(c: app.editorcut.desktop.photo.PhotoEditorController) {
    Body("AI tools run on this computer; photos are never uploaded. Extra models are downloaded only when you ask, from GitHub or Hugging Face, and checked (SHA-256) before use.")
    Spacer(Modifier.height(8.dp))
    app.editorcut.desktop.core.ai.AiModels.all.forEach { m ->
        androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${m.title} - ${when (m.task) { app.editorcut.desktop.core.ai.AiTask.Upscale -> "upscale"; app.editorcut.desktop.core.ai.AiTask.RemoveBackground -> "remove background"; else -> "tell the AI what you want" }}", style = MaterialTheme.typography.bodyMedium)
                Text("${app.editorcut.desktop.core.ai.ModelStore.mb(m.size)} - ${m.licence} - ${m.credit}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when {
                m.bundled -> Text("Built in", style = MaterialTheme.typography.labelLarge)
                m.id in c.downloads -> Text("${((c.downloads[m.id] ?: 0f) * 100).toInt()}%", style = MaterialTheme.typography.labelLarge)
                m.id in c.readyModels -> app.editorcut.desktop.core.designsystem.TextButton(onClick = { c.deleteModel(m) }, enabled = c.aiTask == null) { Text("Delete") }
                else -> app.editorcut.desktop.core.designsystem.TextButton(onClick = { c.downloadModel(m) }) { Text("Download") }
            }
        }
    }
}
