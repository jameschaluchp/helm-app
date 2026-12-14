package com.helm.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class TeleopClient(
    private val onState: (JSONObject) -> Unit,
    private val onConnectionChanged: (Boolean, String?) -> Unit,
    private val onRttMs: (Int) -> Unit,
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(5, TimeUnit.SECONDS)
        .build()

    private val wsRef = AtomicReference<WebSocket?>(null)
    private val seq = AtomicInteger(0)

    suspend fun connectLoop(baseUrl: String, token: String) {
        val wsUrl = EndpointValidator.toWebSocketUrl(baseUrl)
        while (currentCoroutineContext().isActive) {
            val closed = CompletableDeferred<Unit>()
            val reqBuilder = Request.Builder().url(wsUrl)
            if (token.isNotBlank()) reqBuilder.header("Authorization", "Bearer $token")
            val ws = client.newWebSocket(reqBuilder.build(), object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    onConnectionChanged(true, null)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    runCatching {
                        val obj = JSONObject(text)
                        when (obj.optString("type")) {
                            "state" -> onState(obj)
                            "pong" -> {
                                val sent = obj.optLong("ts_ms", 0L)
                                if (sent > 0L) onRttMs((System.currentTimeMillis() - sent).coerceAtLeast(0L).toInt())
                            }
                        }
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    wsRef.compareAndSet(webSocket, null)
                    onConnectionChanged(false, "Reconnecting...")
                    closed.complete(Unit)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    wsRef.compareAndSet(webSocket, null)
                    val msg = if (response?.code == 401) "Access denied — check token" else "Reconnecting..."
                    onConnectionChanged(false, msg)
                    closed.complete(Unit)
                }
            })
            wsRef.set(ws)
            try {
                closed.await()
            } catch (cancel: CancellationException) {
                wsRef.compareAndSet(ws, null)
                ws.close(1000, "Operator disconnect")
                throw cancel
            }
            delay(2000)
        }
    }

    fun sendPing() = sendJson(JSONObject().put("type", "ping").put("ts_ms", System.currentTimeMillis()))

    fun sendCmd(linearMps: Float, angularRps: Float, hold: Boolean, brake: Boolean) {
        sendJson(
            JSONObject()
                .put("type", "cmd")
                .put("seq", seq.incrementAndGet())
                .put("ts_ms", System.currentTimeMillis())
                .put("linear_mps", linearMps.toDouble())
                .put("angular_rps", angularRps.toDouble())
                .put("hold", hold)
                .put("brake", brake)
        )
    }

    private fun sendJson(obj: JSONObject) {
        wsRef.get()?.send(obj.toString())
    }

    fun disconnect() {
        wsRef.getAndSet(null)?.close(1000, "Operator disconnect")
    }

    suspend fun pollLocationLoop(baseUrl: String, token: String, onLocation: (VehicleLocation?) -> Unit) {
        val url = "${baseUrl.trim().trimEnd('/')}/api/location"
        while (currentCoroutineContext().isActive) {
            try {
                val reqBuilder = Request.Builder().url(url).header("Cache-Control", "no-store")
                if (token.isNotBlank()) reqBuilder.header("Authorization", "Bearer $token")
                client.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.code == 200) onLocation(WireParsers.parseLocation(resp.body?.string().orEmpty()))
                    else if (resp.code == 503) onLocation(null)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // Retry on next poll interval
            }
            delay(500)
        }
    }
}
