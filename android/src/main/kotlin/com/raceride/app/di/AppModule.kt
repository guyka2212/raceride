package com.raceride.app.di

import androidx.room.Room
import com.raceride.app.data.db.AppDatabase
import com.raceride.app.data.prefs.AppPrefs
import com.raceride.app.data.repo.SessionRepository
import com.raceride.app.data.storage.SessionFiles
import com.raceride.app.recording.RecordingController
import com.raceride.app.BuildConfig
import com.raceride.app.data.sync.AndroidPhoneBackend
import com.raceride.app.data.sync.KeystorePairingStore
import com.raceride.app.sync.SyncManager
import com.raceride.app.ui.sync.SyncViewModel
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
    single { com.raceride.app.data.tracks.TrackStore(androidContext()) }
    single { com.raceride.app.data.storage.SimulatorImporter(androidContext()) }
    viewModel { HomeViewModel(get(), get(), get(), get()) }
    viewModel { RecordingViewModel(get(), get()) }
    viewModel { HistoryViewModel(get()) }
    viewModel { (id: String) -> com.raceride.app.ui.history.detail.SessionDetailViewModel(id, get(), get()) }

    // Sync with a computer (Phase 4)
    single { KeystorePairingStore(androidContext()) }
    single { AndroidPhoneBackend(get(), get(), get(), get(), BuildConfig.VERSION_NAME) }
    single { SyncManager(androidContext(), get(), get(), get(), get()) }
    viewModel { SyncViewModel(get()) }
}
