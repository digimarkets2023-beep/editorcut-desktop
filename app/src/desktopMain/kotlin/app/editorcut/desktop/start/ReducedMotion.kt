package app.editorcut.desktop.start

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sun.jna.Function
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import java.io.File
import java.util.concurrent.TimeUnit

/** The computer's own "reduce motion" / "show animations" setting. Only read, never changed. */
object ReducedMotion {
    /** False until the computer has answered. */
    var isOn by mutableStateOf(false)
        private set

    /** Asks again, off the screen thread: at the start, and when the window comes back to the front. */
    fun refresh() { runCatching { read() }.getOrNull()?.let { isOn = it } }

    /** True = less motion wanted, null = not known. */
    internal fun read(os: String = System.getProperty("os.name").lowercase()): Boolean? = when {
        os.startsWith("windows") -> windows()
        os.startsWith("mac") -> mac()
        else -> linux()
    }

    // Settings > Accessibility > Visual effects > Animation effects.
    private fun windows(): Boolean? {
        val answer = IntByReference(1)
        val ok = Function.getFunction("user32", "SystemParametersInfoW", Function.ALT_CONVENTION)
            .invokeInt(arrayOf(SPI_GETCLIENTAREAANIMATION, 0, answer, 0))
        return if (ok == 0) null else answer.value == 0
    }

    // System Settings > Accessibility > Display > Reduce motion.
    private fun mac(): Boolean {
        NativeLibrary.getInstance("/System/Library/Frameworks/AppKit.framework/AppKit")
        val objc = NativeLibrary.getInstance("objc")
        val send = objc.getFunction("objc_msgSend")
        fun selector(name: String) = objc.getFunction("sel_registerName").invokePointer(arrayOf(name))
        val type = objc.getFunction("objc_getClass").invokePointer(arrayOf("NSWorkspace"))
        val workspace: Pointer = send.invokePointer(arrayOf(type, selector("sharedWorkspace")))
        // The answer is one byte (BOOL); the rest of the register means nothing.
        return send.invokeInt(arrayOf(workspace, selector("accessibilityDisplayShouldReduceMotion"))) and 0xFF != 0
    }

    // GNOME and relatives: a desktop setting. KDE: an animation speed of 0.
    private fun linux(): Boolean? {
        val kde = File(System.getProperty("user.home"), ".config/kdeglobals")
        if (kde.isFile && kde.length() < 1_000_000 && speedIsZero(kde.readLines())) return true
        val p = ProcessBuilder("gsettings", "get", "org.gnome.desktop.interface", "enable-animations").redirectErrorStream(true).start()
        return try {
            if (!p.waitFor(3, TimeUnit.SECONDS)) null
            else when (p.inputStream.readNBytes(64).decodeToString().trim()) { "false" -> true; "true" -> false; else -> null }
        } finally { p.destroy() }
    }

    internal fun speedIsZero(lines: List<String>): Boolean {
        var section = ""
        for (l in lines) {
            if (l.startsWith("[")) section = l.trim()
            else if (section == "[KDE]" && l.substringBefore('=').trim() == "AnimationDurationFactor") return l.substringAfter('=').trim().toFloatOrNull() == 0f
        }
        return false
    }

    private const val SPI_GETCLIENTAREAANIMATION = 0x1042
}
