package app.editorcut.desktop.ui.photo

import app.editorcut.desktop.core.designsystem.resources.Res
import app.editorcut.desktop.core.photo.LayerFonts
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.ExperimentalResourceApi

/** Makes the fonts shipped with the app available to text layers. */
object AppFonts {
    @Volatile
    private var done = false

    @OptIn(ExperimentalResourceApi::class)
    @Synchronized
    fun register() {
        if (done) return
        done = true
        runCatching {
            val bytes = runBlocking { Res.readBytes("font/inter_variable.ttf") }
            LayerFonts.register(LayerFonts.DEFAULT, bytes)
        }
    }
}
