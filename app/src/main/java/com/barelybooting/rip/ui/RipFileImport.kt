package com.barelybooting.rip.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.barelybooting.rip.data.PickedRipFile
import com.barelybooting.rip.data.RipFiles
import java.io.IOException

/*
 * #6: reads the font and icon files the user picked in Android's file picker: the name, because RIPscrip asks for icons
 * by name, and the contents. ClosedSurfaceTest allows the content resolver here for exactly these two calls. No storage
 * permission is involved, no lasting access is kept, and the name never becomes a path.
 */

/** The other app serves the file: it may refuse or fail in its own way, and then the file could not be read. */
internal fun readRipFile(context: Context, uri: Uri): PickedRipFile {
    val name = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else null
        }
    } catch (e: RuntimeException) {
        return PickedRipFile(null, null)
    }
    // A name that cannot be used is refused without opening the file.
    if (RipFiles.cleanName(name) == null) return PickedRipFile(name, null)
    val bytes = try {
        context.contentResolver.openInputStream(uri)?.use { readCapped(it, RipFiles.MAX_FILE + 1) }
    } catch (e: IOException) {
        null
    } catch (e: RuntimeException) {
        null
    }
    return PickedRipFile(name, bytes)
}
