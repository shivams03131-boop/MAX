package com.max.assistant

import android.app.Application

class MaxApp : Application() {
    override fun onCreate() {
        super.onCreate()
        BackgroundLaunchPolicy.install(this)
        MaxController.init(this)
    }
}
