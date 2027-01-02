package app.editorcut.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import app.editorcut.desktop.core.designsystem.LocalMotion
import app.editorcut.desktop.core.designsystem.i18n.Tr
import app.editorcut.desktop.core.designsystem.mascot.LocalShowMascot
import app.editorcut.desktop.settings.AppSettings
import app.editorcut.desktop.start.ReducedMotion

/** What the settings change everywhere: animations, the mascot, and the reading direction of the language. */
@Composable
fun AppLook(settings: AppSettings, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalMotion provides settings.motion.isOn(ReducedMotion.isOn),
        LocalShowMascot provides settings.mascot,
        LocalLayoutDirection provides if (Tr.isRightToLeft) LayoutDirection.Rtl else LayoutDirection.Ltr,
        content = content
    )
}
