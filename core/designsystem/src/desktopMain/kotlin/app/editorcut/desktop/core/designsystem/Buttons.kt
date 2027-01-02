package app.editorcut.desktop.core.designsystem

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Button as M3Button
import androidx.compose.material3.Card as M3Card
import androidx.compose.material3.ElevatedCard as M3ElevatedCard
import androidx.compose.material3.FilledIconButton as M3FilledIconButton
import androidx.compose.material3.FilledTonalButton as M3FilledTonalButton
import androidx.compose.material3.IconButton as M3IconButton
import androidx.compose.material3.OutlinedButton as M3OutlinedButton
import androidx.compose.material3.TextButton as M3TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape

// Material's buttons and cards with EditorCut's press animation. Use these everywhere instead of the plain ones.

@Composable
fun Button(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(), contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit
) {
    val touch = remember { MutableInteractionSource() }
    M3Button(onClick, modifier.pressScale(touch), enabled, colors = colors, contentPadding = contentPadding, interactionSource = touch, content = content)
}

@Composable
fun FilledTonalButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.filledTonalButtonColors(), contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit
) {
    val touch = remember { MutableInteractionSource() }
    M3FilledTonalButton(onClick, modifier.pressScale(touch), enabled, colors = colors, contentPadding = contentPadding, interactionSource = touch, content = content)
}

@Composable
fun OutlinedButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.outlinedButtonColors(), contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit
) {
    val touch = remember { MutableInteractionSource() }
    M3OutlinedButton(onClick, modifier.pressScale(touch), enabled, colors = colors, contentPadding = contentPadding, interactionSource = touch, content = content)
}

@Composable
fun TextButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.textButtonColors(), contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    content: @Composable RowScope.() -> Unit
) {
    val touch = remember { MutableInteractionSource() }
    M3TextButton(onClick, modifier.pressScale(touch), enabled, colors = colors, contentPadding = contentPadding, interactionSource = touch, content = content)
}

@Composable
fun IconButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    M3IconButton(onClick, modifier.pressScale(touch, to = 0.88f), enabled, interactionSource = touch, content = content)
}

@Composable
fun FilledIconButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    M3FilledIconButton(onClick, modifier.pressScale(touch, to = 0.88f), enabled, interactionSource = touch, content = content)
}

@Composable
fun Card(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = MaterialTheme.shapes.medium, content: @Composable ColumnScope.() -> Unit) {
    val touch = remember { MutableInteractionSource() }
    M3Card(onClick, modifier.pressScale(touch, to = 0.97f, hover = 1.015f), enabled, shape = shape, interactionSource = touch, content = content)
}

@Composable
fun ElevatedCard(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = MaterialTheme.shapes.medium, content: @Composable ColumnScope.() -> Unit) {
    val touch = remember { MutableInteractionSource() }
    M3ElevatedCard(onClick, modifier.pressScale(touch, to = 0.97f, hover = 1.015f), enabled, shape = shape, interactionSource = touch, content = content)
}
