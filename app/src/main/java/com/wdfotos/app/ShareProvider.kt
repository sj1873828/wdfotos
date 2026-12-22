package com.wdfotos.app

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.net.URLConnection

// Proveedor propio para compartir archivos de la caché (descargados de
// la nube o cifrados para compartir) sin AndroidX/FileProvider.
// Solo lectura y solo dentro de cacheDir.
class ShareProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "com.wdfotos.app.share"

        fun uriFor(file: File): Uri = Uri.Builder()
            .scheme("content")
            .authority(AUTHORITY)
            .appendPath(file.absolutePath.trimStart('/'))
            .build()
    }

    private fun fileFor(uri: Uri): File? {
        val ctx = context ?: return null
        val path = "/" + uri.pathSegments.joinToString("/")
        val file = File(path)
        val cache = ctx.cacheDir.canonicalPath
        return if (file.canonicalPath.startsWith(cache) && file.isFile) file else null
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor? {
        val file = fileFor(uri) ?: return null
        val cursor = MatrixCursor(
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        )
        cursor.addRow(arrayOf<Any>(file.name, file.length()))
        return cursor
    }

    override fun getType(uri: Uri): String {
        val file = fileFor(uri) ?: return "application/octet-stream"
        return URLConnection.guessContentTypeFromName(file.name)
            ?: "application/octet-stream"
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val file = fileFor(uri) ?: return null
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = 0
    override fun update(
        uri: Uri, values: ContentValues?, selection: String?,
        args: Array<out String>?
    ): Int = 0
}
