package com.localcall.files

import android.content.Context
import java.io.File

/**
 * Where received files live: the app's private storage, which needs no permission on any Android
 * version. Other apps reach them through [FileShareProvider].
 */
object ReceivedFiles {

    fun dir(context: Context): File = File(context.applicationContext.filesDir, "received")
}
