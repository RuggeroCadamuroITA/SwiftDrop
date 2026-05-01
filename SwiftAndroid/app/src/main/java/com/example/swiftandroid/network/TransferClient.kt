package com.example.swiftandroid.network

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.Socket
import java.nio.ByteBuffer

object TransferClient {

    suspend fun send(
        context:    Context,
        ip:         String,
        uri:        Uri,
        onProgress: (done: Long, total: Long, name: String) -> Unit,
        onComplete: (filename: String) -> Unit,
        onError:    (err: String) -> Unit
    ) = withContext(Dispatchers.IO) {
        try {
            val filename = getFileName(context, uri)
            val fileSize = getFileSize(context, uri)

            val sock = Socket(ip, TRANSFER_PORT)
            sock.soTimeout = 15_000
            val out = sock.getOutputStream()
            val inp = sock.getInputStream()

            val nameBytes = filename.toByteArray()
            out.write(ByteBuffer.allocate(4).putInt(nameBytes.size).array())
            out.write(nameBytes)
            out.write(ByteBuffer.allocate(8).putLong(fileSize).array())
            out.flush()

            val resp = inp.read()
            if (resp != 0x01) {
                onError("Trasferimento rifiutato dal destinatario")
                sock.close(); return@withContext
            }

            context.contentResolver.openInputStream(uri)?.use { fis ->
                val buf  = ByteArray(65536)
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

            sock.close()
            onComplete(filename)
        } catch (e: Exception) {
            onError(e.message ?: "Errore sconosciuto")
        }
    }

    private fun getFileName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, null, null, null, null)?.use {
            if (it.moveToFirst()) {
                val idx = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return it.getString(idx)
            }
        }
        return uri.lastPathSegment ?: "file_${System.currentTimeMillis()}"
    }

    private fun getFileSize(context: Context, uri: Uri): Long {
        context.contentResolver.query(uri, null, null, null, null)?.use {
            if (it.moveToFirst()) {
                val idx = it.getColumnIndex(android.provider.OpenableColumns.SIZE)
                if (idx >= 0) return it.getLong(idx)
            }
        }
        return context.contentResolver.openFileDescriptor(uri, "r")?.statSize ?: 0L
    }
}