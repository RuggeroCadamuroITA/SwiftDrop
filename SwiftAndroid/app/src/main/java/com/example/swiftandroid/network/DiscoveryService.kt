package com.example.swiftandroid.network

import android.content.Context
import android.net.wifi.WifiManager
import com.example.swiftandroid.viewmodel.Channel
import com.example.swiftandroid.viewmodel.Peer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface

const val DISCOVERY_PORT = 55100
const val TRANSFER_PORT  = 55101
const val APP_TAG        = "SwiftDrop"

class DiscoveryService(
    private val context: Context,
    private val onPeerFound: (Peer) -> Unit,
    private val onPeerLost:  (String) -> Unit
) {
    private val scope   = CoroutineScope(Dispatchers.IO)
    private val peers   = mutableMapOf<String, Long>()
    private var broadcastJob: Job? = null
    private var listenJob:    Job? = null
    private var cleanupJob:   Job? = null

    private val deviceName: String get() = android.os.Build.MODEL

    fun start() {
        broadcastJob = scope.launch { broadcastLoop() }
        listenJob    = scope.launch { listenLoop() }
        cleanupJob   = scope.launch { cleanupLoop() }
    }

    fun stop() {
        broadcastJob?.cancel()
        listenJob?.cancel()
        cleanupJob?.cancel()
    }

    private suspend fun broadcastLoop() {
        val wifiManager = context.applicationContext
            .getSystemService(Context.WIFI_SERVICE) as WifiManager
        val lock = wifiManager.createMulticastLock("SwiftDropDiscovery")
        lock.acquire()
        try {
            val payload = JSONObject().apply {
                put("name", deviceName)
                put("port", TRANSFER_PORT)
                put("app",  APP_TAG)
            }.toString().toByteArray()

            while (true) {
                try {
                    val sock = DatagramSocket()
                    sock.broadcast = true
                    val addr = InetAddress.getByName("255.255.255.255")
                    sock.send(DatagramPacket(payload, payload.size, addr, DISCOVERY_PORT))
                    sock.close()
                } catch (_: Exception) {}
                delay(2000)
            }
        } finally {
            lock.release()
        }
    }

    private suspend fun listenLoop() {
        val myIp = getLocalIp()
        try {
            val sock = DatagramSocket(DISCOVERY_PORT)
            sock.broadcast = true
            val buf = ByteArray(1024)
            val pkt = DatagramPacket(buf, buf.size)

            while (true) {
                try {
                    sock.soTimeout = 1000
                    sock.receive(pkt)
                    val ip = pkt.address.hostAddress ?: continue
                    if (ip == myIp) continue

                    val json = JSONObject(String(pkt.data, 0, pkt.length))
                    if (json.optString("app") != APP_TAG) continue

                    val name  = json.optString("name", ip)
                    val isNew = !peers.containsKey(ip)
                    peers[ip] = System.currentTimeMillis()

                    if (isNew) {
                        onPeerFound(Peer(id = ip, name = name, channel = Channel.LAN))
                    }
                } catch (_: java.net.SocketTimeoutException) {
                    // timeout normale, continua
                } catch (_: Exception) {}
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private suspend fun cleanupLoop() {
        while (true) {
            delay(3000)
            val now  = System.currentTimeMillis()
            val dead = peers.filter { now - it.value > 6000 }.keys.toList()
            dead.forEach { peers.remove(it); onPeerLost(it) }
        }
    }

    private fun getLocalIp(): String {
        return try {
            NetworkInterface.getNetworkInterfaces().asSequence()
                .flatMap { it.inetAddresses.asSequence() }
                .firstOrNull { !it.isLoopbackAddress && it.hostAddress?.contains('.') == true }
                ?.hostAddress ?: "127.0.0.1"
        } catch (_: Exception) { "127.0.0.1" }
    }
}