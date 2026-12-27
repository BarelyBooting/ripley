package com.barelybooting.rip.session

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.Os
import java.io.BufferedOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * The only file access outside the known-hosts store (#9), and only to documents the user chose in the system picker.
 * It takes the picker's address, never builds one, keeps no lasting permission to it, and never opens a finished
 * file. A folder chosen for a batch is PickedFolder; unfinished downloads are PartialFiles. ClosedSurfaceTest holds this file to exactly these calls.
 */
internal class TransferFiles(private val context: Context) {
    private val resolver get() = context.contentResolver

    fun sink(uri: Uri): TransferSink = DocumentSink(uri)

    fun source(uri: Uri): TransferSource = DocumentSource(uri)

    /** True unless the provider says there is something in it. */
    fun isEmpty(uri: Uri): Boolean = (facts(uri).second ?: 0) == 0L

    private fun descriptor(uri: Uri, mode: String): ParcelFileDescriptor = guarded {
        resolver.openFileDescriptor(uri, mode) ?: throw FileNotFoundException("no document")
    }

    /** A document provider is another app and may throw anything; to the transfer it is all one storage error. */
    private inline fun <T> guarded(body: () -> T): T = try {
        body()
    } catch (e: RuntimeException) {
        throw IOException(e.javaClass.simpleName)
    }

    private inner class DocumentSink(private val uri: Uri) : TransferSink {
        private var file: ParcelFileDescriptor? = null
        private var out: OutputStream? = null
        private var opened = false
        override val name: String? get() = facts(uri).first

        override val free: Long?
            get() = try {
                // Read-only, so asking does not empty a document the user meant to replace.
                descriptor(uri, "r").use {
                    val s = Os.fstatvfs(it.fileDescriptor)
                    if (s.f_blocks > 0) s.f_bavail * s.f_frsize else null
                }
            } catch (e: IOException) {
                null
            } catch (e: ErrnoException) {
                null
            }

        override fun open() {
            out?.close()
            out = null
            val f = descriptor(uri, "wt")
            opened = true
            file = f
            out = BufferedOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(f), BUFFER)
        }

        override fun write(buf: ByteArray, len: Int) = guarded { (out ?: throw IOException("closed")).write(buf, 0, len) }

        override fun commit() = guarded {
            val o = out ?: throw IOException("closed")
            try {
                o.flush()
            } catch (e: IOException) {
                // A session file keeps what it got (SessionLog), so the document is closed here, not by discard().
                out = null
                runCatching { o.close() }
                throw e
            }
            try {
                file?.fileDescriptor?.sync()
            } catch (ignored: IOException) {
                // A provider that hands out a pipe cannot sync; closing it is what completes the document.
            }
            o.close()
            out = null
        }

        override fun discard(): Boolean {
            try {
                out?.close()
            } catch (ignored: IOException) {
            }
            out = null
            // Never opened: the user may have picked an existing document to replace, and it is still whole.
            if (!opened && facts(uri).second != 0L) return true
            return try {
                guarded { DocumentsContract.deleteDocument(resolver, uri) }
            } catch (e: IOException) {
                false
            }
        }
    }

    private inner class DocumentSource(private val uri: Uri) : TransferSource {
        private val facts = facts(uri)
        override val name = facts.first ?: "upload.bin"
        override val size = facts.second
        override fun open(): InputStream = ParcelFileDescriptor.AutoCloseInputStream(descriptor(uri, "r"))
    }

    /** Display name and size as the provider gives them; either may be missing. */
    private fun facts(uri: Uri): Pair<String?, Long?> = try {
        guarded {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use null
                val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val s = c.getColumnIndex(OpenableColumns.SIZE)
                Pair(
                    if (n >= 0 && !c.isNull(n)) c.getString(n) else null,
                    if (s >= 0 && !c.isNull(s)) c.getLong(s).takeIf { it >= 0 } else null,
                )
            }
        } ?: Pair(null, null)
    } catch (e: IOException) {
        Pair(null, null)
    }

    private companion object {
        const val BUFFER = 64 * 1024
    }
}
