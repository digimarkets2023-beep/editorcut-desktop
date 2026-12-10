package app.editorcut.desktop.core.photo

import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import kotlin.math.roundToInt

/**
 * Applies [ColorParams] to a picture in one pass with a Skia shader (SkSL). The same code runs
 * for the preview and the saved file. Exposure and white balance work on linear light; the rest
 * works on display values like most photo apps.
 */
object ColorShader {
    private const val SKSL = """
uniform shader image;
uniform shader lut;
uniform float useLut;
uniform float exposure;
uniform float brightness;
uniform float contrast;
uniform float highlights;
uniform float shadows;
uniform float saturation;
uniform float vibrance;
uniform float temperature;
uniform float tint;
uniform float fade;
uniform float vignette;
uniform float mono;
uniform float3 monoTint;
uniform float3 shadowTint;
uniform float3 highlightTint;
uniform float2 size;

const float3 LUMA = float3(0.2126, 0.7152, 0.0722);

half4 main(float2 p) {
    half4 src = image.eval(p);
    if (src.a <= 0.0) { return src; }
    float3 c = float3(src.rgb) / float(src.a);

    // Light: exposure and white balance in linear light.
    float3 lin = toLinearSrgb(max(c, 0.0));
    lin *= exp2(exposure * 2.0);
    lin *= float3(1.0 + temperature * 0.25, 1.0 - tint * 0.2, 1.0 - temperature * 0.25);
    c = clamp(fromLinearSrgb(lin), 0.0, 1.0);

    // Brightness: lifts or lowers mid-tones, keeps black and white.
    c = pow(c, float3(exp2(-brightness)));

    // Highlights and shadows: move only bright / dark parts.
    float l = dot(c, LUMA);
    c += highlights * 0.35 * l * l;
    c += shadows * 0.35 * (1.0 - l) * (1.0 - l);
    c = clamp(c, 0.0, 1.0);

    // Contrast around mid-grey.
    c = (c - 0.5) * (contrast >= 0.0 ? 1.0 + contrast : 1.0 + contrast * 0.8) + 0.5;
    c = clamp(c, 0.0, 1.0);

    // Saturation and vibrance (vibrance boosts dull colours more than strong ones).
    l = dot(c, LUMA);
    c = mix(float3(l), c, 1.0 + saturation);
    float sat = max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b));
    c = mix(float3(dot(c, LUMA)), c, 1.0 + vibrance * (1.0 - clamp(sat, 0.0, 1.0)));
    c = clamp(c, 0.0, 1.0);

    // Split toning and black-and-white.
    l = dot(c, LUMA);
    c += shadowTint * (1.0 - l) * (1.0 - l) + highlightTint * l * l;
    c = mix(c, clamp(float3(dot(c, LUMA)) * monoTint, 0.0, 1.0), mono);

    // Fade: lifts the blacks like old prints.
    c = c * (1.0 - fade * 0.22) + fade * 0.14;
    c = clamp(c, 0.0, 1.0);

    // Tone curves (table: red, green, blue rows of a 256 x 1 picture).
    if (useLut > 0.5) {
        c.r = lut.eval(float2(c.r * 255.0 + 0.5, 0.5)).r;
        c.g = lut.eval(float2(c.g * 255.0 + 0.5, 0.5)).g;
        c.b = lut.eval(float2(c.b * 255.0 + 0.5, 0.5)).b;
    }

    // Vignette: darkens (or lightens, if negative) towards the corners.
    float2 q = (p / size - 0.5) * 2.0;
    float d = clamp(length(q) / 1.4142, 0.0, 1.0);
    float v = smoothstep(0.3, 1.0, d);
    c = vignette >= 0.0 ? c * (1.0 - vignette * 0.85 * v) : mix(c, float3(1.0), -vignette * 0.85 * v);

    c = clamp(c, 0.0, 1.0);
    return half4(half3(c) * src.a, src.a);
}
"""

    private val effect: RuntimeEffect by lazy { RuntimeEffect.makeForShader(SKSL) }

    /** A 256 x 1 picture holding the three curve tables. */
    private fun lutImage(p: ColorParams, space: ColorSpace): Image {
        val bytes = ByteArray(256 * 4)
        val identity = FloatArray(256) { it / 255f }
        val r = p.red ?: identity
        val g = p.green ?: identity
        val b = p.blue ?: identity
        for (i in 0..255) {
            bytes[i * 4] = (b[i] * 255f).roundToInt().coerceIn(0, 255).toByte()
            bytes[i * 4 + 1] = (g[i] * 255f).roundToInt().coerceIn(0, 255).toByte()
            bytes[i * 4 + 2] = (r[i] * 255f).roundToInt().coerceIn(0, 255).toByte()
            bytes[i * 4 + 3] = 0xFF.toByte()
        }
        // Same colour space as the picture: Skia then uses the table values exactly as stored.
        return Image.makeRaster(ImageInfo(256, 1, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL, space), bytes, 256 * 4)
    }

    /** Returns [image] with [p] applied (or [image] itself when there is nothing to do). Never closes [image]. */
    fun apply(image: Image, p: ColorParams): Image {
        if (p.isIdentity) return image
        val w = image.width
        val h = image.height
        val a = p.adjust
        val space = image.colorSpace ?: ColorSpace.sRGB
        val lut = lutImage(p, space)
        val imageShader = image.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.DEFAULT)
        val lutShader = lut.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.DEFAULT)
        val b = RuntimeShaderBuilder(effect)
        var shader: org.jetbrains.skia.Shader? = null
        try {
            b.child("image", imageShader)
            b.child("lut", lutShader)
            b.uniform("useLut", if (p.red != null) 1f else 0f)
            b.uniform("exposure", a.exposure)
            b.uniform("brightness", a.brightness)
            b.uniform("contrast", a.contrast)
            b.uniform("highlights", a.highlights)
            b.uniform("shadows", a.shadows)
            b.uniform("saturation", a.saturation)
            b.uniform("vibrance", a.vibrance)
            b.uniform("temperature", a.temperature)
            b.uniform("tint", a.tint)
            b.uniform("fade", a.fade)
            b.uniform("vignette", a.vignette)
            b.uniform("mono", p.mono)
            b.uniform("monoTint", p.monoTint.first, p.monoTint.second, p.monoTint.third)
            b.uniform("shadowTint", p.shadowTint.first, p.shadowTint.second, p.shadowTint.third)
            b.uniform("highlightTint", p.highlightTint.first, p.highlightTint.second, p.highlightTint.third)
            b.uniform("size", w.toFloat(), h.toFloat())
            shader = b.makeShader()
            val surface = Surface.makeRaster(ImageInfo(w, h, ColorType.N32, ColorAlphaType.PREMUL, space))
            return surface.use { s ->
                Paint().use { paint ->
                    paint.shader = shader
                    s.canvas.clear(0)
                    s.canvas.drawPaint(paint)
                }
                s.makeImageSnapshot()
            }
        } finally {
            shader?.close()
            b.close()
            lutShader.close()
            imageShader.close()
            lut.close()
        }
    }
}
