package app.editorcut.desktop.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.editorcut.desktop.APP_VERSION
import app.editorcut.desktop.core.designsystem.ThemeMode
import app.editorcut.desktop.settings.AppSettings

/** Open-source parts in this build. The full licences screen arrives in stage 11. */
private val openSourceParts = listOf(
    "Kotlin, kotlinx.coroutines - Apache-2.0",
    "Compose Multiplatform, Material 3, Material icons - Apache-2.0",
    "Skia / Skiko - BSD-3-Clause / Apache-2.0",
    "material-kolor - MIT",
    "Inter font - SIL Open Font License 1.1",
    "Java runtime - GPLv2 with Classpath Exception"
)

@Composable
fun SettingsScreen(settings: AppSettings, onSettingsChange: (AppSettings) -> Unit) {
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
        }

        Spacer(Modifier.height(16.dp))
        Section("About") {
            Text("EditorCut Desktop $APP_VERSION", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Body("Free and open source under the Apache License 2.0.")
            Body("No account, no ads, no tracking. Your files never leave your computer.")
            Spacer(Modifier.height(16.dp))
            Text("Open-source parts", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            openSourceParts.forEach { Body(it) }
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
