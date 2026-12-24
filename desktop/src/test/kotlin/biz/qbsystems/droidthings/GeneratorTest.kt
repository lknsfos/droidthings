package biz.qbsystems.droidthings

import biz.qbsystems.droidthings.core.GenerationConfig
import biz.qbsystems.droidthings.core.ServerAddress
import biz.qbsystems.droidthings.proto.EchoReply
import biz.qbsystems.droidthings.proto.EchoRequest
import biz.qbsystems.droidthings.proto.ImageGenerationRequest
import biz.qbsystems.droidthings.proto.ImageGenerationResponse
import biz.qbsystems.droidthings.proto.ImageGenerationServiceGrpc
import io.grpc.InsecureServerCredentials
import io.grpc.Server
import io.grpc.okhttp.OkHttpServerBuilder
import io.grpc.stub.StreamObserver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class GeneratorTest {
    /** The prompts that arrived. The Mac never finishes them. */
    private val asked = LinkedBlockingQueue<String>()

    private val mac = object : ImageGenerationServiceGrpc.ImageGenerationServiceImplBase() {
        override fun echo(request: EchoRequest, reply: StreamObserver<EchoReply>) {
            reply.onNext(EchoReply.getDefaultInstance())
            reply.onCompleted()
        }

        override fun generateImage(request: ImageGenerationRequest, reply: StreamObserver<ImageGenerationResponse>) {
            asked += request.prompt
        }
    }

    private val folder = Files.createTempDirectory("droidthings").toFile()
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val server: Server = OkHttpServerBuilder.forPort(0, InsecureServerCredentials.create()).addService(mac).build().start()
    private var door: ServerSocket? = null
    private val ends = CopyOnWriteArrayList<Socket>()

    /** Lets the app reach the Mac through a port that can be closed, as when Draw Things quits. */
    private fun open(port: Int = 0): Int {
        val opened = ServerSocket(port).also { door = it }
        thread(isDaemon = true) {
            runCatching {
                while (true) {
                    val near = opened.accept()
                    val far = Socket("127.0.0.1", server.port)
                    ends += listOf(near, far)
                    for ((from, to) in listOf(near to far, far to near)) thread(isDaemon = true) {
                        runCatching { from.getInputStream().copyTo(to.getOutputStream()) }
                    }
                }
            }
        }
        return opened.localPort
    }

    private fun shut() {
        door?.close()
        ends.forEach { it.close() }
    }

    private fun services() =
        Services(DesktopPlatform(), FileStorage(folder.resolve("settings.json")), folder, folder, CoroutineScope(main))

    private suspend fun <T> onMain(block: suspend () -> T): T = withContext(main) { block() }

    private fun nextJob() = assertNotNull(asked.poll(10, TimeUnit.SECONDS))

    @AfterTest fun stop() {
        main.cancel()
        shut()
        server.shutdownNow()
    }

    @Test fun `a job goes on by itself when the Mac is back`() = runBlocking {
        val port = open()
        val app = services()
        onMain {
            app.server.connect(ServerAddress("127.0.0.1", port, tls = false))
            app.generator.add(Draft("a cat", config = GenerationConfig("m.ckpt")), null)
        }
        assertEquals("a cat", nextJob())

        shut()
        withTimeout(15_000) { app.generator.queue.first { it.single().error != null } }
        assertIs<Connection.Failed>(app.server.connection.value)
        assertNull(withTimeout(5_000) { app.generator.running.first { it == null } })

        open(port)
        onMain { app.server.check { false } }
        assertEquals("a cat", nextJob())
        assertNull(app.generator.queue.value.single().error)
    }

    @Test fun `only an interrupted queue goes on after a restart`() = runBlocking {
        val port = open()
        val first = services()
        onMain {
            first.server.connect(ServerAddress("127.0.0.1", port, tls = false))
            first.generator.add(Draft("a cat", config = GenerationConfig("m.ckpt")), null)
        }
        nextJob()

        // The system ended the app without a word, so the next one finds the job.
        val second = services()
        onMain {
            second.generator
            second.server.refresh()
        }
        assertEquals("a cat", nextJob())

        onMain { second.generator.pause() }
        val third = services()
        onMain {
            third.generator
            third.server.refresh()
        }
        assertNull(asked.poll(2, TimeUnit.SECONDS))
    }
}
