package com.muort.localbotapi

import android.app.Application
import com.muort.localbotapi.core.NotificationHelper

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        NotificationHelper.createChannels(this)
    }
}
