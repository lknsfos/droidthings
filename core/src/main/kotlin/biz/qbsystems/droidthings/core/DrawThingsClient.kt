package biz.qbsystems.droidthings.core

import biz.qbsystems.droidthings.proto.ChunkState
import biz.qbsystems.droidthings.proto.DeviceType
import biz.qbsystems.droidthings.proto.EchoReply
import biz.qbsystems.droidthings.proto.EchoRequest
import biz.qbsystems.droidthings.proto.FileChunk
import biz.qbsystems.droidthings.proto.FileListRequest
import biz.qbsystems.droidthings.proto.FileUploadRequest
import biz.qbsystems.droidthings.proto.ImageGenerationRequest
import biz.qbsystems.droidthings.proto.ImageGenerationResponse
import biz.qbsystems.droidthings.proto.ImageGenerationServiceGrpc
import biz.qbsystems.droidthings.proto.ImageGenerationSignpostProto.SignpostCase
import biz.qbsystems.droidthings.proto.InitUploadRequest
import biz.qbsystems.droidthings.proto.MetadataOverride
import biz.qbsystems.droidthings.proto.UploadResponse
import com.google.protobuf.ByteString
import io.grpc.Attributes
import io.grpc.CallOptions
import io.grpc.ClientInterceptor
import io.grpc.ClientStreamTracer
import io.grpc.ManagedChannel
import io.grpc.Metadata
import io.grpc.MethodDescriptor
import io.grpc.Channel as ClientChannel
import io.grpc.Status
import io.grpc.StatusRuntimeException
import io.grpc.okhttp.OkHttpChannelBuilder
import io.grpc.stub.ClientCallStreamObserver
import io.grpc.stub.ClientResponseObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

@Serializable
data class ServerAddress(
    val host: String = "",
    val port: Int = DEFAULT_PORT,
    val tls: Boolean = true,
    val secret: String = "",
) {
    companion object {
        const val DEFAULT_PORT = 7859
    }
}

data class ServerInfo(val catalog: Catalog, val modelBrowsing: Boolean)

enum class ClientDevice { PHONE, COMPUTER }

enum class Stage { STARTING, ENCODING_TEXT, SAMPLING, DECODING, UPSCALING, DOWNLOADING }

sealed interface GenerationEvent {
    class Progress(val stage: Stage, val step: Int, val preview: PixelImage?) : GenerationEvent
    class Finished(val images: List<PixelImage>) : GenerationEvent
}

class DrawThingsException(val reason: Reason, detail: String? = null, cause: Throwable? = null) :
    Exception(detail ?: reason.name, cause) {
    enum class Reason { UNREACHABLE, TLS_MISMATCH, WRONG_SECRET, NO_IMAGE, SERVER_ERROR }
}

/** Talks to the API server inside the Draw Things app, or to gRPCServerCLI. */
class DrawThingsClient(
    private val address: ServerAddress, private val clientName: String, private val device: ClientDevice = ClientDevice.PHONE,
    /** After this long without news of a generation, the client checks that the server is still there. */
    private val quietMillis: Long = 8_000,
) : Closeable {
    /** Set once both sides understood each other. A later error is then a lost connection, not a wrong TLS switch. */
    @Volatile private var connected = false

    private val noteWhenConnected = object : ClientStreamTracer.Factory() {
        override fun newClientStreamTracer(info: ClientStreamTracer.StreamInfo, headers: Metadata) = object : ClientStreamTracer() {
            override fun streamCreated(transport: Attributes, headers: Metadata) {
                connected = true
            }
        }
    }

    private val connection: ManagedChannel = OkHttpChannelBuilder
        .forAddress(address.host, address.port)
        .maxInboundMessageSize(MAX_MESSAGE)
        // Finds connections that only one side still knows about. The server hangs up on clients that ping
        // more often than every 5 minutes, so [watch] looks after the rest.
        .keepAliveTime(6, TimeUnit.MINUTES)
        .keepAliveTimeout(20, TimeUnit.SECONDS)
        .intercept(object : ClientInterceptor {
            override fun <A, B> interceptCall(method: MethodDescriptor<A, B>, options: CallOptions, next: ClientChannel) =
                next.newCall(method, options.withStreamTracerFactory(noteWhenConnected))
        })
        .apply {
            if (address.tls) {
                sslSocketFactory(DrawThingsTls.socketFactory)
                // Every Draw Things install presents the same "localhost" certificate, so the
                // name can't be checked. The issuer still is.
                hostnameVerifier { _, _ -> true }
            } else {
                usePlaintext()
            }
        }
        .build()

    suspend fun connect(): ServerInfo {
        val request = EchoRequest.newBuilder().setName(clientName)
        if (address.secret.isNotEmpty()) request.sharedSecret = address.secret
        val reply: EchoReply = try {
            runInterruptible(Dispatchers.IO) {
                ImageGenerationServiceGrpc.newBlockingStub(connection)
                    .withDeadlineAfter(CONNECT_SECONDS, TimeUnit.SECONDS)
                    .echo(request.build())
            }
        } catch (e: StatusRuntimeException) {
            throw translate(e)
        }
        if (reply.sharedSecretMissing) throw DrawThingsException(DrawThingsException.Reason.WRONG_SECRET)
        val override = reply.override
        return ServerInfo(
            catalog = Catalog.parse(override.models.toByteArray(), override.loras.toByteArray(), reply.filesList),
            modelBrowsing = reply.hasOverride(),
        )
    }

    /**
     * Runs one generation. Cancelling the collector cancels it on the server too.
     * The [source] and the [mask] must have the width and height of the [config], or Draw Things stops working.
     * With a mask, only the painted part of the source is drawn anew.
     * The [specifications] describe LoRAs that the Mac has as a file but does not know.
     */
    fun generate(
        config: GenerationConfig, seed: Long, prompt: String, negativePrompt: String, modelVersion: String?,
        source: PixelImage? = null, strength: Float = 1f, mask: Mask? = null, specifications: List<JsonObject> = emptyList(),
    ): Flow<GenerationEvent> = flow {
        require(source == null || (source.width == config.width && source.height == config.height)) {
            "The source image has the wrong size"
        }
        require(mask == null || (source != null && mask.width == config.width && mask.height == config.height)) {
            "The painted area has the wrong size"
        }
        val images = mutableListOf<PixelImage>()
        var partial = ByteString.EMPTY
        responses(config, seed, prompt, negativePrompt, source, strength, mask, specifications).collect { response ->
            for (data in response.generatedImagesList) partial = partial.concat(data)
            if (response.generatedImagesCount > 0) {
                if (response.chunkState == ChunkState.LAST_CHUNK) {
                    // Unchunked replies may carry several complete images at once.
                    if (response.generatedImagesCount > 1) {
                        response.generatedImagesList.mapTo(images) { decode(it) }
                    } else {
                        images += decode(partial)
                    }
                    partial = ByteString.EMPTY
                }
            } else if (response.hasDownloadSize()) {
                emit(GenerationEvent.Progress(Stage.DOWNLOADING, 0, null))
            } else if (response.hasCurrentSignpost()) {
                emit(progress(response, modelVersion))
            }
        }
        if (images.isEmpty()) throw DrawThingsException(DrawThingsException.Reason.NO_IMAGE)
        emit(GenerationEvent.Finished(images))
    }.flowOn(Dispatchers.Default)

    private fun decode(data: ByteString) = try {
        Tensor.decodeImage(data.toByteArray())
    } catch (e: IllegalArgumentException) {
        throw DrawThingsException(DrawThingsException.Reason.SERVER_ERROR, "Could not read the image: ${e.message}", e)
    }

    private fun progress(response: ImageGenerationResponse, version: String?): GenerationEvent.Progress {
        val signpost = response.currentSignpost
        val (stage, step) = when (signpost.signpostCase) {
            SignpostCase.SAMPLING -> Stage.SAMPLING to signpost.sampling.step
            SignpostCase.SECONDPASSSAMPLING -> Stage.SAMPLING to signpost.secondPassSampling.step
            SignpostCase.TEXTENCODED, SignpostCase.IMAGEENCODED -> Stage.SAMPLING to 0
            SignpostCase.IMAGEDECODED, SignpostCase.SECONDPASSIMAGEDECODED -> Stage.DECODING to 0
            SignpostCase.FACERESTORED, SignpostCase.IMAGEUPSCALED -> Stage.UPSCALING to 0
            else -> Stage.ENCODING_TEXT to 0
        }
        // A preview is a nicety, so an unknown latent format must not fail the generation.
        val preview = if (response.hasPreviewImage()) runCatching {
            LatentPreview.render(Tensor.parse(response.previewImage.toByteArray()), version)
        }.getOrNull() else null
        return GenerationEvent.Progress(stage, step, preview)
    }

    private fun responses(
        config: GenerationConfig, seed: Long, prompt: String, negativePrompt: String, source: PixelImage?, strength: Float,
        mask: Mask?, specifications: List<JsonObject>,
    ): Flow<ImageGenerationResponse> = callbackFlow {
        val request = ImageGenerationRequest.newBuilder()
            .setScaleFactor(1)
            .setPrompt(prompt)
            .setNegativePrompt(negativePrompt)
            .setConfiguration(
                ByteString.copyFrom((if (mask == null) config else config.keepingTheRest()).toFlatBuffer(seed, if (source == null) 1f else strength)),
            )
            .setUser(clientName)
            .setDevice(if (device == ClientDevice.PHONE) DeviceType.PHONE else DeviceType.LAPTOP)
            .setChunked(true)
        if (address.secret.isNotEmpty()) request.sharedSecret = address.secret
        if (specifications.isNotEmpty()) {
            request.override = MetadataOverride.newBuilder().setLoras(ByteString.copyFromUtf8(JsonArray(specifications).toString())).build()
        }
        /** Adds the data and returns its hash, by which the request refers to it. */
        fun attach(data: ByteArray): ByteString {
            request.addContents(ByteString.copyFrom(data))
            return ByteString.copyFrom(MessageDigest.getInstance("SHA-256").digest(data))
        }
        if (source != null) request.image = attach(Tensor.encodeImage(source))
        if (mask != null) request.mask = attach(Tensor.encodeMask(mask))

        val lastNews = AtomicLong(System.nanoTime())
        var call: ClientCallStreamObserver<ImageGenerationRequest>? = null
        ImageGenerationServiceGrpc.newStub(connection).generateImage(
            request.build(),
            object : ClientResponseObserver<ImageGenerationRequest, ImageGenerationResponse> {
                override fun beforeStart(stream: ClientCallStreamObserver<ImageGenerationRequest>) {
                    call = stream
                }

                override fun onNext(value: ImageGenerationResponse) {
                    lastNews.set(System.nanoTime())
                    trySend(value)
                }

                override fun onError(t: Throwable) {
                    close(translate(t))
                }

                override fun onCompleted() {
                    close()
                }
            },
        )
        // Not a child of this flow, which would otherwise wait for a slow check before it can end.
        val watcher = CoroutineScope(Dispatchers.IO).launch {
            watch(lastNews)
            close(DrawThingsException(DrawThingsException.Reason.UNREACHABLE))
        }
        awaitClose {
            watcher.cancel()
            call?.cancel("Cancelled", null)
        }
    }.buffer(Channel.UNLIMITED)

    /** Whether the server has a file of this name. */
    suspend fun has(file: String): Boolean = try {
        val request = FileListRequest.newBuilder().addFiles(file)
        if (address.secret.isNotEmpty()) request.sharedSecret = address.secret
        val reply = runInterruptible(Dispatchers.IO) {
            ImageGenerationServiceGrpc.newBlockingStub(connection).withDeadlineAfter(CONNECT_SECONDS, TimeUnit.SECONDS).filesExist(request.build())
        }
        reply.existencesList.firstOrNull() ?: false
    } catch (e: StatusRuntimeException) {
        // Cancelling interrupts the call, which then fails.
        currentCoroutineContext().ensureActive()
        throw translate(e)
    }

    /**
     * Puts a file into the models folder of the server, which replaces one of the same name. The server compares
     * the [sha256] before it takes the file over. Cancelling removes what has arrived so far.
     * [onProgress] gets the bytes that have arrived.
     */
    suspend fun upload(file: String, size: Long, sha256: ByteArray, data: InputStream, onProgress: (Long) -> Unit) = coroutineScope {
        val lastNews = AtomicLong(System.nanoTime())
        val replies = Channel<UploadResponse>(Channel.UNLIMITED)
        var call: ClientCallStreamObserver<FileUploadRequest>? = null
        val requests = ImageGenerationServiceGrpc.newStub(connection).uploadFile(
            object : ClientResponseObserver<FileUploadRequest, UploadResponse> {
                override fun beforeStart(stream: ClientCallStreamObserver<FileUploadRequest>) {
                    call = stream
                }

                override fun onNext(value: UploadResponse) {
                    lastNews.set(System.nanoTime())
                    replies.trySend(value)
                }

                override fun onError(t: Throwable) {
                    replies.close(translate(t))
                }

                override fun onCompleted() {
                    replies.close()
                }
            },
        )
        val watcher = CoroutineScope(Dispatchers.IO).launch {
            watch(lastNews)
            replies.close(DrawThingsException(DrawThingsException.Reason.UNREACHABLE))
        }
        fun request() = FileUploadRequest.newBuilder().apply { if (address.secret.isNotEmpty()) sharedSecret = address.secret }
        suspend fun reply() {
            val reply = replies.receiveCatching()
            reply.exceptionOrNull()?.let { throw it }
            val value = reply.getOrNull() ?: throw DrawThingsException(DrawThingsException.Reason.SERVER_ERROR, "The upload ended early")
            if (!value.chunkUploadSuccess) throw DrawThingsException(DrawThingsException.Reason.SERVER_ERROR, value.message)
            onProgress(value.receivedOffset)
        }
        try {
            requests.onNext(
                request().setInitRequest(
                    InitUploadRequest.newBuilder().setFilename(file).setSha256(ByteString.copyFrom(sha256)).setTotalSize(size),
                ).build(),
            )
            reply()
            var sent = 0L
            var unanswered = 0
            while (sent < size) {
                val chunk = runInterruptible(Dispatchers.IO) { data.chunk(minOf(CHUNK.toLong(), size - sent).toInt()) }
                requests.onNext(request().setChunk(FileChunk.newBuilder().setContent(chunk).setFilename(file).setOffset(sent)).build())
                sent += chunk.size()
                // The answers keep a fast download from piling up in memory.
                if (++unanswered >= CHUNKS_AHEAD) {
                    reply()
                    unanswered--
                }
            }
            repeat(unanswered) { reply() }
            requests.onCompleted()
            // Now the server reads the whole file again to compare it, and only then ends the call.
            for (more in replies) Unit
        } catch (e: IllegalStateException) {
            // The call broke between two chunks. The reason is on its way.
            currentCoroutineContext().ensureActive()
            throw replies.toErrorOr(e)
        } finally {
            watcher.cancel()
            call?.cancel("Ended", null)
        }
    }

    private suspend fun Channel<UploadResponse>.toErrorOr(fallback: Throwable): Throwable = try {
        for (more in this) Unit
        fallback
    } catch (e: DrawThingsException) {
        e
    }

    private fun InputStream.chunk(size: Int): ByteString {
        val bytes = ByteArray(size)
        var filled = 0
        while (filled < size) {
            val count = read(bytes, filled, size - filled)
            if (count < 0) throw EOFException("The file ended early")
            filled += count
        }
        return ByteString.copyFrom(bytes)
    }

    /**
     * Returns once the server is gone. When a network disappears, the connection does not notice for many
     * minutes. Silence alone means nothing, because one step can take long, so this knocks on the port.
     * The system answers that by itself, however busy Draw Things is.
     */
    private suspend fun watch(lastNews: AtomicLong) {
        var missed = 0
        while (missed < MAX_MISSED) {
            delay(quietMillis / 2)
            val quiet = System.nanoTime() - lastNews.get() >= TimeUnit.MILLISECONDS.toNanos(quietMillis)
            missed = if (!quiet || answers()) 0 else missed + 1
        }
    }

    private fun answers() = try {
        Socket().use { it.connect(InetSocketAddress(address.host, address.port), KNOCK_MILLIS) }
        true
    } catch (_: IOException) {
        false
    }

    private fun translate(error: Throwable): Throwable {
        if (error is CancellationException) return error
        val status = Status.fromThrowable(error)
        val causes = generateSequence(error) { it.cause }.take(10).toList()
        val text = causes.joinToString(" ") { it.message.orEmpty() }
        val reason = when {
            // Android reports a network that went away as an SSLException too.
            connected && (status.code == Status.Code.UNAVAILABLE || causes.any { it is IOException }) ->
                DrawThingsException.Reason.UNREACHABLE
            causes.any { it is javax.net.ssl.SSLException } -> DrawThingsException.Reason.TLS_MISMATCH
            // Speaking plaintext to a TLS port ends the HTTP/2 connection before any reply.
            !address.tls && status.code == Status.Code.UNAVAILABLE && causes.none { it is java.net.ConnectException } &&
                (text.contains("End of stream") || text.contains("reset", ignoreCase = true)) ->
                DrawThingsException.Reason.TLS_MISMATCH
            status.code == Status.Code.UNAVAILABLE || status.code == Status.Code.DEADLINE_EXCEEDED ->
                DrawThingsException.Reason.UNREACHABLE
            text.contains("sharedSecret") -> DrawThingsException.Reason.WRONG_SECRET
            else -> DrawThingsException.Reason.SERVER_ERROR
        }
        return DrawThingsException(reason, status.description, error)
    }

    override fun close() {
        connection.shutdownNow()
    }

    private companion object {
        const val MAX_MESSAGE = 256 * 1024 * 1024
        const val CONNECT_SECONDS = 10L
        const val KNOCK_MILLIS = 4_000
        const val MAX_MISSED = 3
        const val CHUNK = 1024 * 1024
        const val CHUNKS_AHEAD = 4
    }
}
