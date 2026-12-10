package app.editorcut.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.editorcut.desktop.core.designsystem.EditorCutMotion
import app.editorcut.desktop.settings.AppSettings

enum class Destination(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Outlined.Home),
    Projects("Projects", Icons.AutoMirrored.Outlined.List),
    Settings("Settings", Icons.Outlined.Settings)
}

/** Window layout: navigation rail on the left, the selected screen on the right. */
@Composable
fun AppShell(settings: AppSettings, onSettingsChange: (AppSettings) -> Unit, engine: EngineUi = EngineUi()) {
    var destination by rememberSaveable { mutableStateOf(Destination.Home) }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxSize()) {
            NavigationRail(
                modifier = Modifier.fillMaxHeight(),
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                header = {
                    BrandMark(Modifier.padding(top = 16.dp, bottom = 8.dp))
                }
            ) {
                Spacer(Modifier.height(8.dp))
                Destination.entries.forEach { d ->
                    NavigationRailItem(
                        selected = destination == d,
                        onClick = { destination = d },
                        icon = { Icon(d.icon, contentDescription = null) },
                        label = { Text(d.label) }
                    )
                }
            }
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(Modifier.fillMaxSize()) {
                AnimatedContent(
                    targetState = destination,
                    transitionSpec = {
                        fadeIn(tween(EditorCutMotion.DurationMedium, easing = EditorCutMotion.EmphasizedDecelerate)) togetherWith
                            fadeOut(tween(EditorCutMotion.DurationShort, easing = EditorCutMotion.EmphasizedAccelerate))
                    }
                ) { d ->
                    when (d) {
                        Destination.Home -> HomeScreen()
                        Destination.Projects -> ProjectsScreen()
                        Destination.Settings -> SettingsScreen(settings, onSettingsChange, engine)
                    }
                }
            }
        }
    }
}

@Composable
private fun BrandMark(modifier: Modifier = Modifier) {
    Box(modifier.width(56.dp)) {
        Text(
            "EC",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 12.dp)
        )
    }
}
