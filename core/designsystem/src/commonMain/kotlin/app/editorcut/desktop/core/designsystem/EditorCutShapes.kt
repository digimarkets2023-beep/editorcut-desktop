package app.editorcut.desktop.core.designsystem

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/** Corner sizes shared with the Android app. The brand corner style is "cut" (bevelled corners). */
object EditorCutShapes {
    val CornerExtraSmall = 4.dp
    val CornerSmall = 8.dp
    val CornerMedium = 12.dp
    val CornerLarge = 20.dp
    val CornerExtraLarge = 28.dp

    val shapes = Shapes(
        extraSmall = CutCornerShape(CornerExtraSmall),
        small = CutCornerShape(CornerSmall),
        medium = CutCornerShape(CornerMedium),
        large = CutCornerShape(CornerLarge),
        extraLarge = CutCornerShape(CornerExtraLarge)
    )
}
