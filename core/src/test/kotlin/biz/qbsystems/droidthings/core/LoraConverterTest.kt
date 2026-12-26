package biz.qbsystems.droidthings.core

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.sql.DriverManager
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LoraConverterTest {
    private class Row(val name: String, val numbers: List<Int>, val dimensions: ByteArray, val data: ByteArray)

    private val folder = createTempDirectory("loras").toFile()

    /** Made with Draw Things' own importer from the files of [MadeUpLora], see tools/lora-tables. */
    private val expected = javaClass.getResource("/lora-expected.txt")!!.readText().trim().lines().map { it.split(' ') }

    @AfterTest fun clean() {
        folder.deleteRecursively()
    }

    private fun rows(file: File): List<Row> = DriverManager.getConnection("jdbc:sqlite:$file").use { database ->
        database.createStatement().use { statement ->
            assertEquals("ok", statement.executeQuery("PRAGMA integrity_check").use { it.next(); it.getString(1) })
            statement.executeQuery("SELECT name, type, format, datatype, dim, data FROM tensors ORDER BY name").use { result ->
                buildList { while (result.next()) add(Row(result.getString(1), (2..4).map(result::getInt), result.getBytes(5), result.getBytes(6))) }
            }
        }
    }

    private fun file(name: String, header: String, data: ByteArray = ByteArray(0)) = File(folder, name).apply {
        val bytes = header.encodeToByteArray()
        writeBytes(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(bytes.size.toLong()).array() + bytes + data)
    }

    private fun lora(vararg layers: String) = file("lora.safetensors", layers.joinToString(",", "{", "}") { "\"$it\":{\"dtype\":\"F16\",\"shape\":[2,2],\"data_offsets\":[0,8]}" }, ByteArray(8))

    private fun refusal(source: File, version: String = "z_image") =
        assertFailsWith<LoraFormatException> { LoraConverter.convert(source, File(folder, "x.ckpt"), version) }.reason

    @Test fun `gives the same as Draw Things' own importer`() {
        // To make the files for the importer, and to look at differences.
        val target = System.getenv("LORA_COMPARE")?.let(::File) ?: folder
        for ((version) in expected) MadeUpLora.write(File(target, "$version.safetensors"), version)
        for ((version, count, hash) in expected) {
            val source = File(target, "$version.safetensors")
            val converted = File(target, "$version.kotlin.ckpt")
            LoraConverter.convert(source, converted, version)
            val rows = rows(converted)
            val digest = MessageDigest.getInstance("SHA-256")
            for (row in rows) {
                digest.update("${row.name} ${row.numbers.joinToString(" ")} ${row.data.size} ".encodeToByteArray())
                digest.update(row.dimensions)
                digest.update(row.data)
            }
            assertEquals(count.toInt(), rows.size, version)
            assertEquals(hash, digest.digest().joinToString("") { "%02x".format(it) }, version)
        }
        for (source in File(target, "real").listFiles().orEmpty().filter { it.extension == "safetensors" }) {
            val version = File(source.path.removeSuffix("safetensors") + "version").readText().trim()
            LoraConverter.convert(source, File(target, source.nameWithoutExtension + ".kotlin.ckpt"), version)
        }
    }

    @Test fun `writes databases of all sizes`() {
        for (count in listOf(1, 2, 300, 40_000)) {
            val file = File(folder, "$count.ckpt")
            // Sizes around those where a tensor just fits on a page, or on several.
            fun size(i: Int) = if (count > 1000) i % 3 else (i * 131) % 20_000
            fun name(i: Int) = "__dit__[t-${(i * 7919L) % count}-${"x".repeat(i % 5)}]"
            TensorFile(file).use { output ->
                for (i in 0 until count) output.write(name(i), HalfTensor(listOf(size(i)), ShortArray(size(i)) { (it + i).toShort() }))
                output.finish()
            }
            val rows = rows(file).associateBy { it.name }
            assertEquals(count, rows.size)
            for (i in 0 until count) {
                val data = ByteBuffer.wrap(rows.getValue(name(i)).data).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                assertContentEquals(ShortArray(size(i)) { (it + i).toShort() }, ShortArray(data.remaining()).also { data.get(it) })
            }
        }
    }

    @Test fun `refuses what it can't convert`() {
        assertEquals(LoraFormatException.Reason.OTHER_KIND, refusal(lora("lycoris_layers_0_attention_to_q.lokr_w1")))
        assertEquals(LoraFormatException.Reason.OTHER_KIND, refusal(lora("a.lora_A.weight", "a.lora_B.weight", "a.dora_scale")))
        val flux = lora("transformer.single_transformer_blocks.0.attn.to_q.lora_A.weight", "transformer.single_transformer_blocks.0.attn.to_q.lora_B.weight")
        assertEquals(LoraFormatException.Reason.OTHER_MODEL, refusal(flux))
        // The numbers don't fit into the layer of Draw Things.
        assertEquals(LoraFormatException.Reason.BROKEN, refusal(flux.let { lora("diffusion_model.single_blocks.0.linear1.lora_A.weight", "diffusion_model.single_blocks.0.linear1.lora_B.weight") }, "flux1"))
        for (broken in listOf(
            file("a", "[]"), file("b", "{"), file("c", "{\"a\":{}}"), File(folder, "d").apply { writeText("<html>") },
            file("e", "{\"a.lora_B.weight\":{\"dtype\":\"F16\",\"shape\":[2],\"data_offsets\":[0,4]}}"),
        )) assertFailsWith<IOException>(broken.name) { LoraConverter.convert(broken, File(folder, "x.ckpt"), "z_image") }
    }

    @Test fun `tells the sizes of Anima apart`() {
        fun version(vararg layers: String) = LoraConverter.animaVersion(lora(*layers))
        assertEquals("cosmos2.5_2b", version("lora_unet_blocks_0_mlp.alpha", "lora_unet_blocks_27_mlp.alpha"))
        assertEquals("cosmos2.5_2.9b", version("diffusion_model.blocks.39.mlp.alpha", "diffusion_model.blocks.2.mlp.alpha"))
    }

    @Test fun `converts to half floats`() {
        for (bits in 0..0xffff) {
            val value = Tensor.halfToFloat(bits)
            if (!value.isNaN()) assertEquals(bits.toShort(), SafeTensors.toHalf(value))
        }
        assertEquals(0x3c00, SafeTensors.toHalf(1.0009f))
        assertEquals(0x7c00, SafeTensors.toHalf(1e9f))
        assertTrue(SafeTensors.toHalf(Float.NaN) > 0x7c00)
        assertEquals(0, SafeTensors.toHalf(1e-30f))
    }
}
