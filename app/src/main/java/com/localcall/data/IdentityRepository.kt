package com.localcall.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import com.localcall.call.Identity
import java.util.UUID

/** Persists the device's random id and the display name the user picked. */
class IdentityRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("identity", Context.MODE_PRIVATE)
    private var identity: Identity = load()

    @Synchronized
    fun get(): Identity = identity

    @Synchronized
    fun rename(newName: String) {
        var name = newName.trim()
        if (name.length > MAX_NAME_LENGTH) name = name.substring(0, MAX_NAME_LENGTH)
        if (name.isEmpty()) return
        prefs.edit().putString(KEY_NAME, name).apply()
        identity = Identity(identity.id, name)
    }

    private fun load(): Identity {
        var id = prefs.getString(KEY_ID, null)
        if (id == null) {
            id = UUID.randomUUID().toString()
            prefs.edit().putString(KEY_ID, id).apply()
        }
        var name = prefs.getString(KEY_NAME, null)
        if (name == null) {
            val model: String? = Build.MODEL
            name = if (model == null || model.trim().isEmpty()) "My phone" else model
        }
        return Identity(id, name)
    }

    private companion object {
        const val KEY_ID = "id"
        const val KEY_NAME = "name"
        const val MAX_NAME_LENGTH = 24
    }
}
