package biz.qbsystems.droidthings.core

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CivitaiTest {
    private val folder = createTempDirectory("civitai").toFile()
    private val weights = ByteArray(300_000) { it.toByte() }
    private var hash = MessageDigest.getInstance("SHA-256").digest(weights).joinToString("") { "%02x".format(it) }
    private var baseModel = "ZImageTurbo"
    private var type = "LORA"
    private var download = "file"

    /** What each request was: path, and the key that came with it. */
    private val asked = CopyOnWriteArrayList<Pair<String, String?>>()
    private val stuck = CountDownLatch(1)
    private val threads = Executors.newCachedThreadPool()

    // Civitai, and another server that has the files.
    private val storage = http { path ->
        if (path == "/stuck") stuck.await()
        200 to weights
    }
    private val site = http { path ->
        when {
            path.startsWith("/api/v1/model-versions/11") -> 200 to version(11, "v2", "\"modelId\": 5, \"model\": {\"name\": \"Ink <b>Style</b>!\", \"type\": \"$type\"},").encodeToByteArray()
            path.startsWith("/api/v1/models/5") ->
                200 to """{"name": "Ink", "type": "$type", "modelVersions": [${version(11, "v2")}, ${version(10, "v1").replace(baseModel, "Mochi")}]}""".encodeToByteArray()
            path.startsWith("/api/download/models/11") -> when (download) {
                "early" -> 403 to "{\"error\":\"Early Access\",\"deadline\":\"2027-01-05T11:53:12.068Z\"}".encodeToByteArray()
                "key" -> if (asked.last().second == "Bearer $KEY") 307 to files("file") else 401 to "{}".encodeToByteArray()
                else -> 307 to files(download)
            }
            else -> 404 to "{}".encodeToByteArray()
        }
    }
    private val lora get() = runBlocking { civitai().look("https://civitai.com/models/5?modelVersionId=11").single() }

    private fun files(name: String) = "http://localhost:${storage.address.port}/$name".encodeToByteArray()

    private fun civitai(key: String? = null) = Civitai(key, "http://127.0.0.1:${site.address.port}")

    private fun version(id: Int, name: String, more: String = "") = """{"id": $id, "name": "$name", $more "baseModel": "$baseModel",
        "trainedWords": ["ink style, ", "Ink Style", "black lines"], "usageControl": "Download", "somethingNew": {}, "files": [
        {"id": ${id}1, "name": "ink.safetensors", "type": "Model", "sizeKB": ${weights.size / 1024.0}, "hashes": {"SHA256": "${hash.uppercase()}"}},
        {"id": ${id}2, "name": "images.zip", "type": "Training Data", "sizeKB": 5, "hashes": {}}]}"""

    private fun http(answer: (String) -> Pair<Int, ByteArray>) = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = threads
        createContext("/") { exchange ->
            val path = exchange.requestURI.toString()
            asked += path to exchange.requestHeaders.getFirst("Authorization")
            val (status, body) = answer(path)
            if (status == 307) exchange.responseHeaders.add("Location", body.decodeToString())
            exchange.sendResponseHeaders(status, if (status == 307) -1 else body.size.toLong())
            if (status != 307) exchange.responseBody.use { it.write(body) }
            exchange.close()
        }
        start()
    }

    @AfterTest fun stop() {
        stuck.countDown()
        site.stop(0)
        storage.stop(0)
        threads.shutdownNow()
        folder.deleteRecursively()
    }

    private fun refusal(work: suspend () -> Unit) = assertFailsWith<CivitaiException> { runBlocking { work() } }

    private fun fetch(key: String? = null, file: File = File(folder, "x")) = runBlocking { civitai(key).download(lora, file) {} }

    @Test fun `reads links`() {
        fun link(text: String) = CivitaiLink.parse(text)
        assertEquals(CivitaiLink(5, null), link("https://civitai.com/models/5/ink-style"))
        assertEquals(CivitaiLink(5, 11), link("https://civitai.red/models/5?modelVersionId=11"))
        assertEquals(CivitaiLink(5, 11), link("Look: https://civitai.com/ru/models/5/x?a=b&modelVersionId=11#top\n"))
        assertEquals(CivitaiLink(null, 11, 3), link("https://civitai.com/api/download/models/11?type=Model&fileId=3"))
        assertEquals(CivitaiLink(5, null), link("civitai.com/models/5"))
        for (bad in listOf(
            "", "hello", "https://example.com/models/5", "https://civitai.com.example.com/models/5", "https://civitai.com@example.com/models/5",
            "https://user@civitai.com/models/5", "file://civitai.com/models/5", "https://civitai.com/images/5", "https://civitai.com/models/x", "https://[bad",
        )) assertNull(link(bad), bad)
    }

    @Test fun `says what is behind a link`() {
        val lora = lora
        assertEquals("Ink <b>Style</b>! v2", lora.title)
        assertEquals("ink style, black lines", lora.triggerWords)
        assertEquals(listOf("z_image"), lora.versions)
        val all = runBlocking { civitai().look("https://civitai.com/models/5") }
        assertEquals(listOf("v2" to null, "v1" to true), all.map { it.versionName to it.problem?.contains("Mochi") })
    }

    @Test fun `every kind of model has a table for its layers`() {
        for (version in Family.entries.flatMap { it.versions }) assertTrue(LayerTable.load(version)!!.main.isNotEmpty())
    }

    @Test fun `sends the key to Civitai only`() {
        fetch()
        assertContentEquals(weights, File(folder, "x").readBytes())
        download = "key"
        assertTrue("Add your Civitai API key" in refusal { fetch() }.also { assertTrue(it.needsKey) }.message!!)
        assertTrue("did not accept" in refusal { fetch("wrong") }.also { assertTrue(it.needsKey) }.message!!)
        asked.clear()
        fetch(KEY)
        assertEquals("Bearer $KEY", asked.single { "download" in it.first }.second)
        assertNull(asked.single { it.first == "/file" }.second)
    }

    @Test fun `accepts only what can be a key`() {
        assertEquals(KEY, Civitai.key(" $KEY\n"))
        for (bad in listOf("", "short", "$KEY\r\nCookie: a", "https://civitai.com/user/account")) assertNull(Civitai.key(bad), bad)
    }

    @Test fun `refuses what is not a LoRA or does not fit`() {
        fun look(link: String) = refusal { civitai().look(link) }.message!!
        val page = "https://civitai.com/models/5?modelVersionId=11"
        assertTrue("not a link" in look("https://example.com/models/5"))
        assertTrue("does not exist" in look("https://civitai.com/models/6"))
        type = "Checkpoint"
        assertTrue("not a LoRA" in look(page))
        type = "DoRA"
        assertTrue("DoRA" in look(page))
        type = "LORA"
        baseModel = "Hunyuan Video"
        assertTrue("Hunyuan Video" in look(page))
        baseModel = "ZImageTurbo"
        download = "early"
        assertTrue("early access on Civitai until 2027-01-05" in refusal { fetch() }.message!!)
        download = "file"
        hash = "0".repeat(64)
        assertTrue("damaged" in refusal { fetch() }.message!!)
    }

    @Test fun `stops at once`() = runBlocking {
        download = "stuck"
        val lora = lora
        val work = launch(Dispatchers.Default) { civitai().download(lora, File(folder, "x")) {} }
        withTimeout(10_000) { while (asked.none { it.first == "/stuck" }) delay(10) }
        withTimeout(3_000) { work.cancelAndJoin() }
    }

    private companion object {
        const val KEY = "0123456789abcdef0123456789abcdef"
    }
}
