package app.editorcut.desktop.core.ai.edit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 30 requests in 6 languages, each with the plan it must become. Written as people say them, then the planner was made to follow. */
class PlannerTest {
    private val planner = AiEditor.planner

    private fun Plan.text() = steps.joinToString(" + ") { s ->
        s.tool.name + listOfNotNull(s.thing, s.tint?.name).joinToString(",").let { if (it.isEmpty()) "" else "($it)" }
    }

    private fun check(vararg cases: Pair<String, String>) {
        val wrong = cases.mapNotNull { (ask, want) ->
            val got = planner.plan(ask)
            if (got.text() == want && got.question == null) null else "$ask\n   want $want\n   got  ${got.text()} ${got.question ?: ""}"
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n", "\n"))
    }

    @Test fun english() = check(
        "Remove the man on the left" to "Erase(person)",
        "make the sky blue and sharpen it" to "Recolour(sky,Blue) + Sharpen",
        "cut out the product and put it on white" to "CutOut(White)",
        "fix this old photo: remove scratches, add colour, make it bigger" to "Repair + Colourise + Enlarge",
        "make it HD and brighter" to "Brighter + Enlarge",
        "remove the people in the background and the car" to "Erase(person) + Erase(car)",
        "blur the background a little" to "BlurBackground",
        "blur all faces" to "HideThing(face)",
        "get rid of the traffic cone" to "Erase(traffic cone)",
        "black and white with more contrast" to "MoreContrast + BlackWhite"
    )

    @Test fun hindi() = check(
        "बैकग्राउंड हटा दो" to "CutOut",
        "आसमान को नीला कर दो और फोटो चमकदार बनाओ" to "Recolour(sky,Blue) + Brighter",
        "पीछे के लोगों को हटाओ" to "Erase(person)",
        "पुरानी फोटो को रंगीन करो और बड़ा करो" to "Colourise + Enlarge"
    )

    @Test fun spanish() = check(
        "Quita a la gente del fondo" to "Erase(person)",
        "haz el cielo más azul y dale más nitidez" to "Recolour(sky,Blue) + Sharpen",
        "recorta el producto y ponlo sobre blanco" to "CutOut(White)",
        "arregla esta foto antigua y añade color" to "Repair + Colourise"
    )

    @Test fun arabic() = check(
        "أزل الخلفية" to "CutOut",
        "اجعل السماء زرقاء" to "Recolour(sky,Blue)",
        "احذف السيارة والأسلاك" to "Erase(car) + Erase(power line)",
        "حول الصورة إلى أبيض وأسود وزد التباين" to "MoreContrast + BlackWhite"
    )

    @Test fun japanese() = check(
        "後ろの人を消して" to "Erase(person)",
        "背景をぼかして明るくして" to "BlurBackground + Brighter",
        "商品を切り抜いて白い背景に置いて" to "CutOut(White)",
        "古い写真をカラー化して高画質にして" to "Colourise + Enlarge"
    )

    @Test fun tamil() = check(
        "பின்னணியை நீக்கு" to "CutOut",
        "வானத்தை நீல நிறமாக மாற்று" to "Recolour(sky,Blue)",
        "காரை அகற்று" to "Erase(car)",
        "படத்தை பிரகாசமாக்கு, பெரிதாக்கு" to "Brighter + Enlarge"
    )

    @Test fun everyLanguageRemovesTheBackground() = check(
        "entferne den Hintergrund" to "CutOut", "supprime l'arrière-plan" to "CutOut", "rimuovi lo sfondo" to "CutOut", "remova o fundo" to "CutOut",
        "удали фон" to "CutOut", "прибери фон" to "CutOut", "arka planı kaldır" to "CutOut", "hapus latar belakang" to "CutOut", "xóa nền" to "CutOut",
        "去掉背景" to "CutOut", "刪除背景" to "CutOut", "배경을 지워 줘" to "CutOut", "ลบพื้นหลัง" to "CutOut", "usuń tło" to "CutOut", "הסר את הרקע" to "CutOut",
        "پس زمینه را حذف کن" to "CutOut", "پس منظر ہٹا دو" to "CutOut", "ব্যাকগ্রাউন্ড সরাও" to "CutOut", "నేపథ్యాన్ని తొలగించు" to "CutOut",
        "पार्श्वभूमी काढून टाका" to "CutOut", "ಹಿನ್ನೆಲೆ ತೆಗೆದುಹಾಕಿ" to "CutOut", "പശ്ചാത്തലം നീക്കുക" to "CutOut", "ta bort bakgrunden" to "CutOut",
        "verwijder de achtergrond" to "CutOut", "poista tausta" to "CutOut", "odstraň pozadí" to "CutOut", "ondoa mandhari" to "CutOut"
    )

    @Test fun twoWishes() = check(
        "Remove the car and make the sky more blue" to "Erase(car) + Recolour(sky,Blue)",
        "remove the man and the red car" to "Erase(person) + Erase(car)",
        "remove the car and make the background white" to "Erase(car) + CutOut(White)",
        "quita el coche rojo y el hombre" to "Erase(car) + Erase(person)",
        "車を消して空を青くして" to "Erase(car) + Recolour(sky,Blue)",
        "remove the car and make the sky brighter" to "Erase(car) + Brighter"
    )

    @Test fun asksWhenUnclear() {
        assertEquals(Question.WhatToRemove, planner.plan("remove it").question)
        assertEquals(Question.NotUnderstood, planner.plan("hello there").question)
        assertEquals(Question.WhichColour, planner.plan("change the colour of the car").question)
    }

    @Test fun limits() {
        val much = planner.plan("sharper, brighter, warmer, more contrast, vivid, rotate, mirror, square, bigger, remove the rain, repair it")
        assertEquals(Plan.MAX_STEPS, much.steps.size)
        assertEquals(EditTool.Enlarge, planner.plan("make it bigger and then remove the dog and sharpen").steps.last().tool)
    }

    @Test fun nonsenseNeverCrashes() {
        listOf("", " ", ",,,", "a".repeat(5000), "😀🦊", "ا", "\u200d\u0301", "remove", "and and and").forEach { planner.plan(it) }
    }
}
