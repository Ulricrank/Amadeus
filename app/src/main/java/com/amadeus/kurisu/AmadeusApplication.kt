package com.amadeus.kurisu

import android.app.Application
import com.amadeus.kurisu.core.memory.MemoryOrchestrator
import dagger.hilt.android.HiltAndroidApp
import timber.log.Timber
import javax.inject.Inject

/**
 * AmadeusApplication — Application entry point.
 *
 * Responsibilities:
 *  - Initialize Hilt dependency injection (@HiltAndroidApp)
 *  - Set up Timber logging tree (DEBUG builds only; silent in release)
 *  - Bootstrap MemoryOrchestrator with ComponentCallbacks2 registration
 */
@HiltAndroidApp
class AmadeusApplication : Application() {

    @Inject
    lateinit var memoryOrchestrator: MemoryOrchestrator

    override fun onCreate() {
        super.onCreate()

        // ── Logging (100% offline, no cloud telemetry) ────────────────────────
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        } else {
            Timber.plant(SilentTree())
        }

        Timber.i("AmadeusApplication starting — v${BuildConfig.VERSION_NAME} (Snapdragon 6 Gen 4 / arm64-v8a)")

        // ── MemoryOrchestrator bootstrap ──────────────────────────────────────
        memoryOrchestrator.initialize()
        Timber.i("MemoryOrchestrator initialized and registered with ComponentCallbacks2")
    }

    private class SilentTree : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            // Intentionally empty — 100% offline, zero external telemetry
        }
    }
}
