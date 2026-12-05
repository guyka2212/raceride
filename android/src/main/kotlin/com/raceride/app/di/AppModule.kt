package com.raceride.app.di

import androidx.room.Room
import com.raceride.app.data.db.AppDatabase
import com.raceride.app.data.prefs.AppPrefs
import com.raceride.app.data.repo.SessionRepository
import com.raceride.app.data.storage.SessionFiles
import com.raceride.app.recording.RecordingController
import com.raceride.app.ui.history.HistoryViewModel
import com.raceride.app.ui.home.HomeViewModel
import com.raceride.app.ui.record.RecordingViewModel
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val appModule = module {
    single { AppPrefs(androidContext()) }
    single { SessionFiles(androidContext()) }
    single {
        // The index can always be rebuilt from the files, so schema changes simply recreate it.
        Room.databaseBuilder(androidContext(), AppDatabase::class.java, "sessions.db")
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()
    }
    single { get<AppDatabase>().sessions() }
    single { SessionRepository(androidContext(), get(), get(), get()) }
    single { RecordingController(androidContext()) }
    viewModel { HomeViewModel(get(), get(), get()) }
    viewModel { RecordingViewModel(get(), get()) }
    viewModel { HistoryViewModel(get()) }
}
