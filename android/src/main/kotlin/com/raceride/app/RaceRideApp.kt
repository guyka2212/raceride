package com.raceride.app

import android.app.Application
import com.raceride.app.di.appModule
import com.raceride.app.recording.RecordingService
import com.raceride.app.sync.SyncService
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

class RaceRideApp : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@RaceRideApp)
            modules(appModule)
        }
        RecordingService.createChannel(this)
        SyncService.createChannel(this)
    }
}
