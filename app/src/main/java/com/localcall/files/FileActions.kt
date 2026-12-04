package com.localcall.files

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Build
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/** Everything the chat does with files outside the app: pick, open, and save a copy. */
object FileActions {

    /** The system file picker; multiple files can be chosen on Android 4.3 and newer. */
    fun pickIntent(): Intent {
        val intent = Intent(Intent.ACTION_GET_CONTENT)
        intent.setType("*/*")
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        if (Build.VERSION.SDK_INT >= 18) intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        return intent
    }

    /** Whether "save a copy" is possible: it uses the system "create document" screen (Android 4.4+). */
    fun canSaveCopy(): Boolean = Build.VERSION.SDK_INT >= 19

    /** Asks the user where to save a copy of a received file. Requires [canSaveCopy]. */
    fun saveIntent(fileName: String): Intent {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.setType(MimeTypes.forName(fileName))
        intent.putExtra(Intent.EXTRA_TITLE, fileName)
        return intent
    }

    /** Opens a received file in whatever app the user picks. Returns false if no app can open it. */
    fun open(activity: Activity, path: String): Boolean {
        val file = File(path)
        if (!file.isFile) return false
        val intent = Intent(Intent.ACTION_VIEW)
        intent.setDataAndType(FileShareProvider.uriFor(file), MimeTypes.forName(file.name))
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try {
            activity.startActivity(intent)
            true
        } catch (noApp: ActivityNotFoundException) {
            false
        }
    }

    /** Copies a received file to a location the user chose. Blocking: call from a background thread. */
    @Throws(IOException::class)
    fun copyTo(resolver: ContentResolver, sourcePath: String, destination: Uri) {
        val out = resolver.openOutputStream(destination) ?: throw IOException("Cannot write $destination")
        val input = FileInputStream(sourcePath)
        try {
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
            }
            out.flush()
        } finally {
            try {
                input.close()
            } finally {
                out.close()
            }
        }
    }
}
