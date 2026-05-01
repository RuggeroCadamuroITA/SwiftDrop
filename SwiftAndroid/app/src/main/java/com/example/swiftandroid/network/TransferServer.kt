package com.example.swiftandroid.network

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import kotlin.coroutines.resume

class TransferServer(
    private val context: Context,
    private val onRequest:  (fromId: String, filename: String, size: Long, accept: () -> Unit, decline: () -> Unit) -> Unit,
    private val onProgress: (done: Long, total: Long, name: String) -> Unit,
    private val onComplete: (path: String) -> Unit,
    private val onError:    (err: String) -> Unit
) {
    private val scope = CoroutineScope(Dispatchers.IO)
    private var job: Job? = null
    private var serverSocket: ServerSocket? = null

    fun start() {
        job = scope.launch {
            try {
                serverSocket = ServerSocket(TRANSFER_PORT)
                serverSocket!!.soTimeout = 1000
                while (isActive) {
                    try {
                        val client = serverSocket!!.accept()
                        launch { handleClient(client) }
                    } catch (_: Exception) {}
                }
            } catch (e: Exception) {
                onError("Server error: ${e.message}")
            }
        }
    }

    fun stop() {
        job?.cancel()
        serverSocket?.close()
    }

    private suspend fun handleClient(client: Socket) {
        try {
            val inp = client.getInputStream()
            val out = client.getOutputStream()

            val nameLen  = ByteBuffer.wrap(inp.readNBytes(4)).int
            val filename = String(inp.readNBytes(nameLen))
            val fileSize = ByteBuffer.wrap(inp.readNBytes(8)).long
            val fromIp   = client.inetAddress.hostAddress ?: "?"

            val accepted = suspendCancellableCoroutine { cont ->
                onRequest(fromIp, filename, fileSize,
                    { cont.resume(true)  },
                    { cont.resume(false) }
                )
            }

            out.write(if (accepted) byteArrayOf(0x01) else byteArrayOf(0x00))
            out.flush()

            if (!accepted) { client.close(); return }

            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "SwiftDrop"
            ).also { it.mkdirs() }
            val dest = File(dir, filename)

            var received = 0L
            val buf = ByteArray(65536)
            dest.outputStream().use { fos ->
                while (received < fileSize) {
                    val toRead = minOf(buf.size.toLong(), fileSize - received).toInt()
                    val n = inp.read(buf, 0, toRead)
                    if (n < 0) break
                    fos.write(buf, 0, n)
                    received += n
                    onProgress(received, fileSize, filename)
                }
            }
            onComplete(dest.absolutePath)
        } catch (e: Exception) {
            onError(e.message ?: "Errore sconosciuto")
        } finally {
            client.close()
        }
    }

    private fun java.io.InputStream.readNBytes(n: Int): ByteArray {
        val buf = ByteArray(n); var off = 0
        while (off < n) { val r = read(buf, off, n - off); if (r < 0) throw Exception("Stream chiuso"); off += r }
        return buf
    }
}