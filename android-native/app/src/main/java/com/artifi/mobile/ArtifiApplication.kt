package com.artifi.mobile

import android.app.Application

class ArtifiApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        ReleaseUpdateScheduler.schedule(this)
    }
}
