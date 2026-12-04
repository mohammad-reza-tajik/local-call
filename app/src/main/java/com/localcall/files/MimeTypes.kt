package com.localcall.files

import android.webkit.MimeTypeMap
import java.util.Locale

object MimeTypes {

    fun forName(fileName: String): String {
        val dot = fileName.lastIndexOf('.')
        if (dot >= 0 && dot < fileName.length - 1) {
            val extension = fileName.substring(dot + 1).lowercase(Locale.US)
            val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            if (type != null) return type
        }
        return "application/octet-stream"
    }
}
