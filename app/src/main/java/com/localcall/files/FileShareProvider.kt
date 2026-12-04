package com.localcall.files

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Lets other apps read files received in a call (to open them) without any storage permission.
 * Read-only, and it only serves files directly inside the received-files folder.
 */
class FileShareProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        if (mode != "r") throw FileNotFoundException("Read only")
        return ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri,
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?,
    ): Cursor? {
        val file = try {
            resolve(uri)
        } catch (e: FileNotFoundException) {
            return null
        }
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val row = arrayOfNulls<Any>(columns.size)
        for (i in columns.indices) {
            if (columns[i] == OpenableColumns.DISPLAY_NAME) {
                row[i] = file.name
            } else if (columns[i] == OpenableColumns.SIZE) {
                row[i] = file.length()
            }
        }
        val cursor = MatrixCursor(columns, 1)
        cursor.addRow(row)
        return cursor
    }

    override fun getType(uri: Uri): String? {
        val segments = uri.pathSegments
        return if (segments.size == 2) MimeTypes.forName(segments[1]) else null
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("Read only")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int =
        throw UnsupportedOperationException("Read only")

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int =
        throw UnsupportedOperationException("Read only")

    /** Maps a content URI to a file, refusing anything outside the received-files folder. */
    @Throws(FileNotFoundException::class)
    private fun resolve(uri: Uri): File {
        val segments = uri.pathSegments
        if (segments.size != 2 || segments[0] != SEGMENT) throw FileNotFoundException("Bad path")
        val name = segments[1]
        if (name.isEmpty() || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0) {
            throw FileNotFoundException("Bad name")
        }

        val appContext = context ?: throw FileNotFoundException("No context")
        val dir = ReceivedFiles.dir(appContext)
        val file = File(dir, name)
        try {
            if (file.canonicalFile.parentFile != dir.canonicalFile) {
                throw FileNotFoundException("Outside the folder")
            }
        } catch (e: IOException) {
            throw FileNotFoundException("Cannot resolve")
        }
        if (!file.isFile) throw FileNotFoundException("Missing")
        return file
    }

    companion object {
        private const val AUTHORITY = "com.localcall.files"
        private const val SEGMENT = "received"

        fun uriFor(file: File): Uri = Uri.Builder()
            .scheme("content")
            .authority(AUTHORITY)
            .appendPath(SEGMENT)
            .appendPath(file.name)
            .build()
    }
}
