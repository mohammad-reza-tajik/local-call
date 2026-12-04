package com.localcall.files

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.localcall.chat.FileSource
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream

/** A file picked with the system file picker, opened right away while we still have permission. */
class UriFileSource private constructor(
    override val name: String,
    override val size: Long,
    private val input: InputStream,
) : FileSource {

    override fun stream(): InputStream = input

    companion object {
        /** Opens the file. Do this on a background thread, as soon as the picker returns. */
        @Throws(IOException::class)
        fun open(context: Context, uri: Uri): UriFileSource {
            val path = uri.path
            if (uri.scheme == "file" && path != null) {
                val file = File(path)
                return UriFileSource(file.name, file.length(), FileInputStream(file))
            }

            val resolver = context.contentResolver
            var name: String? = null
            var size = -1L
            try {
                val cursor = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                if (cursor != null) {
                    try {
                        if (cursor.moveToFirst()) {
                            val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
                            if (nameColumn >= 0 && !cursor.isNull(nameColumn)) name = cursor.getString(nameColumn)
                            if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) size = cursor.getLong(sizeColumn)
                        }
                    } finally {
                        cursor.close()
                    }
                }
            } catch (ignored: RuntimeException) {
                // Some providers refuse the query; the stream below may still work.
            }
            if (name.isNullOrEmpty()) name = uri.lastPathSegment

            val stream: InputStream?
            try {
                stream = resolver.openInputStream(uri)
            } catch (e: RuntimeException) {
                throw IOException("Cannot open $uri", e)
            }
            if (stream == null) throw IOException("Cannot open $uri")
            return UriFileSource(name ?: "file", size, stream)
        }
    }
}
