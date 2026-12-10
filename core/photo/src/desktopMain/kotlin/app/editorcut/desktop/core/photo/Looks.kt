package app.editorcut.desktop.core.photo

/**
 * The built-in looks. Original recipes made only from the app's own tools (sliders, tints, curves),
 * so they look the same in preview and export. Ids are stored in projects: never rename them.
 */
object Looks {
    private fun a(
        exposure: Float = 0f, brightness: Float = 0f, contrast: Float = 0f, highlights: Float = 0f, shadows: Float = 0f,
        saturation: Float = 0f, vibrance: Float = 0f, temperature: Float = 0f, tint: Float = 0f, fade: Float = 0f, vignette: Float = 0f
    ) = Adjustments(exposure, brightness, contrast, highlights, shadows, saturation, vibrance, temperature, tint, fade, vignette)

    private fun t(r: Float, g: Float, b: Float) = Triple(r, g, b)
    private fun c(vararg xy: Float) = xy.toList().chunked(2).map { CurvePoint(it[0], it[1]) }

    private val softS = c(0f, 0f, 0.25f, 0.21f, 0.75f, 0.8f, 1f, 1f)
    private val strongS = c(0f, 0f, 0.25f, 0.17f, 0.75f, 0.84f, 1f, 1f)

    val all: List<Look> = listOf(
        Look("vivid", "Vivid", a(contrast = 0.15f, saturation = 0.25f, vibrance = 0.3f)),
        Look("punch", "Punch", a(contrast = 0.35f, saturation = 0.2f, highlights = -0.1f, shadows = 0.1f)),
        Look("soft", "Soft", a(contrast = -0.2f, highlights = -0.15f, fade = 0.2f)),
        Look("warm", "Warm", a(temperature = 0.35f, saturation = 0.05f)),
        Look("cool", "Cool", a(temperature = -0.35f, tint = 0.05f)),
        Look("golden", "Golden", a(exposure = 0.05f, temperature = 0.45f, tint = 0.1f), highlightTint = t(0.08f, 0.04f, -0.06f)),
        Look("sunset", "Sunset", a(temperature = 0.4f, tint = 0.2f, saturation = 0.15f, vignette = 0.2f), highlightTint = t(0.1f, 0.02f, -0.05f)),
        Look("ocean", "Ocean", a(temperature = -0.4f, saturation = 0.1f), shadowTint = t(-0.04f, 0f, 0.08f)),
        Look("forest", "Forest", a(tint = -0.25f, saturation = 0.1f), shadowTint = t(-0.03f, 0.05f, -0.02f)),
        Look("tealorange", "Teal and orange", a(contrast = 0.15f, saturation = 0.1f), shadowTint = t(-0.06f, 0.02f, 0.07f), highlightTint = t(0.08f, 0.03f, -0.06f)),
        Look("film", "Film", a(contrast = 0.1f, saturation = -0.1f, fade = 0.3f), shadowTint = t(0f, 0.02f, 0.03f), curves = Curves(rgb = softS)),
        Look("matte", "Matte", a(contrast = -0.05f, saturation = -0.15f, fade = 0.45f)),
        Look("vintage", "Vintage", a(saturation = -0.25f, temperature = 0.25f, fade = 0.3f, vignette = 0.3f), highlightTint = t(0.06f, 0.04f, -0.04f)),
        Look("retro", "Retro", a(saturation = -0.2f, temperature = 0.2f), curves = Curves(blue = c(0f, 0.12f, 1f, 0.88f))),
        Look("pastel", "Pastel", a(exposure = 0.1f, contrast = -0.25f, highlights = -0.1f, saturation = -0.3f, fade = 0.3f)),
        Look("chrome", "Chrome", a(contrast = 0.25f, highlights = 0.1f, saturation = 0.15f), curves = Curves(rgb = strongS)),
        Look("dramatic", "Dramatic", a(contrast = 0.45f, highlights = -0.3f, shadows = -0.15f, saturation = -0.1f, vignette = 0.35f)),
        Look("cinema", "Cinema", a(contrast = 0.2f, saturation = -0.15f, vignette = 0.2f), shadowTint = t(-0.04f, 0.01f, 0.06f), highlightTint = t(0.06f, 0.03f, -0.03f)),
        Look("bleach", "Bleach", a(contrast = 0.35f, highlights = 0.1f, saturation = -0.45f)),
        Look("cross", "Cross", a(saturation = 0.1f), curves = Curves(
            red = c(0f, 0f, 0.25f, 0.18f, 0.75f, 0.85f, 1f, 1f),
            green = c(0f, 0f, 0.3f, 0.25f, 0.7f, 0.78f, 1f, 1f),
            blue = c(0f, 0.15f, 1f, 0.85f)
        )),
        Look("toycamera", "Toy camera", a(contrast = 0.3f, saturation = 0.3f, vignette = 0.55f), curves = Curves(rgb = softS)),
        Look("night", "Night", a(exposure = -0.1f, contrast = 0.1f, temperature = -0.5f), shadowTint = t(0f, 0f, 0.06f)),
        Look("instant", "Instant", a(contrast = -0.1f, temperature = 0.1f, tint = 0.1f, fade = 0.25f), highlightTint = t(0.05f, 0.05f, 0f)),
        Look("highkey", "High key", a(exposure = 0.3f, brightness = 0.2f, contrast = -0.15f, shadows = 0.3f)),
        Look("lowkey", "Low key", a(exposure = -0.25f, contrast = 0.3f, shadows = -0.2f, vignette = 0.25f)),
        Look("mono", "Mono", mono = 1f),
        Look("noir", "Noir", a(contrast = 0.45f, vignette = 0.3f), mono = 1f),
        Look("monosoft", "Mono soft", a(contrast = -0.2f, fade = 0.25f), mono = 1f),
        Look("sepia", "Sepia", a(contrast = 0.05f), mono = 1f, monoTint = t(1.1f, 0.92f, 0.72f)),
        Look("bluetone", "Blue tone", mono = 1f, monoTint = t(0.85f, 0.95f, 1.12f))
    )

    private val index = all.associateBy { it.id }

    fun byId(id: String): Look? = index[id]
}
