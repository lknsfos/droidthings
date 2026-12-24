package biz.qbsystems.droidthings

import biz.qbsystems.droidthings.core.Catalog
import biz.qbsystems.droidthings.core.GenerationConfig
import biz.qbsystems.droidthings.core.LoraInfo
import biz.qbsystems.droidthings.core.LoraSetting
import biz.qbsystems.droidthings.core.ModelInfo
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SettingsTextTest {
    private val config = GenerationConfig(
        "z.ckpt", 1024, 768, 8, 1.5f, 17, 3f, listOf(LoraSetting("ink.ckpt", 0.8f), LoraSetting("film.ckpt", -0.35f, "base")),
        JsonObject(mapOf("clipSkip" to JsonPrimitive(2), "refinerModel" to JsonPrimitive("refiner.ckpt"))),
    )
    private val text = settingsText("A \"quiet\" harbour\nat night", "blurry", config, 4_000_000_000)
    private val before = Draft("old", "old", GenerationConfig("other.ckpt", loras = listOf(LoraSetting("x.ckpt"))), seed = 1, count = 3)

    private fun catalog(vararg loras: LoraInfo, models: List<String> = listOf("z.ckpt"), files: Set<String> = emptySet()) =
        Catalog(models.map { ModelInfo(it, it, "z_image", 1024) }, loras.toList(), files)

    private val ink = LoraInfo("ink.ckpt", "Ink Wash", "z_image", 0.6f)
    private val film = LoraInfo("film.ckpt", "Film Grain", "z_image", 0.6f)

    @Test fun `everything comes back`() {
        val expected = Draft("A \"quiet\" harbour\nat night", "blurry", config, 4_000_000_000)
        for (catalog in listOf(Catalog(), catalog(ink, film))) {
            val imported = assertNotNull(importSettings("Look at this:\n$text\nBye", before, catalog))
            assertEquals(expected, imported.draft)
            assertEquals(emptyList(), imported.skipped)
        }
    }

    @Test fun `what the Mac lacks is left out`() {
        val imported = importSettings(text, before, catalog(ink, files = setOf("z.ckpt", "ink.ckpt")))!!
        assertEquals(listOf(LoraSetting("ink.ckpt", 0.8f)), imported.draft.config.loras)
        assertEquals(setOf("clipSkip"), imported.draft.config.extras.keys)
        assertEquals(listOf("film", "refiner"), imported.skipped)
    }

    @Test fun `another model keeps only LoRAs that fit it`() {
        val imported = importSettings(text, before, catalog(ink, film.copy(version = "flux1"), models = listOf("other.ckpt")))!!
        assertEquals("other.ckpt", imported.draft.config.model)
        assertEquals(listOf("ink.ckpt"), imported.draft.config.loras.map { it.file })
        assertEquals(listOf("z", "Film Grain"), imported.skipped)
    }

    @Test fun `reads a configuration from Draw Things`() {
        val json = """{"model":"z.ckpt","width":832,"height":1216,"seed":-1,"steps":6,"guidanceScale":1,"loras":[{"file":"ink.ckpt","weight":0.5}],"batchCount":4}"""
        val draft = importSettings(json, before, catalog(ink))!!.draft
        assertEquals(listOf<Any?>("old", 832, 1216, 6, null, 1), draft.run { listOf(prompt, config.width, config.height, config.steps, seed, count) })
        assertEquals(LoraSetting("ink.ckpt", 0.5f), draft.config.loras.single())
    }

    @Test fun `other text is refused and odd values do no harm`() {
        for (other in listOf("", "hello", "{", "} {", "{hello}", """{"name":"x"}""", "[1]")) assertNull(importSettings(other, before, Catalog()), other)
        val odd = importSettings("""{"prompt":{"a":1},"steps":1e99,"width":"wide","sampler":99,"loras":[1,{"file":["x"]},{"file":"a","weight":{}}],"seed":1e30}""", before, Catalog())!!.draft
        assertEquals(listOf<Any?>("old", 150, 1024, null), listOf(odd.prompt, odd.config.steps, odd.config.width, odd.seed))
        assertEquals(listOf(LoraSetting("a")), odd.config.loras)
        odd.config.toFlatBuffer(1)
    }
}
