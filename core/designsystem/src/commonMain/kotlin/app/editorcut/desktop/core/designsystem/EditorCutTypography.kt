package app.editorcut.desktop.core.designsystem

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import app.editorcut.desktop.core.designsystem.resources.Res
import app.editorcut.desktop.core.designsystem.resources.inter_variable
import org.jetbrains.compose.resources.Font

/** Type scale shared with the Android app (same sizes, line heights, weights and tracking). */
object EditorCutTypography {

    private val weights = listOf(
        FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold
    )

    /** Inter (SIL OFL 1.1), one variable font file used for every weight. */
    @Composable
    fun inter(): FontFamily = FontFamily(
        weights.map { w ->
            Font(Res.font.inter_variable, weight = w, variationSettings = FontVariation.Settings(FontVariation.weight(w.weight)))
        }
    )

    fun typography(fontFamily: FontFamily): Typography {
        fun style(size: Int, line: Int, weight: FontWeight, tracking: TextUnit) = TextStyle(
            fontFamily = fontFamily,
            fontWeight = weight,
            fontSize = size.sp,
            lineHeight = line.sp,
            letterSpacing = tracking,
            // An English sentence inside an Arabic window keeps its own direction (and its full stop at the end).
            textDirection = androidx.compose.ui.text.style.TextDirection.Content
        )
        return Typography(
            displayLarge = style(56, 62, FontWeight.ExtraBold, (-1.0).sp),
            displayMedium = style(44, 50, FontWeight.ExtraBold, (-0.75).sp),
            displaySmall = style(36, 42, FontWeight.Bold, (-0.5).sp),
            headlineLarge = style(32, 38, FontWeight.Bold, (-0.4).sp),
            headlineMedium = style(28, 34, FontWeight.Bold, (-0.25).sp),
            headlineSmall = style(24, 30, FontWeight.SemiBold, (-0.1).sp),
            titleLarge = style(22, 28, FontWeight.SemiBold, 0.sp),
            titleMedium = style(16, 22, FontWeight.SemiBold, 0.1.sp),
            titleSmall = style(14, 20, FontWeight.SemiBold, 0.1.sp),
            bodyLarge = style(16, 24, FontWeight.Normal, 0.2.sp),
            bodyMedium = style(14, 20, FontWeight.Normal, 0.2.sp),
            bodySmall = style(12, 16, FontWeight.Normal, 0.3.sp),
            labelLarge = style(14, 20, FontWeight.SemiBold, 0.2.sp),
            labelMedium = style(12, 16, FontWeight.SemiBold, 0.4.sp),
            labelSmall = style(11, 16, FontWeight.Medium, 0.4.sp)
        )
    }
}
