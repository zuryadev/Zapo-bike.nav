package com.bikenav.app.data

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Build
import com.google.gson.Gson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.Executors

class BtClient(private val context: Context) {
    private val gson = Gson()
    private val sppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val io = Executors.newSingleThreadExecutor()

    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var out: OutputStream? = null
    @Volatile private var wantConnect = false
    @Volatile private var target: String = "HC-05"
    @Volatile private var connecting = false

    private val _status = MutableStateFlow(LinkStatus.DISCONNECTED)
    val status: StateFlow<LinkStatus> = _status
    private val _lastMessage = MutableStateFlow("")
    val lastMessage: StateFlow<String> = _lastMessage

    @Volatile private var lastMode: String = "dir"
    @Volatile private var lastMapSig: String = ""

    fun connect(nameOrMac: String) {
        target = nameOrMac.ifBlank { "HC-05" }.trim()
        wantConnect = true
        if (connecting || _status.value == LinkStatus.CONNECTED) return
        openAsync()
    }

    private fun adapter(): BluetoothAdapter? {
        val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return mgr?.adapter ?: BluetoothAdapter.getDefaultAdapter()
    }

    @SuppressLint("MissingPermission")
    private fun findDevice(nameOrMac: String): BluetoothDevice? {
        val ad = adapter() ?: return null
        val bonded = try { ad.bondedDevices ?: emptySet() } catch (_: Exception) { emptySet() }
        val needle = nameOrMac.trim()
        bonded.firstOrNull { it.address.equals(needle, true) }?.let { return it }
        bonded.firstOrNull { (it.name ?: "").equals(needle, true) }?.let { return it }
        bonded.firstOrNull { (it.name ?: "").contains(needle, true) }?.let { return it }
        return null
    }

    @SuppressLint("MissingPermission")
    private fun openAsync() {
        io.execute {
            if (connecting) return@execute
            connecting = true
            try {
                while (wantConnect && _status.value != LinkStatus.CONNECTED) {
                    _status.value = LinkStatus.CONNECTING
                    try {
                        closeSocket()
                        val ad = adapter()
                        if (ad == null || !ad.isEnabled) throw IllegalStateException("Bluetooth off")
                        val dev = findDevice(target) ?: throw IllegalStateException("Pair $target first")
                        try { ad.cancelDiscovery() } catch (_: Exception) {}
                        val s = try {
                            dev.createRfcommSocketToServiceRecord(sppUuid)
                        } catch (_: Exception) {
                            // fallback for some HC-05 modules
                            dev.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType).invoke(dev, 1) as BluetoothSocket
                        }
                        s.connect()
                        socket = s
                        out = s.outputStream
                        _status.value = LinkStatus.CONNECTED
                        sendRaw(gson.toJson(mapOf("view" to lastMode)))
                        startReader(s)
                        break
                    } catch (e: Exception) {
                        closeSocket()
                        _status.value = LinkStatus.ERROR
                        _lastMessage.value = e.message ?: "BT error"
                        if (!wantConnect) break
                        try { Thread.sleep(2000) } catch (_: InterruptedException) { break }
                    }
                }
            } finally {
                connecting = false
            }
        }
    }

    private fun startReader(s: BluetoothSocket) {
        Thread {
            try {
                val input = s.inputStream
                val buf = ByteArray(1024)
                val sb = StringBuilder()
                while (wantConnect && _status.value == LinkStatus.CONNECTED) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    for (i in 0 until n) {
                        val c = buf[i].toInt().toChar()
                        if (c == '\n' || c == '\r') {
                            if (sb.isNotEmpty()) { _lastMessage.value = sb.toString(); sb.setLength(0) }
                        } else if (sb.length < 1024) sb.append(c)
                    }
                }
            } catch (_: Exception) {
            } finally {
                if (wantConnect && _status.value == LinkStatus.CONNECTED) {
                    closeSocket()
                    _status.value = LinkStatus.ERROR
                    scheduleReconnect()
                }
            }
        }.apply { isDaemon = true; name = "bt-reader" }.start()
    }

    private fun scheduleReconnect() {
        Thread {
            try { Thread.sleep(2000) } catch (_: InterruptedException) {}
            if (wantConnect && _status.value != LinkStatus.CONNECTED) openAsync()
        }.apply { isDaemon = true }.start()
    }

    fun sendMode(mode: String) {
        lastMode = mode
        sendRaw(gson.toJson(mapOf("view" to mode)))
    }

    fun sendMapPoints(points: List<Int>) {
        val sig = points.joinToString(",")
        if (sig == lastMapSig) return
        lastMapSig = sig
        sendRaw(gson.toJson(mapOf("type" to "map", "pts" to points)))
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
        return sendRaw(gson.toJson(payload))
    }

    @Synchronized
    private fun sendRaw(json: String): Boolean {
        val o = out ?: return false
        return try {
            o.write((json + "\n").toByteArray(Charsets.UTF_8))
            o.flush()
            true
        } catch (_: Exception) {
            closeSocket()
            _status.value = LinkStatus.ERROR
            if (wantConnect) scheduleReconnect()
            false
        }
    }

    @Synchronized
    private fun closeSocket() {
        try { out?.close() } catch (_: Exception) {}
        try { socket?.close() } catch (_: Exception) {}
        out = null
        socket = null
    }

    fun disconnect() {
        wantConnect = false
        closeSocket()
        _status.value = LinkStatus.DISCONNECTED
    }

    companion object {
        fun bondedNames(context: Context): List<String> {
            return try {
                val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                val ad = mgr?.adapter ?: BluetoothAdapter.getDefaultAdapter() ?: return emptyList()
                ad.bondedDevices?.mapNotNull { d -> d.name ?: d.address }?.sorted() ?: emptyList()
            } catch (_: Exception) { emptyList() }
        }
    }
}
