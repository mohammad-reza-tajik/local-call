package com.localcall.files

import android.content.Context
import android.os.Environment
import java.io.File

/** Where received files are saved. */
object ReceivedFiles {

    /** Download/LocalCall, or private storage if the storage permission was refused. */
    @Suppress("DEPRECATION")
    fun dir(context: Context): File {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val shared = File(downloads, "LocalCall")
        if ((shared.isDirectory || shared.mkdirs()) && shared.canWrite()) return shared
        return File(context.applicationContext.filesDir, "received")
    }
}
