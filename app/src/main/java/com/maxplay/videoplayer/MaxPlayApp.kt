package com.maxplay.videoplayer

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import com.maxplay.videoplayer.data.PlaybackStore

class MaxPlayApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val store = PlaybackStore(this)
        AppCompatDelegate.setDefaultNightMode(store.getThemeMode())
    }
}
