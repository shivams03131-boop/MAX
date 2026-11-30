package com.max.assistant

import android.app.Application

class MaxApp : Application() {
    override fun onCreate() {
        super.onCreate()
        MaxController.init(this)
    }
}
