package app.editorcut.desktop.core.designsystem.i18n

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/**
 * The app's texts in the chosen language. The English text itself is the key, so a text without a translation
 * simply stays English. Files: resources/i18n/<language>.tsv, one line per text: English <tab> translation.
 */
object Tr {
    /** Every language the Android app has, with its own name. */
    val languages: List<Pair<String, String>> = listOf(
        "en" to "English", "ar" to "العربية", "be" to "Беларуская", "bn" to "বাংলা", "ca" to "Català", "cs" to "Čeština", "da" to "Dansk", "de" to "Deutsch",
        "es" to "Español", "et" to "Eesti", "fa" to "فارسی", "fi" to "Suomi", "fil" to "Filipino", "fr" to "Français", "gu" to "ગુજરાતી", "hi" to "हिन्दी",
        "hu" to "Magyar", "id" to "Indonesia", "it" to "Italiano", "he" to "עברית", "ja" to "日本語", "kk" to "Қазақ тілі", "kn" to "ಕನ್ನಡ", "ko" to "한국어",
        "lt" to "Lietuvių", "ml" to "മലയാളം", "mr" to "मराठी", "ms" to "Melayu", "nl" to "Nederlands", "or" to "ଓଡ଼ିଆ", "pa" to "ਪੰਜਾਬੀ", "pl" to "Polski",
        "pt-BR" to "Português (Brasil)", "ro" to "Română", "ru" to "Русский", "sk" to "Slovenčina", "sr" to "Српски", "sv" to "Svenska", "sw" to "Kiswahili",
        "ta" to "தமிழ்", "te" to "తెలుగు", "th" to "ไทย", "tr" to "Türkçe", "uk" to "Українська", "ur" to "اردو", "vi" to "Tiếng Việt", "zh-CN" to "简体中文", "zh-TW" to "繁體中文"
    )
    private val rightToLeft = setOf("ar", "fa", "he", "ur")

    private class Table(val language: String, val texts: Map<String, String>)

    private var table by mutableStateOf(Table("en", emptyMap()))

    val language: String get() = table.language
    val isRightToLeft: Boolean get() = table.language in rightToLeft

    /** [code] from the settings; "" = the computer's own language, English if the app does not have it. */
    fun use(code: String) {
        val wanted = resolve(code, Locale.getDefault())
        if (wanted != table.language) table = Table(wanted, if (wanted == "en") emptyMap() else read(wanted))
    }

    internal fun resolve(code: String, own: Locale): String {
        fun known(c: String) = languages.firstOrNull { it.first.equals(c, ignoreCase = true) }?.first
        if (code.isNotEmpty()) return known(code) ?: "en"
        return when (own.language) {
            "zh" -> if (own.script == "Hant" || own.country in setOf("TW", "HK", "MO")) "zh-TW" else "zh-CN"
            "pt" -> "pt-BR"
            "iw" -> "he"
            "in" -> "id"
            "tl" -> "fil"
            else -> known(own.language) ?: "en"
        }
    }

    internal fun read(language: String): Map<String, String> = runCatching {
        Tr::class.java.getResourceAsStream("/i18n/$language.tsv")?.bufferedReader()?.useLines { lines ->
            lines.filter { '\t' in it && !it.startsWith("#") }.associate { l ->
                l.substringBefore('\t').replace("\\n", "\n") to l.substringAfter('\t').replace("\\n", "\n")
            }
        }
    }.getOrNull().orEmpty()

    private class Pattern(val key: String, val regex: Regex)
    private var patterns: Pair<Table, List<Pattern>>? = null

    /** A finished English sentence from the engines ("holiday.ecproj is damaged."): looks for the text it was made from. */
    internal fun message(text: String): String {
        val t = table
        if (t.texts.isEmpty() || text in t.texts) return find(text)
        val known = patterns?.takeIf { it.first === t } ?: (t to t.texts.keys.filter { "{0}" in it && it.count(Char::isLetter) > 8 }.sortedByDescending { it.length }.map { k ->
            Pattern(k, Regex(k.split(PLACE).joinToString("(.+?)") { Regex.escape(it) }, RegexOption.DOT_MATCHES_ALL))
        }).also { patterns = it }
        for (p in known.second) p.regex.matchEntire(text)?.let { m ->
            val order = PLACE.findAll(p.key).map { it.value[1] - '0' }.toList()
            val values = arrayOfNulls<Any?>(10)
            order.forEachIndexed { i, n -> values[n] = m.groupValues[i + 1] }
            return tr(p.key, *values)
        }
        return text
    }

    private val PLACE = Regex("\\{\\d\\}")

    internal fun find(text: String): String = table.texts[text]?.takeIf { it.isNotEmpty() } ?: text
}

/** [text] in the chosen language; {0}, {1}... are replaced by [values]. */
fun tr(text: String, vararg values: Any?): String {
    val found = Tr.find(text)
    if (values.isEmpty()) return found
    val out = StringBuilder(found.length + 16)
    var i = 0
    while (i < found.length) {
        // One pass: text that came in as a value is never read as a placeholder.
        if (found[i] == '{' && i + 2 < found.length && found[i + 2] == '}' && found[i + 1].isDigit()) {
            out.append(values.getOrNull(found[i + 1] - '0') ?: "")
            i += 3
        } else out.append(found[i++])
    }
    return out.toString()
}

/** A sentence the engines made in English, in the chosen language if it is known. */
fun trMessage(text: String): String = Tr.message(text)

@JvmName("trMessageOrNull")
fun trMessage(text: String?): String? = text?.let(Tr::message)
