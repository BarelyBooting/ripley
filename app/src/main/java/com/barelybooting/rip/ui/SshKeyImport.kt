package com.barelybooting.rip.ui

import android.content.Context
import android.net.Uri
import com.barelybooting.rip.sshkey.OpenSshKeyFile
import java.io.IOException
import java.io.InputStream

/*
 * #11: reads the key file the user picked in Android's file picker. The only use of the content resolver in the app:
 * one read-only open of the picked file, for this import only. ClosedSurfaceTest allows it in this file alone and
 * checks that it stays a single read. No storage permission is involved, and the file's name is never looked at.
 */

/** The file's bytes, at most one more than the size limit, or null when it cannot be read. */
internal fun readKeyFile(context: Context, uri: Uri): ByteArray? = try {
    context.contentResolver.openInputStream(uri)?.use { readCapped(it, OpenSshKeyFile.MAX_FILE_BYTES + 1) }
} catch (e: IOException) {
    null
} catch (e: RuntimeException) {
    // The other app serves this file: it may refuse (SecurityException) or fail in its own way.
    null
}

/** Up to [limit] bytes of [input]. It stops there however much more is offered. */
internal fun readCapped(input: InputStream, limit: Int): ByteArray {
    val buffer = ByteArray(limit)
    var size = 0
    while (size < limit) {
        val n = input.read(buffer, size, limit - size)
        if (n < 0) break
        size += n
    }
    return buffer.copyOf(size).also { buffer.fill(0) }
}
