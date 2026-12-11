package com.glassmirror

import android.app.Application

class GlassApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Engine.init(this)
    }
}
