package com.example.swiftandroid.bluetooth

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.net.Uri
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private val SWIFTDROP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")
private const val BT_NAME = "SwiftDrop"

class BluetoothTransfer(private val context: Context) {

    private val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val btAdapter: BluetoothAdapter? get() = btManager?.adapter

    val isAvailable: Boolean get() = btAdapter?.isEnabled == true

    suspend fun scanPairedDevices(): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        try {
            btAdapter?.bondedDevices?.map { it.address to it.name } ?: emptyList()
        } catch (_: SecurityException) { emptyList() }
    }

    suspend fun sendFile(
        address:    String,
        uri:        Uri,
        onProgress: (done: Long, total: Long, name: String) -> Unit,
        onComplete: (filename: String) -> Unit,
        onError:    (err: String) -> Unit
    ) = withContext(Dispatchers.IO) {
        var sock: BluetoothSocket? = null
        try {
            val device   = btAdapter?.getRemoteDevice(address) ?: throw Exception("Dispositivo BT non trovato")
            val filename = getFileName(context, uri)
            val fileSize = getFileSize(context, uri)

            sock = device.createRfcommSocketToServiceRecord(SWIFTDROP_UUID)
            btAdapter?.cancelDiscovery()
            sock.connect()

            val out = sock.outputStream
            val inp = sock.inputStream

            val nameBytes = filename.toByteArray()
            out.write(ByteBuffer.allocate(4).putInt(nameBytes.size).array())
            out.write(nameBytes)
            out.write(ByteBuffer.allocate(8).putLong(fileSize).array())
            out.flush()

            val resp = inp.read()
            if (resp != 0x01) { onError("Rifiutato dal destinatario BT"); return@withContext }

            context.contentResolver.openInputStream(uri)?.use { fis ->
                val buf  = ByteArray(4096)
                var sent = 0L
                while (sent < fileSize) {
                    val n = fis.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    sent += n
                    onProgress(sent, fileSize, filename)
                }
                out.flush()
            } ?: throw Exception("Impossibile aprire il file")

            onComplete(filename)
        } catch (e: Exception) {
            onError("BT: ${e.message}")
        } finally {
            sock?.close()
        }
    }

    fun startServer(
        onRequest:  (fromAddr: String, filename: String, size: Long, accept: () -> Unit, decline: () -> Unit) -> Unit,
        onProgress: (done: Long, total: Long, name: String) -> Unit,
        onComplete: (path: String) -> Unit,
        onError:    (err: String) -> Unit
    ) {
        Thread {
            var serverSock: BluetoothServerSocket? = null
            try {
                serverSock = btAdapter?.listenUsingRfcommWithServiceRecord(BT_NAME, SWIFTDROP_UUID)
                while (true) {
                    try {
                        val client = serverSock?.accept() ?: break
                        Thread { handleClient(client, onRequest, onProgress, onComplete, onError) }.start()
                    } catch (_: Exception) {}
                }
            } catch (e: Exception) {
                onError("BT Server: ${e.message}")
            } finally {
                serverSock?.close()
            }
        }.start()
    }

    private fun handleClient(
        sock:       BluetoothSocket,
        onRequest:  (fromAddr: String, filename: String, size: Long, accept: () -> Unit, decline: () -> Unit) -> Unit,
        onProgress: (done: Long, total: Long, name: String) -> Unit,
        onComplete: (path: String) -> Unit,
        onError:    (err: String) -> Unit
    ) {
        try {
            val inp  = sock.inputStream
            val out  = sock.outputStream
            val addr = sock.remoteDevice.address

            fun readN(n: Int): ByteArray {
                val buf = ByteArray(n); var off = 0
                while (off < n) { val r = inp.read(buf, off, n - off); if (r < 0) throw Exception("BT stream closed"); off += r }
                return buf
            }

            val nameLen  = ByteBuffer.wrap(readN(4)).int
            val filename = String(readN(nameLen))
            val fileSize = ByteBuffer.wrap(readN(8)).long

            var accepted = false
            val latch    = CountDownLatch(1)
            onRequest(addr, filename, fileSize,
                { accepted = true;  latch.countDown() },
                { accepted = false; latch.countDown() }
            )
            latch.await(30, TimeUnit.SECONDS)

            out.write(if (accepted) byteArrayOf(0x01) else byteArrayOf(0x00))
            out.flush()
            if (!accepted) return

            val dir  = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "SwiftDrop"
            ).also { it.mkdirs() }
            val dest = File(dir, filename)
            var recv = 0L
            val buf  = ByteArray(4096)
            dest.outputStream().use { fos ->
                while (recv < fileSize) {
                    val n = inp.read(buf, 0, minOf(buf.size.toLong(), fileSize - recv).toInt())
                    if (n < 0) break
                    fos.write(buf, 0, n)
                    recv += n
                    onProgress(recv, fileSize, filename)
                }
            }
            onComplete(dest.absolutePath)
        } catch (e: Exception) {
            onError("BT handle: ${e.message}")
        } finally {
            sock.close()
        }
    }

    private fun getFileName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, null, null, null, null)?.use {
            if (it.moveToFirst()) {
                val idx = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return it.getString(idx)
            }
        }
        return uri.lastPathSegment ?: "file_bt_${System.currentTimeMillis()}"
    }

    private fun getFileSize(context: Context, uri: Uri): Long {
        context.contentResolver.query(uri, null, null, null, null)?.use {
            if (it.moveToFirst()) {
                val idx = it.getColumnIndex(android.provider.OpenableColumns.SIZE)
                if (idx >= 0) return it.getLong(idx)
            }
        }
        return 0L
    }
}