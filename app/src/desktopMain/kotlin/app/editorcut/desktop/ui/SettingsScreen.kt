package app.editorcut.desktop.ui

import app.editorcut.desktop.core.designsystem.i18n.Tr
import app.editorcut.desktop.core.designsystem.i18n.tr
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
        Text(tr("Settings"), style = MaterialTheme.typography.headlineLarge)
        Spacer(Modifier.height(24.dp))

        Section(if (Tr.language == "en") "Language" else tr("Language") + " (Language)") { LanguagePicker(settings.language) { onSettingsChange(settings.copy(language = it)) } }

        Spacer(Modifier.height(16.dp))
        Section(tr("Appearance")) {
            Text(tr("Theme"), style = MaterialTheme.typography.titleMedium)
            Body(tr("System follows the light or dark setting of your computer."))
            Spacer(Modifier.height(8.dp))
            SingleChoiceSegmentedButtonRow {
                ThemeMode.entries.forEachIndexed { i, mode ->
                    SegmentedButton(
                        selected = settings.themeMode == mode,
                        onClick = { onSettingsChange(settings.copy(themeMode = mode)) },
                        shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size)
                    ) { Text(tr(mode.label)) }
                }
            }
            Spacer(Modifier.height(20.dp))
            Text(tr("Animations"), style = MaterialTheme.typography.titleMedium)
            Body(tr("System follows the \"reduce motion\" setting of your computer."))
            Spacer(Modifier.height(8.dp))
            SingleChoiceSegmentedButtonRow {
                MotionMode.entries.forEachIndexed { i, mode ->
                    SegmentedButton(
                        selected = settings.motion == mode,
                        onClick = { onSettingsChange(settings.copy(motion = mode)) },
                        shape = SegmentedButtonDefaults.itemShape(i, MotionMode.entries.size)
                    ) { Text(tr(mode.label)) }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TaskMascot(CuttoMood.Celebrating, 64.dp, Modifier.padding(end = 12.dp))
                Box(Modifier.weight(1f)) {
                    app.editorcut.desktop.ui.photo.SwitchRow(tr("Show the mascot"), tr("Cutto the fox, in the opening animation and while the app works."), settings.mascot) {
                        onSettingsChange(settings.copy(mascot = it))
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Section(tr("Video engine")) { VideoEngine(engine) }

        if (photo?.ai != null) {
            Spacer(Modifier.height(16.dp))
            Section(tr("AI models")) { AiModelsSettings(photo) }
        }

        Spacer(Modifier.height(16.dp))
        Section(tr("About")) {
            Text("EditorCut Desktop $APP_VERSION", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Body("Copyright 2026 Sarthak Agiwal")
            Body(tr("Free and open source under the Apache License 2.0."))
            Body(tr("No account, no ads, no tracking. Your files never leave your computer."))
            Spacer(Modifier.height(16.dp))
            OutlinedButton(onClick = { licences = true }) { Text(tr("Open-source licences")) }
        }
    }
}

/** Every language in its own writing, so it can be found again in any language. */
@Composable
private fun LanguagePicker(code: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    fun name(c: String) = Tr.languages.firstOrNull { it.first == c }?.second
    Box {
        OutlinedButton(onClick = { open = true }) { Text(name(code) ?: tr("System")) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            (listOf("") + Tr.languages.map { it.first }).forEach { c ->
                DropdownMenuItem(
                    text = { Text(name(c) ?: tr("System"), color = if (c == code) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) },
                    onClick = { open = false; onPick(c) }
                )
            }
        }
    }
    if (Tr.language != "en") {
        Spacer(Modifier.height(8.dp))
        Body(tr("Help texts that are not translated yet are shown in English."))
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
        null -> Body(tr("Checking..."))
        is FfmpegStatus.Ready -> {
            Body(tr("FFmpeg {0} is ready. It is an LGPL build with network access turned off.", f.build.version))
            Body(tr("Exact source code and build script (LGPL): {0}", SOURCE_URL))
            engine.onOpenFfmpegFolder?.let { open ->
                TextButton(onClick = open, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                    Text(tr("Show FFmpeg licence files"))
                }
            }
        }
        FfmpegStatus.Missing -> Body(tr("FFmpeg is missing, so video and audio tools will not work. Please reinstall the app."))
        is FfmpegStatus.Rejected -> Body(tr("The FFmpeg next to the app was refused ({0}). Please reinstall the app.", f.reason))
    }

    Spacer(Modifier.height(20.dp))
    Text(tr("H.264 backup encoder (OpenH264)"), style = MaterialTheme.typography.titleMedium)
    Body(tr("Only needed if your computer has no built-in H.264 video encoder. It is downloaded directly from Cisco (about 0.5 MB) and checked before use. No other data is sent."))
    Body(OpenH264Release.NOTICE)
    val uri = LocalUriHandler.current
    TextButton(
        onClick = { runCatching { uri.openUri(OpenH264Release.LICENSE_URL) } },
        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
    ) { Text(tr("Cisco's licence for this download")) }
    Spacer(Modifier.height(4.dp))
    when (val s = engine.openH264) {
        OpenH264State.Checking -> Body(tr("Checking..."))
        OpenH264State.Unsupported -> Body(tr("Not available for this computer."))
        OpenH264State.NotInstalled -> Button(onClick = engine.onDownloadOpenH264) { Text(tr("Download from Cisco")) }
        is OpenH264State.Downloading -> Column {
            Body(tr("Downloading... {0} %", (s.progress * 100).toInt()))
            Spacer(Modifier.height(6.dp))
            TaskBar(s.progress, Modifier.widthIn(max = 320.dp))
        }
        is OpenH264State.Installed -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Body(tr("Installed (version {0}).", s.version))
            OutlinedButton(onClick = engine.onRemoveOpenH264) { Text(tr("Remove")) }
        }
        is OpenH264State.Failed -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Body(s.message)
            Button(onClick = engine.onDownloadOpenH264) { Text(tr("Try again")) }
        }
    }
}

@Composable
private fun AiModelsSettings(c: app.editorcut.desktop.photo.PhotoEditorController) {
    Body(tr("AI tools run on this computer; photos are never uploaded. Extra models are downloaded only when you ask, from GitHub or Hugging Face, and checked (SHA-256) before use."))
    Spacer(Modifier.height(8.dp))
    app.editorcut.desktop.core.ai.AiModels.all.forEach { m ->
        androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${tr(m.title)} - ${when (m.task) { app.editorcut.desktop.core.ai.AiTask.Upscale -> tr("Upscale"); app.editorcut.desktop.core.ai.AiTask.RemoveBackground -> tr("Remove background"); else -> tr("Tell the AI what you want") }}", style = MaterialTheme.typography.bodyMedium)
                Text("${app.editorcut.desktop.core.ai.ModelStore.mb(m.size)} - ${m.licence} - ${m.credit}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when {
                m.bundled -> Text(tr("Built in"), style = MaterialTheme.typography.labelLarge)
                m.id in c.downloads -> Text("${((c.downloads[m.id] ?: 0f) * 100).toInt()}%", style = MaterialTheme.typography.labelLarge)
                m.id in c.readyModels -> app.editorcut.desktop.core.designsystem.TextButton(onClick = { c.deleteModel(m) }, enabled = c.aiTask == null) { Text(tr("Delete")) }
                else -> app.editorcut.desktop.core.designsystem.TextButton(onClick = { c.downloadModel(m) }) { Text(tr("Download")) }
            }
        }
    }
}
