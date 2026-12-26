package biz.qbsystems.droidthings.core

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import java.util.zip.GZIPInputStream

/**
 * Where Draw Things keeps the weights of one kind of model, by the names that others give to its layers.
 * The files in resources/lora come from Draw Things' own importer, see tools/lora-tables.
 */
@Serializable
internal class LayerTable(
    val main: Map<String, Target>, val fixed: Map<String, Target>, val others: List<Other>,
    val text1: Map<String, Target>, val text2: Map<String, Target>,
) {
    @Serializable
    class Other(val model: String, val layers: Map<String, Target>)

    /** One layer can be several in Draw Things. Then either its outputs or its inputs are divided between them. */
    @Serializable
    class Target(
        val to: List<String>,
        /** True if the inputs are divided. */
        @SerialName("in") val byInput: Boolean = false,
        /** Where each part begins. There may be one more, for the end. Without it all parts have the same size. */
        val offsets: List<Int>? = null,
        val scale: Float = 1f, val shift: Float = 0f,
        /** The parts in which each head has pairs of numbers that Draw Things keeps in another order. */
        val interleaved: Set<Int> = emptySet(),
        val heads: Int = 0, val head: Int = 0,
        /** How much of each head this is about, if it is not all of it. */
        val part: Int? = null,
    )

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        @OptIn(ExperimentalSerializationApi::class)
        fun load(version: String): LayerTable? =
            LayerTable::class.java.getResourceAsStream("/lora/$version.json.gz")?.use { json.decodeFromStream<LayerTable>(GZIPInputStream(it)) }
    }
}
