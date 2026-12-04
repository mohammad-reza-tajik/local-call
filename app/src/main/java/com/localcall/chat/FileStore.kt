package com.localcall.chat

import java.io.File
import java.io.IOException

/** Safe names and locations for received files. */
object FileStore {

    private const val MAX_NAME_LENGTH = 100

    /**
     * Turns a name chosen by another device into something safe to create on disk: no folders, no
     * characters that file systems dislike, no hidden-file dot, and a sane length.
     */
    fun sanitize(raw: String?): String {
        var name = raw ?: ""
        val slash = maxOf(name.lastIndexOf('/'), name.lastIndexOf('\\'))
        if (slash >= 0) name = name.substring(slash + 1)

        val cleaned = StringBuilder(name.length)
        for (c in name) {
            val bad = c.code < 32 || c.code == 127 || "\"*:<>?|".indexOf(c) >= 0
            cleaned.append(if (bad) '_' else c)
        }
        name = cleaned.toString().trim().trimStart('.')
        if (name.isEmpty()) name = "file"

        if (name.length > MAX_NAME_LENGTH) {
            val dot = name.lastIndexOf('.')
            val extension = if (dot > 0 && name.length - dot <= 10) name.substring(dot) else ""
            name = name.substring(0, MAX_NAME_LENGTH - extension.length) + extension
        }
        return name
    }

    /** Creates a new empty file in [dir], adding " (1)", " (2)"... if the name is taken. */
    @Throws(IOException::class)
    fun newTarget(dir: File, requestedName: String?): File {
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) {
            throw IOException("Cannot create $dir")
        }
        val name = sanitize(requestedName)
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val extension = if (dot > 0) name.substring(dot) else ""

        for (attempt in 0 until 1000) {
            val candidate = if (attempt == 0) name else "$base ($attempt)$extension"
            val file = File(dir, candidate)
            if (file.createNewFile()) return file
        }
        throw IOException("No free name for $name")
    }

    /** Deletes everything in [dir] (files from a previous call). */
    fun clear(dir: File) {
        val files = dir.listFiles() ?: return
        for (file in files) {
            if (file.isFile) file.delete()
        }
    }
}
