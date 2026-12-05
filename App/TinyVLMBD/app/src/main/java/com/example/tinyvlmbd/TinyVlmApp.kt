package com.example.tinyvlmbd

import android.app.Application
import com.example.tinyvlmbd.data.PageReader
import com.example.tinyvlmbd.data.Repository
import com.example.tinyvlmbd.data.db.AppDatabase
import com.example.tinyvlmbd.data.files.FileStore
import com.example.tinyvlmbd.engine.EngineManager
import com.example.tinyvlmbd.engine.EngineState
import com.example.tinyvlmbd.model.ModelDownloader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Application-scoped singletons (no DI framework). */
class TinyVlmApp : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var settings: Settings; private set
    lateinit var repo: Repository; private set
    lateinit var engines: EngineManager; private set
    lateinit var reader: PageReader; private set
    lateinit var downloader: ModelDownloader; private set

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        val db = AppDatabase.create(this)
        repo = Repository(this, db, FileStore(this))
        engines = EngineManager(this, settings, appScope) // logs total/available RAM
        reader = PageReader(db, engines, settings, appScope)
        downloader = ModelDownloader(this, settings, engines, appScope)
        downloader.resume() // continue a model download that was running when the app closed

        appScope.launch {
            db.messages().markInterrupted()
            // Load the engine once in the background; start reading pages when it is ready.
            engines.loadFromSettings()
            engines.state.collect { if (it is EngineState.Ready) reader.poke() }
        }
        reader.start()
    }
}

val android.content.Context.app: TinyVlmApp get() = applicationContext as TinyVlmApp
