package biz.qbsystems.droidthings.core

import biz.qbsystems.droidthings.proto.ChunkState
import biz.qbsystems.droidthings.proto.EchoReply
import biz.qbsystems.droidthings.proto.EchoRequest
import biz.qbsystems.droidthings.proto.ImageGenerationRequest
import biz.qbsystems.droidthings.proto.ImageGenerationResponse
import biz.qbsystems.droidthings.proto.ImageGenerationServiceGrpc
import biz.qbsystems.droidthings.proto.ImageGenerationSignpostProto
import biz.qbsystems.droidthings.proto.MetadataOverride
import com.google.protobuf.ByteString
import io.grpc.InsecureServerCredentials
import io.grpc.Server
import io.grpc.TlsServerCredentials
import io.grpc.okhttp.OkHttpServerBuilder
import io.grpc.stub.ServerCallStreamObserver
import io.grpc.stub.StreamObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DrawThingsClientTest {
    private var server: Server? = null
    private var client: DrawThingsClient? = null
    private val fake = FakeDrawThings()

    private fun resource(name: String) = checkNotNull(javaClass.getResourceAsStream("/$name"))

    private fun start(serverTls: Boolean = true, clientTls: Boolean = serverTls, secret: String = ""): DrawThingsClient {
        val credentials = if (serverTls) TlsServerCredentials.create(resource("server.crt"), resource("server.key"))
        else InsecureServerCredentials.create()
        val started = OkHttpServerBuilder.forPort(0, credentials).addService(fake).build().start()
        server = started
        return DrawThingsClient(ServerAddress("127.0.0.1", started.port, clientTls, secret), "test").also { client = it }
    }

    @AfterTest fun stop() {
        client?.close()
        server?.shutdownNow()
    }

    private fun DrawThingsClient.run(prompt: String = "a cat") =
        generate(GenerationConfig(model = "m.ckpt"), 7, prompt, "bad", "z_image")

    @Test fun `lists models over TLS with the Draw Things certificate`() = runBlocking {
        val info = start().connect()
        assertTrue(info.modelBrowsing)
        assertEquals(listOf("Alpha", "Zeta"), info.catalog.models.map { it.name })
        assertEquals(1024, info.catalog.models[0].defaultSize)
        assertEquals("sdxl_base_v0.9", info.catalog.models[0].version)
        assertEquals(0.8f, info.catalog.loras.single().weight)
        assertEquals("ink style", info.catalog.loras.single().triggerWords)
    }

    @Test fun `works without TLS`() = runBlocking {
        assertEquals(2, start(serverTls = false).connect().catalog.models.size)
    }

    @Test fun `generates a chunked image with progress`() = runBlocking {
        val events = start().run().toList()
        val finished = assertIs<GenerationEvent.Finished>(events.last())
        assertEquals(96, finished.images.single().width)
        val steps = events.filterIsInstance<GenerationEvent.Progress>().filter { it.stage == Stage.SAMPLING }.map { it.step }
        assertEquals(listOf(1, 2), steps)
        val request = checkNotNull(fake.request)
        assertEquals("a cat", request.prompt)
        assertEquals("bad", request.negativePrompt)
        assertTrue(request.chunked)
    }

    @Test fun `sends the source image and the strength`() = runBlocking {
        val config = GenerationConfig(model = "m.ckpt", width = 320, height = 256)
        val source = PixelImage(320, 256, IntArray(320 * 256) { (0xff shl 24) or it })
        start().generate(config, 7, "a cat", "", null, source, 0.4f).toList()
        val request = checkNotNull(fake.request)
        val data = request.contentsList.single().toByteArray()
        assertEquals(MessageDigest.getInstance("SHA-256").digest(data).toList(), request.image.toByteArray().toList())
        assertEquals(source.argb.toList(), Tensor.decodeImage(data).argb.toList())
        assertEquals(config.toFlatBuffer(7, 0.4f).toList(), request.configuration.toByteArray().toList())
        client!!.run().toList()
        assertFalse(fake.request!!.hasImage())
        assertFailsWith<IllegalArgumentException> { client!!.generate(config.copy(width = 512), 7, "", "", null, source).toList() }
        Unit
    }

    @Test fun `sends the painted area next to the source image`() = runBlocking {
        val config = GenerationConfig(model = "m.ckpt", width = 320, height = 256)
        val source = PixelImage(320, 256, IntArray(320 * 256))
        val mask = Mask(320, 256, BooleanArray(320 * 256) { it < 1000 })
        start().generate(config, 7, "a cat", "", null, source, 0.4f, mask).toList()
        val request = checkNotNull(fake.request)
        val contents = request.contentsList.associateBy { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).toList() }
        assertEquals(2, contents.size)
        assertEquals(Tensor.encodeMask(mask).toList(), contents[request.mask.toByteArray().toList()]!!.toByteArray().toList())
        assertEquals(Tensor.encodeImage(source).toList(), contents[request.image.toByteArray().toList()]!!.toByteArray().toList())
        // Draw Things ends itself when these sizes differ.
        assertFailsWith<IllegalArgumentException> { client!!.generate(config, 7, "", "", null, source, 1f, Mask(256, 320, BooleanArray(320 * 256))).toList() }
        assertFailsWith<IllegalArgumentException> { client!!.generate(config, 7, "", "", null, null, 1f, mask).toList() }
        Unit
    }

    @Test fun `knows which models edit`() = runBlocking {
        val catalog = start().connect().catalog
        assertFalse(catalog.edits(GenerationConfig("z.ckpt")))
        assertTrue(catalog.edits(GenerationConfig("a.ckpt")))
        assertTrue(catalog.edits(GenerationConfig("z.ckpt", loras = listOf(LoraSetting("l.ckpt")))))
    }

    @Test fun `cancelling reaches the server`() = runBlocking {
        assertIs<GenerationEvent.Progress>(start().run("forever").first())
        assertTrue(fake.cancelled.await(5, TimeUnit.SECONDS))
    }

    /** Passes bytes on until it is cut, and then goes silent, as a network does that disappears. */
    private class Cable(private val target: Int) : AutoCloseable {
        private val door = ServerSocket(0)
        val port get() = door.localPort
        @Volatile private var cut = false
        private val ends = CopyOnWriteArrayList<Socket>()

        init {
            thread(isDaemon = true) {
                runCatching {
                    while (true) {
                        val near = door.accept()
                        val far = Socket("127.0.0.1", target)
                        ends += listOf(near, far)
                        pass(near, far)
                        pass(far, near)
                    }
                }
            }
        }

        private fun pass(from: Socket, to: Socket) = thread(isDaemon = true) {
            runCatching {
                val buffer = ByteArray(8192)
                while (true) {
                    val size = from.getInputStream().read(buffer)
                    if (size < 0) break
                    if (!cut) to.getOutputStream().run { write(buffer, 0, size); flush() }
                }
            }
        }

        /** With [doorStays] the server still answers new connections, as a busy one does. */
        fun cut(doorStays: Boolean) {
            cut = true
            if (!doorStays) door.close()
        }

        /** What a program that quits looks like. */
        fun hangUp() {
            door.close()
            ends.forEach { it.close() }
        }

        override fun close() = door.close()
    }

    @Test fun `notices that the network is gone, but waits for a silent server`() = runBlocking {
        start(serverTls = false)
        for (doorStays in listOf(false, true)) Cable(server!!.port).use { cable ->
            DrawThingsClient(ServerAddress("127.0.0.1", cable.port, false), "test", quietMillis = 200).use { client ->
                val found = async(Dispatchers.Default) { runCatching { client.run("forever").onEach { cable.cut(doorStays) }.toList() } }
                val result = withTimeoutOrNull(3_000) { found.await() }
                if (doorStays) assertNull(result)
                else assertEquals(DrawThingsException.Reason.UNREACHABLE, assertIs<DrawThingsException>(result?.exceptionOrNull()).reason)
                found.cancel()
            }
        }
    }

    @Test fun `a server that quits is out of reach, whatever TLS says`() {
        for (tls in listOf(true, false)) {
            start(serverTls = tls)
            Cable(server!!.port).use { cable ->
                DrawThingsClient(ServerAddress("127.0.0.1", cable.port, tls), "test").use { client ->
                    assertEquals(DrawThingsException.Reason.UNREACHABLE, reason { client.run("forever").onEach { cable.hangUp() }.toList() })
                }
            }
            stop()
        }
    }

    private fun reason(block: suspend () -> Unit) =
        assertFailsWith<DrawThingsException> { runBlocking { block() } }.reason

    @Test fun `explains failures`() {
        fake.secret = "right"
        assertEquals(DrawThingsException.Reason.WRONG_SECRET, reason { start(secret = "wrong").connect() })
        fake.secret = ""
        assertEquals(DrawThingsException.Reason.NO_IMAGE, reason { client!!.run("nothing").toList() })
        stop()
        assertEquals(DrawThingsException.Reason.TLS_MISMATCH, reason { start(serverTls = false, clientTls = true).connect() })
        stop()
        assertEquals(DrawThingsException.Reason.TLS_MISMATCH, reason { start(serverTls = true, clientTls = false).connect() })
        val port = server!!.port
        stop()
        assertEquals(DrawThingsException.Reason.UNREACHABLE, reason {
            DrawThingsClient(ServerAddress("127.0.0.1", port), "test").use { it.connect() }
        })
    }

    private inner class FakeDrawThings : ImageGenerationServiceGrpc.ImageGenerationServiceImplBase() {
        var secret = ""
        var request: ImageGenerationRequest? = null
        val cancelled = CountDownLatch(1)

        override fun echo(request: EchoRequest, observer: StreamObserver<EchoReply>) {
            val reply = EchoReply.newBuilder()
            if (request.sharedSecret != secret) reply.sharedSecretMissing = true
            else reply.setMessage("HELLO").addFiles("a.ckpt").setOverride(
                MetadataOverride.newBuilder()
                    .setModels(ByteString.copyFromUtf8("""[{"name":"Zeta","file":"z.ckpt","version":"v1","default_scale":8},{"name":"Alpha","file":"a.ckpt","version":"sdxl_base_v0.9","default_scale":16,"modifier":"kontext","mmdit":{"x":1}}]"""))
                    .setLoras(ByteString.copyFromUtf8("""[{"name":"L","file":"l.ckpt","version":"v1","prefix":"ink style ","modifier":"editing","weight":{"value":0.8,"lower_bound":-1,"upper_bound":2}}]""")),
            )
            observer.onNext(reply.build())
            observer.onCompleted()
        }

        override fun generateImage(request: ImageGenerationRequest, observer: StreamObserver<ImageGenerationResponse>) {
            this.request = request
            (observer as ServerCallStreamObserver).setOnCancelHandler { cancelled.countDown() }
            for (step in 1..2) observer.onNext(
                ImageGenerationResponse.newBuilder().setCurrentSignpost(
                    ImageGenerationSignpostProto.newBuilder()
                        .setSampling(ImageGenerationSignpostProto.Sampling.newBuilder().setStep(step)),
                ).build(),
            )
            if (request.prompt == "forever") return
            if (request.prompt != "nothing") {
                val data = resource("image_fpzip.bin").readBytes()
                observer.onNext(ImageGenerationResponse.newBuilder().setDownloadSize(data.size.toLong()).build())
                data.asList().chunked(10_000).let { chunks ->
                    chunks.forEachIndexed { i, chunk ->
                        observer.onNext(
                            ImageGenerationResponse.newBuilder()
                                .addGeneratedImages(ByteString.copyFrom(chunk.toByteArray()))
                                .setScaleFactor(1)
                                .setChunkState(if (i == chunks.lastIndex) ChunkState.LAST_CHUNK else ChunkState.MORE_CHUNKS)
                                .build(),
                        )
                    }
                }
            }
            observer.onNext(ImageGenerationResponse.newBuilder().setScaleFactor(1).build())
            observer.onCompleted()
        }
    }
}
