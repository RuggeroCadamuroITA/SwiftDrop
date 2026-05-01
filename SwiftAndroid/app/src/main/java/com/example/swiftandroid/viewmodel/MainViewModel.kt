package com.example.swiftandroid.viewmodel

import android.app.Application
import android.bluetooth.BluetoothManager
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.swiftandroid.bluetooth.BluetoothTransfer
import com.example.swiftandroid.network.DiscoveryService
import com.example.swiftandroid.network.TransferClient
import com.example.swiftandroid.network.TransferServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class Channel { LAN, BLUETOOTH }
enum class TransferDirection { SEND, RECEIVE }

data class Peer(
    val id: String,
    val name: String,
    val channel: Channel,
    val isOnline: Boolean = true
)

data class TransferState(
    val isActive: Boolean = false,
    val filename: String = "",
    val bytesDone: Long = 0L,
    val bytesTotal: Long = 0L,
    val speedBps: Double = 0.0,
    val direction: TransferDirection = TransferDirection.SEND,
    val isComplete: Boolean = false,
    val error: String? = null
) {
    val progress: Float get() = if (bytesTotal > 0) bytesDone.toFloat() / bytesTotal else 0f
    val speedLabel: String get() = when {
        speedBps >= 1_048_576 -> "%.1f MB/s".format(speedBps / 1_048_576)
        speedBps >= 1024      -> "%.0f KB/s".format(speedBps / 1024)
        else                  -> "%.0f B/s".format(speedBps)
    }
}

data class IncomingRequest(
    val fromId: String,
    val filename: String,
    val fileSize: Long,
    val onAccept: () -> Unit,
    val onDecline: () -> Unit
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val ctx: Context get() = getApplication()

    private val _peers         = MutableStateFlow<List<Peer>>(emptyList())
    private val _selectedPeer  = MutableStateFlow<Peer?>(null)
    private val _channel       = MutableStateFlow(Channel.LAN)
    private val _transfer      = MutableStateFlow(TransferState())
    private val _incoming      = MutableStateFlow<IncomingRequest?>(null)
    private val _log           = MutableStateFlow<List<String>>(emptyList())
    private val _btAvailable   = MutableStateFlow(false)
    private val _selectedFiles = MutableStateFlow<List<Uri>>(emptyList())

    val peers:         StateFlow<List<Peer>>       = _peers.asStateFlow()
    val selectedPeer:  StateFlow<Peer?>            = _selectedPeer.asStateFlow()
    val channel:       StateFlow<Channel>          = _channel.asStateFlow()
    val transfer:      StateFlow<TransferState>    = _transfer.asStateFlow()
    val incoming:      StateFlow<IncomingRequest?> = _incoming.asStateFlow()
    val log:           StateFlow<List<String>>     = _log.asStateFlow()
    val btAvailable:   StateFlow<Boolean>          = _btAvailable.asStateFlow()
    val selectedFiles: StateFlow<List<Uri>>        = _selectedFiles.asStateFlow()

    private lateinit var discoveryService: DiscoveryService
    private lateinit var transferServer:   TransferServer
    private lateinit var btTransfer:       BluetoothTransfer

    private val _transferStart = mutableMapOf<String, Long>()

    init {
        checkBluetooth()
        startServices()
    }

    private fun checkBluetooth() {
        val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        _btAvailable.value = bm?.adapter?.isEnabled == true
    }

    private fun startServices() {
        discoveryService = DiscoveryService(
            context     = ctx,
            onPeerFound = { peer -> addPeer(peer) },
            onPeerLost  = { id   -> removePeer(id) }
        )
        transferServer = TransferServer(
            context    = ctx,
            onRequest  = { fromId, filename, size, accept, decline ->
                _incoming.value = IncomingRequest(fromId, filename, size, accept, decline)
            },
            onProgress = { done, total, name -> updateProgress(done, total, name, TransferDirection.RECEIVE) },
            onComplete = { path -> onTransferDone("📥 Ricevuto: $path") },
            onError    = { err  -> onTransferError(err) }
        )
        btTransfer = BluetoothTransfer(ctx)

        viewModelScope.launch {
            discoveryService.start()
            transferServer.start()
        }
        log("✅ SwiftAndroid pronto — in ascolto sulla rete")
    }

    private fun addPeer(peer: Peer) {
        val current = _peers.value.toMutableList()
        if (current.none { it.id == peer.id }) {
            current.add(peer)
            _peers.value = current
            log("📡 Trovato: ${peer.name} (${peer.channel.name})")
        }
    }

    private fun removePeer(id: String) {
        _peers.value = _peers.value.filter { it.id != id }
        if (_selectedPeer.value?.id == id) _selectedPeer.value = null
    }

    fun selectPeer(peer: Peer) { _selectedPeer.value = peer }

    fun setChannel(ch: Channel) {
        _channel.value = ch
        if (ch == Channel.BLUETOOTH) {
            viewModelScope.launch { scanBluetooth() }
        }
    }

    private suspend fun scanBluetooth() {
        log("🔵 Scansione Bluetooth…")
        val devices = btTransfer.scanPairedDevices()
        devices.forEach { (addr, name) ->
            addPeer(Peer(id = addr, name = name, channel = Channel.BLUETOOTH))
        }
        log("🔵 ${devices.size} dispositivi BT trovati")
    }

    fun setSelectedFiles(uris: List<Uri>) { _selectedFiles.value = uris }

    fun sendFiles() {
        val peer  = _selectedPeer.value ?: return
        val files = _selectedFiles.value
        if (files.isEmpty()) return

        viewModelScope.launch {
            files.forEachIndexed { i, uri ->
                log("⚡ Invio file ${i + 1}/${files.size}")
                _transfer.value = TransferState(isActive = true, direction = TransferDirection.SEND)
                when (peer.channel) {
                    Channel.LAN -> TransferClient.send(
                        context    = ctx,
                        ip         = peer.id,
                        uri        = uri,
                        onProgress = { done, total, name -> updateProgress(done, total, name, TransferDirection.SEND) },
                        onComplete = { onTransferDone("✅ Inviato: $it") },
                        onError    = { onTransferError(it) }
                    )
                    Channel.BLUETOOTH -> btTransfer.sendFile(
                        address    = peer.id,
                        uri        = uri,
                        onProgress = { done, total, name -> updateProgress(done, total, name, TransferDirection.SEND) },
                        onComplete = { onTransferDone("✅ BT inviato: $it") },
                        onError    = { onTransferError(it) }
                    )
                }
            }
        }
    }

    fun acceptIncoming()  { _incoming.value?.onAccept?.invoke();  _incoming.value = null }
    fun declineIncoming() { _incoming.value?.onDecline?.invoke(); _incoming.value = null }

    private fun updateProgress(done: Long, total: Long, name: String, dir: TransferDirection) {
        val key     = "$name-$dir"
        val t0      = _transferStart.getOrPut(key) { System.currentTimeMillis() }
        val elapsed = (System.currentTimeMillis() - t0) / 1000.0
        val speed   = if (elapsed > 0) done / elapsed else 0.0
        _transfer.value = TransferState(
            isActive   = true,
            filename   = name,
            bytesDone  = done,
            bytesTotal = total,
            speedBps   = speed,
            direction  = dir
        )
    }

    private fun onTransferDone(msg: String) {
        _transfer.value = _transfer.value.copy(isActive = false, isComplete = true)
        log(msg)
    }

    private fun onTransferError(err: String) {
        _transfer.value = _transfer.value.copy(isActive = false, error = err)
        log("❌ Errore: $err")
    }

    private fun log(msg: String) {
        val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
            .format(java.util.Date())
        _log.value = (listOf("[$ts] $msg") + _log.value).take(50)
    }

    override fun onCleared() {
        super.onCleared()
        discoveryService.stop()
        transferServer.stop()
    }
}