package com.max.assistant

import android.app.Application

class MaxApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val configured = ensureAppCheckConfigured(this)
        if (!MaxController.isInitialized()) {
            appCheckInitializedAtAppStart = configured
        }
        BackgroundLaunchPolicy.install(this)
        AppLaunchManager.ensureInitialized(this)
        MaxController.init(this)
    }

    companion object {
        @Volatile
        internal var appCheckInitializedAtAppStart: Boolean = false
            private set
    }
}
