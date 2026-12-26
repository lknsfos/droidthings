package biz.qbsystems.droidthings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import biz.qbsystems.droidthings.core.GenerationConfig
import biz.qbsystems.droidthings.core.LoraSetting
import biz.qbsystems.droidthings.core.OnlineLora
import biz.qbsystems.droidthings.core.ServerAddress
import biz.qbsystems.droidthings.proto.EchoReply
import biz.qbsystems.droidthings.proto.EchoRequest
import biz.qbsystems.droidthings.proto.FileExistenceResponse
import biz.qbsystems.droidthings.proto.FileListRequest
import biz.qbsystems.droidthings.proto.FileUploadRequest
import biz.qbsystems.droidthings.proto.ImageGenerationRequest
import biz.qbsystems.droidthings.proto.ImageGenerationResponse
import biz.qbsystems.droidthings.proto.ImageGenerationServiceGrpc
import biz.qbsystems.droidthings.proto.MetadataOverride
import biz.qbsystems.droidthings.proto.UploadResponse
import biz.qbsystems.droidthings.ui.CivitaiDialog
import biz.qbsystems.droidthings.ui.CivitaiKeySection
import biz.qbsystems.droidthings.ui.CreateActions
import biz.qbsystems.droidthings.ui.CreateScreen
import biz.qbsystems.droidthings.ui.CreateState
import biz.qbsystems.droidthings.ui.DroidThingsTheme
import com.google.protobuf.ByteString
import com.sun.net.httpserver.HttpServer
import io.grpc.InsecureServerCredentials
import io.grpc.okhttp.OkHttpServerBuilder
import io.grpc.stub.StreamObserver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LoraImportsTest {
    private fun safetensors(vararg layers: String): ByteArray {
        val header = layers.joinToString(",", "{", "}") { "\"$it\":{\"dtype\":\"F16\",\"shape\":[12,12],\"data_offsets\":[0,288]}" }.encodeToByteArray()
        return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(header.size.toLong()).array() + header + ByteArray(288) { 1 }
    }

    /** What Civitai has under each number. */
    private val weights = mapOf(
        1 to safetensors("diffusion_model.layers.0.attention.to_q.lora_A.weight", "diffusion_model.layers.0.attention.to_q.lora_B.weight"),
        2 to safetensors("diffusion_model.layers.0.attention.to_q.lokr_w1", "diffusion_model.layers.0.attention.to_q.lokr_w2"),
        3 to safetensors("transformer.single_transformer_blocks.0.attn.to_q.lora_A.weight", "transformer.single_transformer_blocks.0.attn.to_q.lora_B.weight"),
    )
    private val downloads = CopyOnWriteArrayList<Int>()
    private var needsKey = false
    private val civitai = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            val id = exchange.requestURI.path.substringAfterLast('/').toInt()
            val data = weights.getValue(id)
            val isDownload = "download" in exchange.requestURI.path
            val body = if (isDownload) data else """{"id": $id, "name": "v2", "baseModel": "ZImageTurbo", "trainedWords": ["ink style"],
                "model": {"name": "Ink", "type": "LORA"}, "files": [{"id": 9, "name": "ink.safetensors", "type": "Model",
                "sizeKB": ${data.size / 1024.0}, "hashes": {"SHA256": "${hash(data)}"}}]}""".encodeToByteArray()
            if (isDownload) downloads += id
            val refused = isDownload && needsKey && exchange.requestHeaders.getFirst("Authorization") == null
            exchange.sendResponseHeaders(if (refused) 401 else 200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        start()
    }

    private fun hash(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    private val files = ConcurrentHashMap<String, ByteArray>()
    private val requests = LinkedBlockingQueue<ImageGenerationRequest>()
    private val mac = OkHttpServerBuilder.forPort(0, InsecureServerCredentials.create()).addService(
        object : ImageGenerationServiceGrpc.ImageGenerationServiceImplBase() {
            override fun echo(request: EchoRequest, reply: StreamObserver<EchoReply>) {
                val models = """[{"file": "z.ckpt", "name": "Z Image", "version": "z_image"}]"""
                reply.onNext(EchoReply.newBuilder().addAllFiles(files.keys).setOverride(MetadataOverride.newBuilder().setModels(ByteString.copyFromUtf8(models))).build())
                reply.onCompleted()
            }

            override fun filesExist(request: FileListRequest, reply: StreamObserver<FileExistenceResponse>) {
                reply.onNext(FileExistenceResponse.newBuilder().addAllFiles(request.filesList).addAllExistences(request.filesList.map { files.containsKey(it) }).build())
                reply.onCompleted()
            }

            override fun uploadFile(reply: StreamObserver<UploadResponse>) = object : StreamObserver<FileUploadRequest> {
                val data = ByteArrayOutputStream()
                var name = ""

                override fun onNext(value: FileUploadRequest) {
                    if (value.hasInitRequest()) name = value.initRequest.filename else value.chunk.content.writeTo(data)
                    reply.onNext(UploadResponse.newBuilder().setChunkUploadSuccess(true).setReceivedOffset(data.size().toLong()).build())
                }

                override fun onError(t: Throwable) = Unit

                override fun onCompleted() {
                    files[name] = data.toByteArray()
                    reply.onCompleted()
                }
            }

            override fun generateImage(request: ImageGenerationRequest, reply: StreamObserver<ImageGenerationResponse>) {
                requests += request
            }
        },
    ).build().start()

    private val folder = Files.createTempDirectory("droidthings").toFile()
    private val temporary = File(folder, "lora")
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(main)
    private val app = Services(DesktopPlatform(), FileStorage(folder.resolve("settings.json")), folder, folder, scope, "http://127.0.0.1:${civitai.address.port}")
    private val imports by lazy { app.imports }
    private suspend fun <T> onMain(block: suspend () -> T): T = withContext(main) { block() }

    @AfterTest fun stop() {
        main.close()
        civitai.stop(0)
        mac.shutdownNow()
        folder.deleteRecursively()
    }

    private suspend fun connect() {
        onMain { app.server.connect(ServerAddress("127.0.0.1", mac.port, tls = false)) }
        withTimeout(10_000) { app.server.info.first { it != null } }
    }

    private suspend fun find(id: Int): OnlineLora {
        onMain { imports.open("https://civitai.com/api/download/models/$id") }
        return withTimeout(10_000) { imports.state.first { !it.looking } }.found.single()
    }

    /** Returns why it was not added, or null. */
    private suspend fun add(id: Int): String? {
        val lora = find(id)
        onMain { imports.add(lora) }
        return withTimeout(10_000) { imports.state.first { it.working == null } }.failure.also { assertFalse(temporary.exists()) }
    }

    @Test fun `puts a LoRA on the Mac and tells Draw Things what it is`() = runBlocking {
        connect()
        assertNull(add(1))
        assertTrue("Ink is on the Mac" in imports.message.value!!)
        val name = files.keys.single()
        assertEquals("ink_v2_${hash(weights.getValue(1)).take(8)}_lora_f16.ckpt", name)
        assertEquals("SQLite format 3", files.getValue(name).copyOf(15).decodeToString())
        val lora = withTimeout(10_000) { app.server.info.first { it!!.catalog.loras.isNotEmpty() } }!!.catalog.loras.single()
        assertEquals("Ink v2" to "ink style", lora.name to lora.triggerWords)

        onMain { app.generator.add(Draft("a cat", config = GenerationConfig("z.ckpt", loras = listOf(LoraSetting(name)))), null) }
        val request = assertNotNull(requests.poll(10, TimeUnit.SECONDS))
        assertEquals("""[{"name":"Ink v2","file":"$name","prefix":"ink style","version":"z_image"}]""", request.override.loras.toStringUtf8())
        onMain { app.generator.cancel() }

        // Another device, or a new installation, needs only to know what it is.
        files[name] = ByteArray(1)
        app.settings.addedLoras = emptyMap()
        downloads.clear()
        assertNull(add(1))
        assertEquals(emptyList(), downloads.toList())
        assertEquals(setOf(name), app.settings.addedLoras.keys)
        assertEquals(1, files.getValue(name).size)
    }

    @Test fun `says why something was not added`() = runBlocking {
        connect()
        assertTrue("LoKr" in add(2)!!)
        assertTrue("made for something else" in add(3)!!)
        needsKey = true
        assertTrue("Add your Civitai API key" in add(1)!!)
        assertTrue(imports.state.value.failureNeedsKey)
        onMain { imports.setKey("0123456789abcdef") }
        assertNull(add(1))
        mac.shutdownNow().awaitTermination(5, TimeUnit.SECONDS)
        assertTrue("The Mac did not answer" in add(2)!!)
        assertEquals(1, files.size)
    }

    @Test fun `stops when asked, and leaves nothing behind`() = runBlocking {
        connect()
        temporary.mkdirs()
        val lora = find(1)
        assertFalse(temporary.exists(), "Left over from the last time")
        onMain { imports.add(lora.copy(url = "http://192.0.2.1/")) }
        assertEquals("Ink", imports.state.value.working?.name)
        onMain { imports.cancel() }
        withTimeout(5_000) { imports.state.first { it.working == null } }
        assertNull(imports.state.value.failure)
        assertFalse(temporary.exists())
        assertTrue(files.isEmpty())
    }

    @Test fun `a shared link opens the dialog, and settings still fill the screen`() = runBlocking {
        connect()
        val model = onMain { MainViewModel(app) }
        onMain { model.takeShared("Look at this\nhttps://civitai.com/models/7?modelVersionId=1") }
        assertEquals("Ink", withTimeout(10_000) { imports.state.first { it.open && !it.looking } }.found.single().modelName)
        onMain { app.imports.close() }
        onMain { model.takeShared(settingsText("a cat on https://civitai.com/models/1", "", GenerationConfig("z.ckpt"), null)) }
        assertFalse(app.imports.state.value.open)
        withTimeout(10_000) { model.draft.first { "a cat" in it.prompt } }
        Unit
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun `the dialog asks for a link and then for a version`() = runDesktopComposeUiTest(420, 820) {
        val online = OnlineLora(11, 111, "Ink drawings for everyone", "v2", "ink.safetensors", 20_300_000, "ZImageTurbo", "ab", "", "ink style", listOf("z_image"))
        var state by mutableStateOf(ImportState(open = true))
        val looked = mutableListOf<String>()
        val added = mutableListOf<OnlineLora>()
        val keys = mutableListOf<String?>()
        setContent {
            DroidThingsTheme(true) {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        CreateScreen(CreateState(Draft(), Connection.NotSetUp, hasServer = true, importing = state), CreateActions(), Modifier.weight(1f))
                        CivitaiKeySection(state.hasKey) { keys += it }
                    }
                    if (state.open) CivitaiDialog(
                        state, { looked += it }, { state = state.copy(found = emptyList()) }, { added += it },
                        { keys += it; state = state.copy(hasKey = true) }, { state = state.copy(open = false) },
                    )
                }
            }
        }
        fun shoot(name: String) {
            waitForIdle()
            val image = onAllNodes(isRoot()).let { it[it.fetchSemanticsNodes().size - 1] }.captureToImage()
            File("build/screens").apply { mkdirs() }.resolve("$name.png")
                .writeBytes(Image.makeFromBitmap(image.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
        onNodeWithText("Find").assertIsNotEnabled()
        shoot("civitai-link")
        onAllNodes(hasText("Add API key")).let { it[it.fetchSemanticsNodes().size - 1] }.performClick()
        onNodeWithText("Save").assertIsNotEnabled()
        onNodeWithText("API key").performTextInput("0123456789abcdef")
        shoot("civitai-key")
        onNodeWithText("Save").performClick()
        assertEquals(listOf<String?>("0123456789abcdef"), keys)
        onNodeWithText("Link").performTextInput("https://civitai.com/models/1")
        onNodeWithText("Find").assertIsEnabled().performClick()
        assertEquals(listOf("https://civitai.com/models/1"), looked)

        state = state.copy(
            found = listOf(online, online.copy(file = 2, versionName = "v1"), online.copy(file = 3, versionName = "video", baseModel = "Mochi", problem = "This LoRA is for Mochi, which the app can't convert for Draw Things.")),
        )
        shoot("civitai-choice")
        onNodeWithText("v1").performClick()
        onNodeWithText("Add").performClick()
        assertEquals(2, added.single().file)
        state = ImportState(working = Importing("Ink drawings for everyone", Importing.Step.CONVERTING, 0.4f), failure = "Ink was not added. Civitai gives this file only to people with an account. Add your Civitai API key.", failureNeedsKey = true)
        shoot("civitai-progress")
        onNodeWithText("Adding Ink drawings for everyone").assertExists()
        onNodeWithText("Set API key").assertExists()
    }
}
