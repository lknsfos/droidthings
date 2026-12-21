package biz.qbsystems.droidthings.core

/**
 * Turns the latents that arrive during sampling into a rough RGB picture with a linear projection.
 * Coefficients are the widely used per-family latent-to-RGB factors, normalised to -1..1.
 */
object LatentPreview {
    private class Projection(val bias: FloatArray, val weights: FloatArray)

    fun render(tensor: Tensor, version: String?): PixelImage? {
        val projection = projectionFor(tensor.channels, version.orEmpty()) ?: return null
        val values = tensor.values
        val channels = tensor.channels
        val rgb = FloatArray(3)
        val pixels = IntArray(tensor.width * tensor.height) { p ->
            for (c in 0..2) {
                var sum = projection.bias[c]
                for (k in 0 until channels) sum += values[p * channels + k] * projection.weights[k * 3 + c]
                rgb[c] = if (sum.isNaN()) 0f else ((sum + 1f) * 127.5f).coerceIn(0f, 255f)
            }
            (0xff shl 24) or (rgb[0].toInt() shl 16) or (rgb[1].toInt() shl 8) or rgb[2].toInt()
        }
        return PixelImage(tensor.width, tensor.height, pixels)
    }

    private fun projectionFor(channels: Int, version: String): Projection? = when (channels) {
        4 -> if (version == "v1" || version == "v2" || version == "svd_i2v") sd1 else sdxl
        16 -> when {
            version.startsWith("sd3") -> sd3
            version.startsWith("wan") || version.startsWith("qwen") -> wan21
            else -> flux1
        }
        32 -> flux2
        else -> null
    }

    private val sd1 = Projection(
        floatArrayOf(-0.21618f, -0.21692f, -0.21931f),
        floatArrayOf(
            0.3884f, 0.32265f, 0.31601f,
            0.22767f, 0.33329f, 0.14847f,
            -0.18798f, 0.194f, 0.23548f,
            -0.30979f, -0.39865f, -0.64312f,
        ),
    )

    private val sdxl = Projection(
        floatArrayOf(0.1109f, -0.00031373f, -0.10196f),
        floatArrayOf(
            0.37016f, 0.41755f, 0.45633f,
            -0.22835f, -0.011469f, 0.034301f,
            0.0932f, 0.10189f, -0.026459f,
            -0.29853f, -0.21995f, -0.20958f,
        ),
    )

    private val sd3 = Projection(
        floatArrayOf(0.2394f, 0.2135f, 0.1925f),
        floatArrayOf(
            -0.0922f, -0.0175f, 0.0749f,
            0.0311f, 0.0633f, 0.0954f,
            0.1994f, 0.0927f, 0.0458f,
            0.0856f, 0.0339f, 0.0902f,
            0.0587f, 0.0272f, -0.0496f,
            -0.0006f, 0.1104f, 0.0309f,
            0.0978f, 0.0306f, 0.0427f,
            -0.0042f, 0.1038f, 0.1358f,
            -0.0194f, 0.002f, 0.0669f,
            -0.0488f, 0.013f, -0.0268f,
            0.0922f, 0.0988f, 0.0951f,
            -0.0278f, 0.0524f, -0.0542f,
            0.0332f, 0.0456f, 0.0895f,
            -0.0069f, -0.003f, -0.081f,
            -0.0596f, -0.0465f, -0.0293f,
            -0.1448f, -0.1463f, -0.1189f,
        ),
    )

    private val flux1 = Projection(
        floatArrayOf(-0.0329f, -0.0718f, -0.0851f),
        floatArrayOf(
            -0.0346f, 0.0244f, 0.0681f,
            0.0034f, 0.021f, 0.0687f,
            0.0275f, -0.0668f, -0.0433f,
            -0.0174f, 0.016f, 0.0617f,
            0.0859f, 0.0721f, 0.0329f,
            0.0004f, 0.0383f, 0.0115f,
            0.0405f, 0.0861f, 0.0915f,
            -0.0236f, -0.0185f, -0.0259f,
            -0.0245f, 0.025f, 0.118f,
            0.1008f, 0.0755f, -0.0421f,
            -0.0515f, 0.0201f, 0.0011f,
            0.0428f, -0.0012f, -0.0036f,
            0.0817f, 0.0765f, 0.0749f,
            -0.1264f, -0.0522f, -0.1103f,
            -0.028f, -0.0881f, -0.0499f,
            -0.1262f, -0.0982f, -0.0778f,
        ),
    )

    private val wan21 = Projection(
        floatArrayOf(-0.1835f, -0.0868f, -0.336f),
        floatArrayOf(
            -0.1299f, -0.1692f, 0.2932f,
            0.0671f, 0.0406f, 0.0442f,
            0.3568f, 0.2548f, 0.1747f,
            0.0372f, 0.2344f, 0.142f,
            0.0313f, 0.0189f, -0.0328f,
            0.0296f, -0.0956f, -0.0665f,
            -0.3477f, -0.4059f, -0.2925f,
            0.0166f, 0.1902f, 0.1975f,
            -0.0412f, 0.0267f, -0.1364f,
            -0.1293f, 0.074f, 0.1636f,
            0.068f, 0.3019f, 0.1128f,
            0.0032f, 0.0581f, 0.0639f,
            -0.1251f, 0.0927f, 0.1699f,
            0.006f, -0.0633f, 0.0005f,
            0.3477f, 0.2275f, 0.295f,
            0.1984f, 0.0913f, 0.1861f,
        ),
    )

    private val flux2 = Projection(
        floatArrayOf(-0.0329f, -0.0718f, -0.0851f),
        floatArrayOf(
            0.0058f, 0.0113f, 0.0073f,
            0.0495f, 0.0443f, 0.0836f,
            -0.0099f, 0.0096f, 0.0644f,
            0.2144f, 0.3009f, 0.3652f,
            0.0166f, -0.0039f, -0.0054f,
            0.0157f, 0.0103f, -0.016f,
            -0.0398f, 0.0902f, -0.0235f,
            -0.0052f, 0.0095f, 0.0109f,
            -0.3527f, -0.2712f, -0.1666f,
            -0.0301f, -0.0356f, -0.018f,
            -0.0107f, 0.0078f, 0.0013f,
            0.0746f, 0.009f, -0.0941f,
            0.0156f, 0.0169f, 0.007f,
            -0.0034f, -0.004f, -0.0114f,
            0.0032f, 0.0181f, 0.008f,
            -0.0939f, -0.0008f, 0.0186f,
            0.0018f, 0.0043f, 0.0104f,
            0.0284f, 0.0056f, -0.0127f,
            -0.0024f, -0.0022f, -0.003f,
            0.1207f, -0.0026f, 0.0065f,
            0.0128f, 0.0101f, 0.0142f,
            0.0137f, -0.0072f, -0.0007f,
            0.0095f, 0.0092f, -0.0059f,
            0f, -0.0077f, -0.0049f,
            -0.0465f, -0.0204f, -0.0312f,
            0.0095f, 0.0012f, -0.0066f,
            0.029f, -0.0034f, 0.0025f,
            0.022f, 0.0169f, -0.0048f,
            -0.0332f, -0.0457f, -0.0468f,
            -0.0085f, 0.0389f, 0.0609f,
            -0.0076f, 0.0003f, -0.0043f,
            -0.0111f, -0.046f, -0.0614f,
        ),
    )

}
