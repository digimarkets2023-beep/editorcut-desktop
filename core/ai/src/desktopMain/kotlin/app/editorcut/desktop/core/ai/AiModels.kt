package app.editorcut.desktop.core.ai

/** What a model does. */
enum class AiTask { RemoveBackground, Upscale }

/** How the model's input and output look (decides the pre- and post-processing). */
enum class ModelKind {
    /** U²-Net family: fixed 320 x 320 input, ImageNet colours, mask output. */
    U2Net,
    /** MODNet: any size (multiple of 32), colours -1..1, matte output. */
    Modnet,
    /** Real-ESRGAN family: any size, colours 0..1, picture output [scale] times bigger. */
    Esrgan
}

/**
 * One model file. Every downloadable file is pinned by SHA-256 and exact size; a file that does not
 * match is deleted and never loaded.
 */
data class AiModel(
    val id: String,
    val task: AiTask,
    val kind: ModelKind,
    /** Short name shown to the user. */
    val title: String,
    /** One line about when to use it. */
    val description: String,
    val fileName: String,
    val sha256: String,
    val size: Long,
    /** Download addresses, tried in order (all HTTPS, all must give the same pinned file). */
    val urls: List<String>,
    /** Licence of the weights. */
    val licence: String,
    /** Who made it (for the credits). */
    val credit: String,
    /** How many times bigger the output is (upscalers). */
    val scale: Int = 1,
    /** Shipped inside the app (no download needed). */
    val bundled: Boolean = false
)

object AiModels {
    /** EditorCut's own copies (the Android app's model release; same files and pins). Tried first. */
    private const val GH = "https://github.com/digimarkets2023-beep/editorcut/releases/download/models-v1/"
    /** Public model collection the files come from, fixed to one version so they cannot change. */
    private const val HF = "https://huggingface.co/T8RIN/imagetoolbox-models/resolve/5dbccff1869540620bd0cd079555df99c943654a/"

    /** Both addresses of a file: [path] in the collection; the GitHub copy is named after it. */
    private fun mirrors(path: String, ghName: String = path.replace("/", "__")) = listOf(GH + ghName, HF + path)

    private const val U2NET_CREDIT = "U²-Net, Xuebin Qin et al. (github.com/xuebinqin/U-2-Net)"
    private const val ESRGAN_CREDIT = "Real-ESRGAN, Xintao Wang et al. (github.com/xinntao/Real-ESRGAN)"

    val U2NETP = AiModel(
        id = "u2netp", task = AiTask.RemoveBackground, kind = ModelKind.U2Net,
        title = "Standard", description = "Built in. Quick, works well on clear subjects.",
        fileName = "u2netp.onnx", sha256 = "309c8469258dda742793dce0ebea8e6dd393174f89934733ecc8b14c76f4ddd8", size = 4_574_861L,
        urls = mirrors("onnx/bgremove/u2netp.onnx"), licence = "Apache-2.0", credit = U2NET_CREDIT, bundled = true
    )

    val all: List<AiModel> = listOf(
        U2NETP,
        AiModel(
            id = "modnet", task = AiTask.RemoveBackground, kind = ModelKind.Modnet,
            title = "People", description = "Best for portraits: keeps hair and edges soft.",
            fileName = "modnet_portrait_matting.onnx", sha256 = "07c308cf0fc7e6e8b2065a12ed7fc07e1de8febb7dc7839d7b7f15dd66584df9", size = 25_888_640L,
            urls = mirrors("modnet_portrait_matting.onnx", "modnet_portrait_matting.onnx"), licence = "Apache-2.0",
            credit = "MODNet, Zhanghan Ke et al. (github.com/ZHKKKe/MODNet)"
        ),
        AiModel(
            id = "u2net", task = AiTask.RemoveBackground, kind = ModelKind.U2Net,
            title = "Best quality", description = "Large model: cleaner cut-outs of objects, slower.",
            fileName = "u2net.onnx", sha256 = "8d10d2f3bb75ae3b6d527c77944fc5e7dcd94b29809d47a739a7a728a912b491", size = 175_997_641L,
            urls = mirrors("onnx/bgremove/u2net.onnx"), licence = "Apache-2.0", credit = U2NET_CREDIT
        ),
        AiModel(
            id = "esrgan-fast", task = AiTask.Upscale, kind = ModelKind.Esrgan, scale = 4,
            title = "Fast", description = "Small and quick. Good for most photos.",
            fileName = "RealESRGAN-x4v3.ort", sha256 = "8dbd9c316f436c6e1d35a11ed29dbea0ce8f5b5b3ef082c9358ec93603a0398b", size = 2_621_440L,
            urls = mirrors("onnx/enhance/upscale/RealESRGAN-x4v3.ort"), licence = "BSD-3-Clause", credit = ESRGAN_CREDIT
        ),
        AiModel(
            id = "esrgan-x4plus", task = AiTask.Upscale, kind = ModelKind.Esrgan, scale = 4,
            title = "Best ×4", description = "Sharpest photos at 4 times the size. Slow.",
            fileName = "RealESRGAN_x4plus.ort", sha256 = "110818e1a29309d1da6087e8bbe201f50e43ea7679483ebca1df95ab333d2a66", size = 35_437_480L,
            urls = mirrors("onnx/enhance/upscale/RealESRGAN_x4plus.ort"), licence = "BSD-3-Clause", credit = ESRGAN_CREDIT
        ),
        AiModel(
            id = "esrgan-x2plus", task = AiTask.Upscale, kind = ModelKind.Esrgan, scale = 2,
            title = "Best ×2", description = "Sharpest photos at 2 times the size. Slow.",
            fileName = "RealESRGAN_x2plus.ort", sha256 = "cd6986ac4bd2d10d460c281dcd4f1df638fddb241f4810b53cb0eb98cfb420cd", size = 35_456_784L,
            urls = mirrors("onnx/enhance/upscale/RealESRGAN_x2plus.ort"), licence = "BSD-3-Clause", credit = ESRGAN_CREDIT
        ),
        AiModel(
            id = "esrgan-anime", task = AiTask.Upscale, kind = ModelKind.Esrgan, scale = 4,
            title = "Drawings", description = "For cartoons, anime and line art.",
            fileName = "RealESRGAN_x4plus_anime_6B.ort", sha256 = "e73004a743169923b28434b1487ed2f8c329fa99c057ffa15018502612b8bd36", size = 9_488_256L,
            urls = mirrors("onnx/enhance/upscale/RealESRGAN_x4plus_anime_6B.ort"), licence = "BSD-3-Clause", credit = ESRGAN_CREDIT
        )
    )

    fun byId(id: String): AiModel? = all.firstOrNull { it.id == id }

    fun forTask(task: AiTask): List<AiModel> = all.filter { it.task == task }
}

/** A message for the user; never contains picture data. */
class AiException(message: String, cause: Throwable? = null) : Exception(message, cause)
