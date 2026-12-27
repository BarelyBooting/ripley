package com.barelybooting.rip.session

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.IOException

/**
 * The folder the person chose for a whole batch of downloads. The one thing done with it is making a new, empty
 * document directly inside; it is never listed, nothing in it is opened, and no lasting permission is kept.
 * ClosedSurfaceTest holds this file to that single call.
 */
internal class PickedFolder(private val context: Context, private val files: TransferFiles, private val tree: Uri) : TransferFolder {
    override fun create(name: String): TransferSink {
        val made = try {
            DocumentsContract.createDocument(
                context.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)),
                "application/octet-stream", name,
            )
        } catch (e: RuntimeException) {
            // A document provider is another app and may throw anything.
            throw IOException(e.javaClass.simpleName)
        } ?: throw IOException("no document")
        // Providers give a new name when this one is taken. One that hands back a file with something in it did not.
        if (!files.isEmpty(made)) throw IOException("not a new document")
        return files.sink(made)
    }
}
