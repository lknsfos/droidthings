package biz.qbsystems.droidthings

import biz.qbsystems.droidthings.core.ServerAddress
import biz.qbsystems.droidthings.proto.EchoReply
import biz.qbsystems.droidthings.proto.EchoRequest
import biz.qbsystems.droidthings.proto.ImageGenerationServiceGrpc
import biz.qbsystems.droidthings.proto.MetadataOverride
import com.google.protobuf.ByteString
import io.grpc.InsecureServerCredentials
import io.grpc.okhttp.OkHttpServerBuilder
import io.grpc.stub.StreamObserver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ServerRepositoryTest {
    @Volatile private var loras = listOf("Ink")

    private val mac = object : ImageGenerationServiceGrpc.ImageGenerationServiceImplBase() {
        override fun echo(request: EchoRequest, reply: StreamObserver<EchoReply>) {
            val json = loras.joinToString(",", "[", "]") { """{"file":"$it.ckpt","name":"$it"}""" }
            val lists = MetadataOverride.newBuilder().setLoras(ByteString.copyFromUtf8(json))
            reply.onNext(EchoReply.newBuilder().setOverride(lists).build())
            reply.onCompleted()
        }
    }

    @Test fun `a new LoRA shows up without connecting again`() = runBlocking {
        val server = OkHttpServerBuilder.forPort(0, InsecureServerCredentials.create()).addService(mac).build().start()
        val scope = CoroutineScope(Dispatchers.Default)
        try {
            val folder = Files.createTempDirectory("droidthings").toFile()
            val settings = SettingsStore(FileStorage(folder.resolve("settings.json")))
            val repository = ServerRepository(folder.resolve("configs.json"), DesktopPlatform(), settings, scope)
            fun names() = repository.info.value?.catalog?.loras?.map { it.name }

            repository.connect(ServerAddress("127.0.0.1", server.port, tls = false))
            repository.connection.first { it is Connection.Connected }
            assertEquals(listOf("Ink"), names())
            loras = listOf("Ink", "Paper")
            repository.check { false }
            assertEquals(listOf("Ink", "Paper"), names())

            // A Mac that is too busy to answer still counts as connected, and its lists stay.
            server.shutdownNow().awaitTermination()
            repository.check { true }
            assertIs<Connection.Connected>(repository.connection.value)
            repository.check { false }
            assertIs<Connection.Failed>(repository.connection.value)
            assertEquals(listOf("Ink", "Paper"), names())
        } finally {
            scope.cancel()
            server.shutdownNow()
        }
    }
}
