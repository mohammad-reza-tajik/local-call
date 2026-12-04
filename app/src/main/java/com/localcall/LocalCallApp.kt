package com.localcall

import android.app.Application
import android.content.Context
import com.localcall.call.CallEngine
import com.localcall.data.IdentityRepository

/** Holds the process-wide singletons so a call survives the activity being recreated. */
class LocalCallApp : Application() {

    lateinit var identityRepository: IdentityRepository
        private set
    lateinit var engine: CallEngine
        private set

    override fun onCreate() {
        super.onCreate()
        identityRepository = IdentityRepository(this)
        engine = CallEngine(this, identityRepository)
    }

    companion object {
        fun from(context: Context): LocalCallApp = context.applicationContext as LocalCallApp
    }
}
