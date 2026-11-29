package com.localcall.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import com.localcall.call.Identity;
import java.util.UUID;

/** Persists the device's random id and the display name the user picked. */
public final class IdentityRepository {

    private static final String KEY_ID = "id";
    private static final String KEY_NAME = "name";
    private static final int MAX_NAME_LENGTH = 24;

    private final SharedPreferences prefs;
    private Identity identity;

    public IdentityRepository(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences("identity", Context.MODE_PRIVATE);
        identity = load();
    }

    public synchronized Identity get() {
        return identity;
    }

    public synchronized void rename(String newName) {
        String name = newName.trim();
        if (name.length() > MAX_NAME_LENGTH) name = name.substring(0, MAX_NAME_LENGTH);
        if (name.isEmpty()) return;
        prefs.edit().putString(KEY_NAME, name).apply();
        identity = new Identity(identity.id, name);
    }

    private Identity load() {
        String id = prefs.getString(KEY_ID, null);
        if (id == null) {
            id = UUID.randomUUID().toString();
            prefs.edit().putString(KEY_ID, id).apply();
        }
        String name = prefs.getString(KEY_NAME, null);
        if (name == null) {
            name = (Build.MODEL == null || Build.MODEL.trim().isEmpty()) ? "My phone" : Build.MODEL;
        }
        return new Identity(id, name);
    }
}
