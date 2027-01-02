package app.editorcut.desktop.start

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.editorcut.desktop.core.designsystem.EditorCutTheme
import app.editorcut.desktop.core.designsystem.LocalMotion
import app.editorcut.desktop.core.designsystem.ThemeMode
import app.editorcut.desktop.core.designsystem.mascot.CuttoMood
import app.editorcut.desktop.core.designsystem.mascot.LocalShowMascot
import app.editorcut.desktop.core.designsystem.mascot.TaskProgressCard
import app.editorcut.desktop.core.designsystem.mascot.TaskMascot
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class OpeningTest {
    private val out = File("build/screenshots").apply { mkdirs() }

    private fun save(name: String, image: Image) = File(out, "$name.png").writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)

    /** Frame by frame, until [until]; the number of milliseconds it took, or null after 5 s. */
    private fun play(motion: Boolean, onFrame: (Long, Image) -> Boolean): Long? {
        ImageComposeScene(400, 400) {
            Opening(onShown = {}, motion = { motion }, mascot = true) { Box(Modifier.fillMaxSize().background(Color.Green)) }
        }.use { scene ->
            for (ms in 0L..5_000L step 16) if (onFrame(ms, scene.render(ms * 1_000_000))) return ms
        }
        return null
    }

    private fun Image.colour(x: Int, y: Int) = Bitmap.makeFromImage(this).getColor(x, y)

    @Test
    fun logoFirstThenTheApp() {
        var first: Int? = null
        val took = play(motion = true) { ms, image -> if (ms == 0L) first = image.colour(5, 5); image.colour(5, 5) == Color.Green.value.shr(32).toInt() }
        assertEquals(0xFF16161F.toInt(), first, "the first picture is the logo on its dark ground")
        assertTrue(assertNotNull(took, "the app never appeared") in 700..1_300, "the opening took $took ms")
    }

    @Test
    fun withoutMotionTheAppFollowsAtOnce() {
        val took = assertNotNull(play(motion = false) { _, image -> image.colour(5, 5) == Color.Green.value.shr(32).toInt() })
        assertTrue(took <= 160, "took $took ms")
    }

    @Test
    fun picturesForReview() {
        val w = 300
        val steps = listOf(0f, 0.12f, 0.22f, 0.36f, 0.5f, 0.66f, 0.8f, 0.92f)
        ImageComposeScene(w * 4, w * 2) {
            Column { steps.chunked(4).forEach { row -> Row { row.forEach { t -> Box(Modifier.size(w.dp)) { OpeningPicture(t, mascot = true) } } } } }
        }.use { save("opening", it.render(0)) }
        ImageComposeScene(1200, 600) {
            EditorCutTheme(ThemeMode.Light) { Surface { Column { CuttoMood.entries.chunked(4).forEach { r -> Row { r.forEach { TaskMascot(it, 300.dp) } } } } } }
        }.use { s -> s.render(0); save("mascot", s.render(700_000_000)) }
    }

    @Composable
    private fun Cards(mascot: Boolean, motion: Boolean, mode: ThemeMode) = CompositionLocalProvider(LocalShowMascot provides mascot, LocalMotion provides motion) {
        EditorCutTheme(mode) { Surface { Row {
            TaskProgressCard("Making the photo 2× bigger", 0.42f, CuttoMood.Painting, onCancel = {}, wait = false)
            TaskProgressCard("Opening holiday.jpg...", null, CuttoMood.Scanning, onCancel = {}, wait = false)
        } } }
    }

    @Test
    fun progressCard() {
        ImageComposeScene(850, 420) { Cards(mascot = true, motion = true, ThemeMode.Dark) }.use { s ->
            for (i in 0..40) s.render(i * 100_000_000L)
            save("task-cards", s.render(4_200_000_000))
        }
        ImageComposeScene(850, 420) { Cards(mascot = false, motion = false, ThemeMode.Light) }.use { s ->
            s.render(0); s.render(100_000_000)
            val a = s.render(1_000_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes
            val b = s.render(1_550_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes
            assertTrue(a.contentEquals(b), "without motion the card must stand still")
            save("task-cards-plain", s.render(1_600_000_000))
        }
    }

    @Test
    fun readsTheComputersSetting() {
        // The answer depends on the computer; on Windows and macOS there always is one.
        val answer = runCatching { ReducedMotion.read() }
        if (!System.getProperty("os.name").lowercase().startsWith("linux")) assertNotNull(answer.getOrThrow())
    }

    @Test
    fun kdeSpeedOfZeroMeansLessMotion() {
        assertTrue(ReducedMotion.speedIsZero(listOf("[General]", "AnimationDurationFactor=1", "[KDE]", "AnimationDurationFactor=0")))
        assertFalse(ReducedMotion.speedIsZero(listOf("[KDE]", "AnimationDurationFactor=0.5")))
        assertFalse(ReducedMotion.speedIsZero(listOf("[General]", "AnimationDurationFactor=0")))
    }
}
