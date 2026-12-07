package com.nkls.nekovideo.components.helpers.casting

import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Open-source Cast v2 protocol client for Chromecast / Google TV / Android TV devices.
 *
 * Speaks TLS over TCP (default port 8009) using `CastChannelCodec` protobuf frames
 * and launches the standard Default Media Receiver (`CC1AD845`).
 */
class ChromecastSession(
    private val host: String,
    private val port: Int = DEFAULT_CAST_PORT,
    private val socketFactoryProvider: () -> SocketFactory = { createTrustAllTlsSocketFactory() }
) {
    companion object {
        private const val TAG = "ChromecastSession"
        const val DEFAULT_CAST_PORT = 8009
        const val DEFAULT_MEDIA_RECEIVER_APP_ID = "CC1AD845"

        private const val SENDER_ID = "sender-0"
        private const val RECEIVER_ID = "receiver-0"

        private const val NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        private const val NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        private const val NS_RECEIVER = "urn:x-cast:com.google.cast.receiver"
        private const val NS_MEDIA = "urn:x-cast:com.google.cast.media"

        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val HEARTBEAT_INTERVAL_MS = 5_000L
        private const val HEARTBEAT_TIMEOUT_MS = 16_000L
        private const val LAUNCH_TIMEOUT_MS = 15_000L

        private fun createTrustAllTlsSocketFactory(): SocketFactory {
            val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            })
            val sslContext = SSLContext.getInstance("TLS").apply {
                init(null, trustAll, SecureRandom())
            }
            return sslContext.socketFactory
        }
    }

    data class MediaStatus(
        val mediaSessionId: Long,
        val playerState: String,
        val idleReason: String?,
        val positionMs: Long,
        val durationMs: Long
    )

    var onMediaStatus: ((MediaStatus) -> Unit)? = null
    var onConnectionLost: (() -> Unit)? = null

    private val gson = Gson()
    private val requestIdGen = AtomicInteger(1)
    private val writeMutex = Mutex()
    private val transportMutex = Mutex()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Volatile private var socket: Socket? = null
    @Volatile private var input: InputStream? = null
    @Volatile private var output: OutputStream? = null
    @Volatile private var closed = false

    @Volatile private var transportId: String? = null
    @Volatile private var sessionId: String? = null
    @Volatile private var mediaSessionId: Long? = null
    @Volatile private var lastInboundAtMs = monotonicMs()

    private var transportDeferred: CompletableDeferred<String?>? = null
    private var readerJob: Job? = null
    private var heartbeatJob: Job? = null

    fun connect(): Boolean {
        return try {
            val factory = socketFactoryProvider()
            val sock = factory.createSocket()
            sock.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            (sock as? SSLSocket)?.startHandshake()

            socket = sock
            input = sock.getInputStream()
            output = sock.getOutputStream()
            lastInboundAtMs = monotonicMs()
            closed = false

            sendJsonBlocking(RECEIVER_ID, NS_CONNECTION, mapOf("type" to "CONNECT"))
            startReaderLoop()
            startHeartbeatLoop()
            true
        } catch (e: Exception) {
            logWarn("Failed to connect to Chromecast $host:$port", e)
            closeInternal(notifyLoss = false)
            false
        }
    }

    suspend fun ensureMediaTransport(): String? {
        transportId?.let { return it }
        return transportMutex.withLock {
            transportId?.let { return@withLock it }
            if (closed) return@withLock null

            val deferred = CompletableDeferred<String?>()
            transportDeferred = deferred

            val launched = sendJson(
                RECEIVER_ID,
                NS_RECEIVER,
                mapOf(
                    "type" to "LAUNCH",
                    "appId" to DEFAULT_MEDIA_RECEIVER_APP_ID,
                    "requestId" to requestIdGen.getAndIncrement()
                )
            )
            if (!launched) {
                transportDeferred = null
                return@withLock null
            }

            val resolvedTransport = withTimeoutOrNull(LAUNCH_TIMEOUT_MS) { deferred.await() }
            transportDeferred = null
            if (resolvedTransport != null) {
                sendJson(resolvedTransport, NS_CONNECTION, mapOf("type" to "CONNECT"))
            }
            resolvedTransport
        }
    }

    suspend fun load(
        url: String,
        contentType: String,
        title: String,
        startPositionMs: Long = 0L
    ): Boolean {
        val target = ensureMediaTransport() ?: return false
        mediaSessionId = null
        val payload = mapOf(
            "type" to "LOAD",
            "requestId" to requestIdGen.getAndIncrement(),
            "autoplay" to true,
            "currentTime" to (startPositionMs.coerceAtLeast(0L) / 1000.0),
            "media" to mapOf(
                "contentId" to url,
                "contentType" to contentType,
                "streamType" to "BUFFERED",
                "metadata" to mapOf(
                    "metadataType" to 0,
                    "title" to title
                )
            )
        )
        return sendJson(target, NS_MEDIA, payload)
    }

    suspend fun play(): Boolean {
        val target = transportId ?: return false
        val session = mediaSessionId ?: return false
        return sendJson(
            target,
            NS_MEDIA,
            mapOf(
                "type" to "PLAY",
                "mediaSessionId" to session,
                "requestId" to requestIdGen.getAndIncrement()
            )
        )
    }

    suspend fun pause(): Boolean {
        val target = transportId ?: return false
        val session = mediaSessionId ?: return false
        return sendJson(
            target,
            NS_MEDIA,
            mapOf(
                "type" to "PAUSE",
                "mediaSessionId" to session,
                "requestId" to requestIdGen.getAndIncrement()
            )
        )
    }

    suspend fun seek(positionMs: Long): Boolean {
        val target = transportId ?: return false
        val session = mediaSessionId ?: return false
        return sendJson(
            target,
            NS_MEDIA,
            mapOf(
                "type" to "SEEK",
                "mediaSessionId" to session,
                "currentTime" to (positionMs.coerceAtLeast(0L) / 1000.0),
                "requestId" to requestIdGen.getAndIncrement()
            )
        )
    }

    suspend fun stopMedia(): Boolean {
        val target = transportId ?: return false
        val session = mediaSessionId ?: return false
        return sendJson(
            target,
            NS_MEDIA,
            mapOf(
                "type" to "STOP",
                "mediaSessionId" to session,
                "requestId" to requestIdGen.getAndIncrement()
            )
        )
    }

    suspend fun requestMediaStatus(): Boolean {
        val target = transportId ?: return false
        return sendJson(
            target,
            NS_MEDIA,
            mapOf(
                "type" to "GET_STATUS",
                "requestId" to requestIdGen.getAndIncrement()
            )
        )
    }

    fun stopReceiverAppAndClose() {
        val activeSessionId = sessionId
        val activeTransport = transportId
        scope.launch {
            if (activeSessionId != null) {
                sendJson(
                    RECEIVER_ID,
                    NS_RECEIVER,
                    mapOf(
                        "type" to "STOP",
                        "sessionId" to activeSessionId,
                        "requestId" to requestIdGen.getAndIncrement()
                    )
                )
            }
            if (activeTransport != null) {
                sendJson(activeTransport, NS_CONNECTION, mapOf("type" to "CLOSE"))
            }
            sendJson(RECEIVER_ID, NS_CONNECTION, mapOf("type" to "CLOSE"))
            closeInternal(notifyLoss = false)
        }
    }

    fun close() {
        closeInternal(notifyLoss = false)
    }

    private fun startReaderLoop() {
        readerJob = scope.launch {
            try {
                val stream = input ?: return@launch
                while (isActive && !closed) {
                    val message = CastChannelCodec.readFrame(stream) ?: break
                    lastInboundAtMs = monotonicMs()
                    handleIncomingMessage(message)
                }
            } catch (e: Exception) {
                if (!closed) {
                    logWarn("Cast reader loop ended", e)
                }
            } finally {
                if (!closed) {
                    closeInternal(notifyLoss = true)
                }
            }
        }
    }

    private fun startHeartbeatLoop() {
        heartbeatJob = scope.launch {
            while (isActive && !closed) {
                delay(HEARTBEAT_INTERVAL_MS)
                if (closed) break
                val sent = sendJson(RECEIVER_ID, NS_HEARTBEAT, mapOf("type" to "PING"))
                if (!sent) {
                    closeInternal(notifyLoss = true)
                    break
                }
                if (monotonicMs() - lastInboundAtMs > HEARTBEAT_TIMEOUT_MS) {
                    logWarn("Chromecast heartbeat timeout")
                    closeInternal(notifyLoss = true)
                    break
                }
            }
        }
    }

    private suspend fun handleIncomingMessage(message: CastChannelCodec.CastMessage) {
        val payload = message.payloadUtf8 ?: return
        val json = runCatching { JsonParser.parseString(payload).asJsonObject }.getOrNull() ?: return
        val type = json.get("type")?.asString ?: return

        when (message.namespace) {
            NS_HEARTBEAT -> {
                if (type == "PING") {
                    sendJson(RECEIVER_ID, NS_HEARTBEAT, mapOf("type" to "PONG"))
                }
            }
            NS_RECEIVER -> {
                if (type == "RECEIVER_STATUS") {
                    handleReceiverStatus(json)
                }
            }
            NS_MEDIA -> {
                if (type == "MEDIA_STATUS") {
                    handleMediaStatus(json)
                }
            }
            NS_CONNECTION -> {
                if (type == "CLOSE" && message.sourceId == transportId) {
                    transportId = null
                    sessionId = null
                    mediaSessionId = null
                }
            }
        }
    }

    private fun handleReceiverStatus(json: JsonObject) {
        val status = json.getAsJsonObject("status") ?: return
        val apps = status.getAsJsonArray("applications")
        val mediaApp = apps
            ?.mapNotNull { runCatching { it.asJsonObject }.getOrNull() }
            ?.firstOrNull { it.get("appId")?.asString == DEFAULT_MEDIA_RECEIVER_APP_ID }

        if (mediaApp != null) {
            val newTransportId = mediaApp.get("transportId")?.asString
            val newSessionId = mediaApp.get("sessionId")?.asString
            if (!newTransportId.isNullOrBlank()) {
                transportId = newTransportId
                sessionId = newSessionId
                transportDeferred?.complete(newTransportId)
            }
        } else if (transportId != null) {
            transportId = null
            sessionId = null
            mediaSessionId = null
        }
    }

    private fun handleMediaStatus(json: JsonObject) {
        val statusArray = json.getAsJsonArray("status") ?: return
        if (statusArray.size() == 0) return
        val first = runCatching { statusArray[0].asJsonObject }.getOrNull() ?: return

        val mSessionId = first.get("mediaSessionId")?.asLong ?: mediaSessionId ?: return
        mediaSessionId = mSessionId

        val playerState = first.get("playerState")?.asString ?: "IDLE"
        val idleReason = first.get("idleReason")?.asString
        val currentTimeSec = first.get("currentTime")?.asDouble ?: 0.0
        val durationSec = first.getAsJsonObject("media")?.get("duration")?.asDouble ?: 0.0

        onMediaStatus?.invoke(
            MediaStatus(
                mediaSessionId = mSessionId,
                playerState = playerState,
                idleReason = idleReason,
                positionMs = (currentTimeSec * 1000.0).toLong().coerceAtLeast(0L),
                durationMs = (durationSec * 1000.0).toLong().coerceAtLeast(0L)
            )
        )
    }

    private suspend fun sendJson(
        destinationId: String,
        namespace: String,
        payload: Map<String, Any?>
    ): Boolean = writeMutex.withLock {
        sendJsonBlocking(destinationId, namespace, payload)
    }

    private fun sendJsonBlocking(
        destinationId: String,
        namespace: String,
        payload: Map<String, Any?>
    ): Boolean {
        val out = output ?: return false
        if (closed) return false
        return try {
            val msg = CastChannelCodec.CastMessage(
                sourceId = SENDER_ID,
                destinationId = destinationId,
                namespace = namespace,
                payloadType = CastChannelCodec.PayloadType.STRING,
                payloadUtf8 = gson.toJson(payload)
            )
            CastChannelCodec.writeFrame(out, msg)
            true
        } catch (e: Exception) {
            if (!closed) {
                logWarn("Failed to send Cast message on $namespace", e)
            }
            false
        }
    }

    private fun monotonicMs(): Long = System.nanoTime() / 1_000_000L

    private fun logWarn(message: String, error: Throwable? = null) {
        runCatching {
            if (error != null) Log.w(TAG, message, error) else Log.w(TAG, message)
        }
    }

    private fun closeInternal(notifyLoss: Boolean) {
        if (closed) return
        closed = true
        transportDeferred?.complete(null)
        transportDeferred = null
        readerJob?.cancel()
        heartbeatJob?.cancel()
        runCatching { socket?.close() }
        socket = null
        input = null
        output = null
        scope.cancel()
        if (notifyLoss) {
            onConnectionLost?.invoke()
        }
    }
}
