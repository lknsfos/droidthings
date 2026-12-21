package biz.qbsystems.droidthings.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RecommendedSettingsTest {
    private val settings = RecommendedSettings.parse(
        """[
        {"name":"Lightning","configuration":{"model":"qwen_image_2512_q6p.ckpt","steps":4,"loras":[{"file":"fast.ckpt","weight":1,"mode":"all"}]}},
        {"name":"Qwen","configuration":{"model":"qwen_image_2512_q6p.ckpt","steps":30,"loras":[]}},
        {"name":"Turbo","version":"z_image","negative":"x","configuration":{"model":"z_image_turbo_1.0_q6p.ckpt","width":1024,"height":768,"steps":8,"guidanceScale":1,"sampler":17,"shift":3,"clipSkip":2,"upscaler":"missing.ckpt","controls":[]}},
        {"name":"broken"}
        ]""",
    )

    private fun model(file: String, version: String? = null) = ModelInfo(file, file, version, 512)

    @Test fun `matches another quantization and reads the values`() {
        val config = settings.configFor(model("z_image_turbo_1.0_i8x.ckpt"), emptySet())
        assertEquals("z_image_turbo_1.0_i8x.ckpt", config.model)
        assertEquals(listOf(1024, 768, 8, 17), listOf(config.width, config.height, config.steps, config.sampler))
        assertEquals(1f, config.guidanceScale)
        assertEquals("2", config.extras["clipSkip"].toString())
        assertNull(config.extras["upscaler"])
    }

    @Test fun `skips setups whose lora is missing`() {
        assertEquals(30, settings.configFor(model("qwen_image_2512_q6p.ckpt"), emptySet()).steps)
    }

    @Test fun `falls back to a parent model, then the architecture, then plain defaults`() {
        assertEquals("Qwen", settings.find(model("qwen_image_2512_mine_f16.ckpt"), emptySet())?.name)
        assertEquals("Turbo", settings.find(model("custom.ckpt", "z_image"), emptySet())?.name)
        assertEquals(512, settings.configFor(model("other.ckpt", "v1"), emptySet()).width)
    }
}
