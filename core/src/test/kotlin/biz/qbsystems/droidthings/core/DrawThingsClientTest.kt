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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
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
                    .setLoras(ByteString.copyFromUtf8("""[{"name":"L","file":"l.ckpt","version":"v1","modifier":"editing","weight":{"value":0.8,"lower_bound":-1,"upper_bound":2}}]""")),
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
