package com.bikenav.app.data

import com.google.gson.Gson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

class WsClient {
    private val gson = Gson()
    private val client = OkHttpClient.Builder()
        .pingInterval(5, TimeUnit.SECONDS)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private var socket: WebSocket? = null
    @Volatile private var wantConnect = false
    @Volatile private var host: String = "192.168.4.1"

    private val _status = MutableStateFlow(LinkStatus.DISCONNECTED)
    val status: StateFlow<LinkStatus> = _status

    private val _lastMessage = MutableStateFlow("")
    val lastMessage: StateFlow<String> = _lastMessage

    fun connect(host: String) {
        this.host = host.ifBlank { "192.168.4.1" }
        wantConnect = true
        open()
    }

    private fun open() {
        if (!wantConnect) return
        _status.value = LinkStatus.CONNECTING
        val clean = host.removePrefix("http://").removePrefix("https://").removePrefix("ws://").trim().trimEnd('/')
        val url = if (clean.contains(":")) "ws://$clean/ws" else "ws://$clean:81/ws"
        val req = Request.Builder().url(url).build()
        socket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                _status.value = LinkStatus.CONNECTED
                webSocket.send(gson.toJson(mapOf("view" to lastMode)))
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                _lastMessage.value = text
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _status.value = LinkStatus.DISCONNECTED
                if (wantConnect) scheduleReconnect()
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _status.value = LinkStatus.ERROR
                if (wantConnect) scheduleReconnect()
            }
        })
    }

    private fun scheduleReconnect() {
        Thread {
            try { Thread.sleep(2000) } catch (_: InterruptedException) {}
            if (wantConnect && _status.value != LinkStatus.CONNECTED) {
                socket?.cancel()
                open()
            }
        }.start()
    }

    @Volatile private var lastMode: String = "dir"
    @Volatile private var lastMapSig: String = ""

    fun sendMode(mode: String) {
        lastMode = mode
        socket?.send(gson.toJson(mapOf("view" to mode)))
    }

    fun sendMapPoints(points: List<Int>) {
        val sig = points.joinToString(",")
        if (sig == lastMapSig) return
        lastMapSig = sig
        socket?.send(gson.toJson(mapOf("type" to "map", "pts" to points)))
    }

    fun send(state: NavState): Boolean {
        val payload = DisplayPayload(
            lat = state.lat,
            lon = state.lon,
            spdKmh = state.speedKmh.toInt(),
            hdg = state.headingDeg.toInt(),
            distM = state.distanceM.toInt(),
            distNextM = state.distNextM.toInt(),
            arrowDeg = state.arrowDeg.toInt(),
            hasDest = if (state.destination != null) 1 else 0,
            fix = if (state.hasFix) 1 else 0,
            turn = state.turn,
            instr = state.instruction.take(42),
            road = state.road.take(20),
            ts = System.currentTimeMillis()
        )
        val ok = socket?.send(gson.toJson(payload)) == true
        return ok
    }

    fun disconnect() {
        wantConnect = false
        socket?.close(1000, "bye")
        socket = null
        _status.value = LinkStatus.DISCONNECTED
    }
}
