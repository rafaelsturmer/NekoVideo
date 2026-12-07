package com.nkls.nekovideo.components.helpers.casting

import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import kotlin.concurrent.thread

class ChromecastSessionTest {

    @Test
    fun connectsLaunchesDefaultMediaReceiverLoadsAndControlsPlayback() = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val receivedMessages = CopyOnWriteArrayList<Pair<String, String>>()
        val mediaStatusLatch = CountDownLatch(1)
        val serverDone = CountDownLatch(1)

        val serverThread = thread {
            try {
                server.accept().use { client ->
                    val input = client.getInputStream()
                    val output = client.getOutputStream()

                    while (true) {
                        val msg = CastChannelCodec.readFrame(input) ?: break
                        val payload = msg.payloadUtf8 ?: continue
                        receivedMessages.add(msg.namespace to payload)

                        val json = JsonParser.parseString(payload).asJsonObject
                        val type = json.get("type")?.asString

                        when (msg.namespace) {
                            "urn:x-cast:com.google.cast.receiver" -> if (type == "LAUNCH") {
                                val reqId = json.get("requestId").asInt
                                val response = """
                                    {
                                      "requestId": $reqId,
                                      "type": "RECEIVER_STATUS",
                                      "status": {
                                        "applications": [
                                          {
                                            "appId": "CC1AD845",
                                            "sessionId": "session-123",
                                            "transportId": "web-42"
                                          }
                                        ]
                                      }
                                    }
                                """.trimIndent()
                                CastChannelCodec.writeFrame(
                                    output,
                                    CastChannelCodec.CastMessage(
                                        sourceId = "receiver-0",
                                        destinationId = "sender-0",
                                        namespace = "urn:x-cast:com.google.cast.receiver",
                                        payloadUtf8 = response
                                    )
                                )
                            }
                            "urn:x-cast:com.google.cast.media" -> if (type == "LOAD") {
                                val reqId = json.get("requestId").asInt
                                val response = """
                                    {
                                      "requestId": $reqId,
                                      "type": "MEDIA_STATUS",
                                      "status": [
                                        {
                                          "mediaSessionId": 77,
                                          "playerState": "PLAYING",
                                          "currentTime": 12.5,
                                          "media": {
                                            "duration": 120.0
                                          }
                                        }
                                      ]
                                    }
                                """.trimIndent()
                                CastChannelCodec.writeFrame(
                                    output,
                                    CastChannelCodec.CastMessage(
                                        sourceId = "web-42",
                                        destinationId = "sender-0",
                                        namespace = "urn:x-cast:com.google.cast.media",
                                        payloadUtf8 = response
                                    )
                                )
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Socket closed at end of test.
            } finally {
                serverDone.countDown()
            }
        }

        val session = ChromecastSession(
            host = "127.0.0.1",
            port = server.localPort,
            socketFactoryProvider = { SocketFactory.getDefault() }
        )
        var lastStatus: ChromecastSession.MediaStatus? = null
        session.onMediaStatus = { status ->
            lastStatus = status
            mediaStatusLatch.countDown()
        }

        try {
            assertTrue(session.connect())
            assertTrue(
                session.load(
                    url = "http://127.0.0.1:8080/video/test.mp4",
                    contentType = "video/mp4",
                    title = "Test Video",
                    startPositionMs = 12_500L
                )
            )
            assertTrue(mediaStatusLatch.await(5, TimeUnit.SECONDS))
            assertEquals(77L, lastStatus?.mediaSessionId)
            assertEquals("PLAYING", lastStatus?.playerState)
            assertEquals(12_500L, lastStatus?.positionMs)
            assertEquals(120_000L, lastStatus?.durationMs)

            assertTrue(session.pause())
            assertTrue(session.seek(45_000L))
            assertTrue(session.play())
        } finally {
            session.close()
            server.close()
            serverDone.await(2, TimeUnit.SECONDS)
            serverThread.join(1000)
        }
    }
}
