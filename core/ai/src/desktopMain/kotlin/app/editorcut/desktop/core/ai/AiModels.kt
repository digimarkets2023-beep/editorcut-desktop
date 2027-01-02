package app.editorcut.desktop.core.ai

/** What a model does. */
enum class AiTask {
    RemoveBackground, Upscale,
    /** Used by "Tell the AI what you want" only. */
    Repair, Find, Fill
}

/** How the model's input and output look (decides the pre- and post-processing). */
enum class ModelKind {
    /** U²-Net family: fixed 320 x 320 input, ImageNet colours, mask output. */
    U2Net,
    /** MODNet: any size (multiple of 32), colours -1..1, matte output. */
    Modnet,
    /** Real-ESRGAN family: any size, colours 0..1, picture output [scale] times bigger. */
    Esrgan,
    /** Same size in and out, colours 0..1, worked on in overlapping tiles. */
    Restore,
    /** DDColor: brightness in, colours out. */
    Colourise,
    /** Models with their own inputs (finding, outlining, filling). */
    Special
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

    private const val SAM_CREDIT = "MobileSAM, Chaoning Zhang et al., based on Segment Anything by Meta (github.com/ChaoningZhang/MobileSAM)"
    private const val SAM_HF = "https://huggingface.co/Acly/MobileSAM/resolve/0d3b403339b4674a82493d5e97964dd78089ddc8/"

    val REPAIR = AiModel(
        id = "fbcnn", task = AiTask.Repair, kind = ModelKind.Restore,
        title = "Repair", description = "Removes noise and blocks from old and often copied photos.",
        fileName = "fbcnn_color_fp16.onnx", sha256 = "1a678ff4f721b557fd8a7e560b99cb94ba92f201545c7181c703e7808b93e922", size = 143_910_675L,
        urls = mirrors("onnx/enhance/fbcnn/fbcnn_color_fp16.onnx"), licence = "Apache-2.0", credit = "FBCNN, Jiaxi Jiang et al. (github.com/jiaxi-jiang/FBCNN)"
    )
    val UNBLUR = AiModel(
        id = "nafnet", task = AiTask.Repair, kind = ModelKind.Restore,
        title = "Unblur", description = "Makes shaky photos clearer.",
        fileName = "deblurring_nafnet_2025may.onnx", sha256 = "07263f416febecce10193dd648e950b22e397cf521eedab1a114ef77b2bc9587", size = 91_736_251L,
        urls = mirrors("deblurring_nafnet_2025may.onnx"), licence = "MIT", credit = "NAFNet, megvii-model, from OpenCV Zoo (github.com/megvii-research/NAFNet)"
    )
    val RAIN = AiModel(
        id = "restormer-rain", task = AiTask.Repair, kind = ModelKind.Restore,
        title = "Remove rain", description = "Takes rain streaks out of a photo.",
        fileName = "restormer_deraining.onnx", sha256 = "1ef76f2f59cfe98fd626590f11e2c2cbe5b0870d9a4ce4f2b01ca3f02caefc87", size = 107_114_307L,
        urls = mirrors("restormer_deraining.onnx"), licence = "MIT", credit = "Restormer, Syed Waqas Zamir et al. (github.com/swz30/Restormer)"
    )
    val COLOURISE = AiModel(
        id = "ddcolor-tiny", task = AiTask.Repair, kind = ModelKind.Colourise,
        title = "Add colour", description = "Gives black and white photos believable colours.",
        fileName = "ddcolor_paper_tiny.ort", sha256 = "8186a8c21a5075c0c37860d7313043b6edb8a672067f73f3d8f5d362509f1bd3", size = 220_853_232L,
        urls = mirrors("onnx/enhance/other-models/ddcolor_paper_tiny.ort"), licence = "Apache-2.0", credit = "DDColor, Xiaoyang Kang et al. (github.com/piddnad/DDColor)"
    )
    val FILL = AiModel(
        id = "lama", task = AiTask.Fill, kind = ModelKind.Special,
        title = "Fill", description = "Fills the place of something that was removed.",
        fileName = "LaMa_512.onnx", sha256 = "1faef5301d78db7dda502fe59966957ec4b79dd64e16f03ed96913c7a4eb68d6", size = 208_044_816L,
        urls = mirrors("onnx/inpaint/lama/LaMa_512.onnx"), licence = "Apache-2.0", credit = "LaMa, Samsung Research (github.com/advimman/lama)"
    )
    val FIND = AiModel(
        id = "owlv2", task = AiTask.Find, kind = ModelKind.Special,
        title = "Find things", description = "Finds things in a photo from words.",
        fileName = "owlv2_base_patch16.onnx", sha256 = "88efc8080e992f8a600c069f2cf5a33b5012dff048c1fe1991e94cdb4e3127c5", size = 163_173_645L,
        urls = listOf(GH + "select__owlv2_base_patch16.onnx", "https://huggingface.co/onnx-community/owlv2-base-patch16-ensemble-ONNX/resolve/7516a13d8548c538079085d51907b8921e490dc8/onnx/model_quantized.onnx"),
        licence = "Apache-2.0", credit = "OWLv2, Google Research (github.com/google-research/scenic)"
    )
    val OUTLINE_LOOK = AiModel(
        id = "mobilesam-encoder", task = AiTask.Find, kind = ModelKind.Special,
        title = "Outlines, part 1", description = "Finds the exact edge of things.",
        fileName = "mobile_sam_encoder.onnx", sha256 = "580f5fb648ea1062c0aabc26217aed56921985f03f0cbbd852bba81d760cc749", size = 28_157_093L,
        urls = listOf(GH + "select__mobile_sam_encoder.onnx", SAM_HF + "mobile_sam_image_encoder.onnx"), licence = "Apache-2.0", credit = SAM_CREDIT
    )
    val OUTLINE = AiModel(
        id = "mobilesam-decoder", task = AiTask.Find, kind = ModelKind.Special,
        title = "Outlines, part 2", description = "Finds the exact edge of things.",
        fileName = "mobile_sam_decoder.onnx", sha256 = "8976b90a87ba50a6a72217a5ff994f7d25ce16f2229fcc1ed259e1294c622ffe", size = 16_496_559L,
        urls = listOf(GH + "select__mobile_sam_decoder.onnx", SAM_HF + "sam_mask_decoder_multi.onnx"), licence = "Apache-2.0", credit = SAM_CREDIT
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
        ),
        REPAIR, UNBLUR, RAIN, COLOURISE, FILL, FIND, OUTLINE_LOOK, OUTLINE
    )

    fun byId(id: String): AiModel? = all.firstOrNull { it.id == id }

    fun forTask(task: AiTask): List<AiModel> = all.filter { it.task == task }
}

/** A message for the user; never contains picture data. */
class AiException(message: String, cause: Throwable? = null) : Exception(message, cause)
