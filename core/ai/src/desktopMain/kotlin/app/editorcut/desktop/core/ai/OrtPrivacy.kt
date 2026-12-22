package app.editorcut.desktop.core.ai

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.WString

/**
 * Turns off ONNX Runtime's usage reporting to Microsoft. Its official builds send "trace events"
 * by default (Linux and macOS over the internet; Windows through the system's diagnostics). EditorCut
 * promises no tracking, so this must run before ONNX Runtime starts.
 */
internal object OrtPrivacy {
    const val VARIABLE = "ORT_DISABLE_TELEMETRY"

    private interface LibC : Library {
        fun setenv(name: String, value: String, overwrite: Int): Int
        fun getenv(name: String): String?
    }

    private interface Kernel32 : Library {
        fun SetEnvironmentVariableW(name: WString, value: WString): Boolean
        fun SetDllDirectoryW(path: WString): Boolean
    }

    private interface Ucrt : Library {
        fun _wputenv_s(name: WString, value: WString): Int
        fun _wgetenv(name: WString): com.sun.jna.Pointer?
    }

    @Volatile private var done = false

    /** Sets the switch in this process; returns true if it is now set. */
    @Synchronized
    fun disableTelemetry(): Boolean {
        if (done) return true
        done = runCatching {
            if (System.getProperty("os.name").lowercase().startsWith("windows")) {
                // Both the Windows process environment and the C runtime's copy (read by getenv).
                Native.load("kernel32", Kernel32::class.java).SetEnvironmentVariableW(WString(VARIABLE), WString("1"))
                val crt = Native.load("ucrtbase", Ucrt::class.java)
                crt._wputenv_s(WString(VARIABLE), WString("1")) == 0
            } else {
                val c = Native.load("c", LibC::class.java)
                c.setenv(VARIABLE, "1", 1) == 0 && c.getenv(VARIABLE) == "1"
            }
        }.getOrDefault(false)
        return done
    }

    /**
     * Windows: libraries are never looked for in the current folder (that is the folder of a
     * double-clicked project, which may come from someone else).
     */
    fun secureLibrarySearch() {
        if (System.getProperty("os.name").lowercase().startsWith("windows"))
            runCatching { Native.load("kernel32", Kernel32::class.java).SetDllDirectoryW(WString("")) }
    }

    /** What the C runtime of this process sees (for the self-check and tests). */
    fun isDisabled(): Boolean = runCatching {
        if (System.getProperty("os.name").lowercase().startsWith("windows")) {
            Native.load("ucrtbase", Ucrt::class.java)._wgetenv(WString(VARIABLE))?.getWideString(0) == "1"
        } else {
            Native.load("c", LibC::class.java).getenv(VARIABLE) == "1"
        }
    }.getOrDefault(false)
}
