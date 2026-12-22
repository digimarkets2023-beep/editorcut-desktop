package app.editorcut.desktop.core.media.process

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference

/** The arguments the app was started with. */
object CommandLine {
    private interface Kernel32 : Library {
        fun GetCommandLineW(): WString
        fun LocalFree(p: Pointer): Pointer?
    }

    private interface Shell32 : Library {
        fun CommandLineToArgvW(line: WString, count: IntByReference): Pointer?
    }

    /**
     * [args] with letters of every script. On Windows, Java turns letters outside the system's own
     * code page into "?" (a Hindi file name on an English PC); Windows itself still has the real text.
     */
    fun repaired(args: Array<String>): List<String> {
        val given = args.toList()
        if (!System.getProperty("os.name").lowercase().startsWith("windows") || given.none { '?' in it || '\uFFFD' in it }) return given
        return runCatching { fix(given, split(Native.load("kernel32", Kernel32::class.java).GetCommandLineW().toString())) }.getOrDefault(given)
    }

    /** The arguments are the end of the full command line (the program and its options come first). */
    internal fun fix(given: List<String>, full: List<String>): List<String> {
        val tail = full.takeLast(given.size)
        // Only taken over if it is the same line, apart from the lost letters.
        val same = tail.size == given.size && tail.zip(given).all { (t, g) -> g == t || '?' in g || '\uFFFD' in g }
        return if (same) tail else given
    }

    internal fun split(line: String): List<String> {
        val n = IntByReference()
        val p = Native.load("shell32", Shell32::class.java).CommandLineToArgvW(WString(line), n) ?: return emptyList()
        try {
            return p.getPointerArray(0, n.value).map { it.getWideString(0) }
        } finally {
            Native.load("kernel32", Kernel32::class.java).LocalFree(p)
        }
    }
}
