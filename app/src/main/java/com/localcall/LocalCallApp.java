package com.localcall;

import android.app.Application;
import android.content.Context;
import com.localcall.call.CallEngine;
import com.localcall.data.IdentityRepository;

/** Holds the process-wide singletons so a call survives the activity being recreated. */
public final class LocalCallApp extends Application {

    private IdentityRepository identityRepository;
    private CallEngine engine;

    @Override
    public void onCreate() {
        super.onCreate();
        identityRepository = new IdentityRepository(this);
        engine = new CallEngine(this, identityRepository);
    }

    public IdentityRepository identityRepository() {
        return identityRepository;
    }

    public CallEngine engine() {
        return engine;
    }

    public static LocalCallApp from(Context context) {
        return (LocalCallApp) context.getApplicationContext();
    }
}
