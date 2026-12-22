package biz.qbsystems.droidthings.core

import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class GenerationConfigTest {
    private val extras = LenientJson.parseToJsonElement(
        """{"clipSkip":2,"seedMode":3,"resolutionDependentShift":false,"t5TextEncoder":true,"teaCacheEnd":-1,
            "decodingTileWidth":640,"clipLText":"hello","compressionArtifacts":"jpeg","causalInference":0}""",
    ) as JsonObject

    @Test fun `writes fields at the positions of the schema`() {
        val bytes = GenerationConfig("m.ckpt", 1024, 768, 8, 1.5f, 17, 3f, listOf(LoraSetting("l.ckpt", 0.5f, "refiner")))
            .merge(extras).toFlatBuffer(4_000_000_000, 0.7f)
        File("build/config.bin").writeBytes(bytes)
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val table = b.getInt(0)
        val vtable = table - b.getInt(table)
        fun at(slot: Int) = table + b.getShort(vtable + 4 + slot * 2)
        assertEquals(16, b.getShort(at(1)).toInt())
        assertEquals(12, b.getShort(at(2)).toInt())
        assertEquals(4_000_000_000, b.getInt(at(3)).toLong() and 0xffffffffL)
        assertEquals(8, b.getInt(at(4)))
        assertEquals(0.7f, b.getFloat(at(6)))
        assertEquals(17, b.get(at(8)).toInt())
        assertEquals(3f, b.getFloat(at(49)))
    }

    @Test fun `merge clamps bad values`() {
        val bad = LenientJson.parseToJsonElement("""{"width":1000,"height":99999,"sampler":99,"steps":0}""") as JsonObject
        val merged = GenerationConfig().merge(bad)
        assertEquals(listOf(1024, 2048, 18, 1), listOf(merged.width, merged.height, merged.sampler, merged.steps))
    }
}
