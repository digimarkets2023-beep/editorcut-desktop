package app.editorcut.desktop.core.designsystem

import app.editorcut.desktop.core.designsystem.i18n.Tr
import app.editorcut.desktop.core.designsystem.i18n.tr
import app.editorcut.desktop.core.designsystem.mascot.secondsLeft
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TextsAndTimesTest {
    @Test
    fun timeLeftIsSteadyAndNeverWrongAtTheStart() {
        assertNull(secondsLeft(null, 60_000))
        assertNull(secondsLeft(0.02f, 60_000), "too early to tell")
        assertNull(secondsLeft(0.5f, 1_000), "too short to tell")
        assertEquals(15, secondsLeft(0.5f, 10_000))
        assertEquals(10, secondsLeft(0.5f, 10_000, since = 4_000), "counts down between two steps")
        assertNull(secondsLeft(0.5f, 10_000, since = 11_000), "never below zero")
        assertNull(secondsLeft(1f, 10_000))
    }

    @Test
    fun valuesAreNotReadAsPlaceholders() {
        assertEquals("Saved {1}.png in A", tr("Saved {0} in {1}", "{1}.png", "A"))
        assertEquals("a {x} b", tr("a {x} b", 1))
        assertEquals("Saved ", tr("Saved {0}", null))
    }

    @Test
    fun theComputersLanguageIsFound() {
        fun own(tag: String) = Tr.resolve("", Locale.forLanguageTag(tag))
        assertEquals("zh-TW", own("zh-HK"))
        assertEquals("zh-TW", own("zh-Hant"))
        assertEquals("zh-CN", own("zh-SG"))
        assertEquals("pt-BR", own("pt-PT"))
        assertEquals("he", own("he-IL"))
        assertEquals("id", own("id-ID"))
        assertEquals("en", own("is-IS"))
        assertEquals("hi", Tr.resolve("hi", Locale.GERMANY))
        assertEquals(48, Tr.languages.size)
    }
}
