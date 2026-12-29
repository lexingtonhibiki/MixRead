package io.mixread.app

import android.app.Application
import io.mixread.app.di.MixReadAppContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Minimalist Application entry point modeled on ultra-fast cold-start readers:
 * - Zero synchronous IPC, zero main-thread database scans, zero Rhino init in `onCreate`.
 * - Stores only the lazy [MixReadAppContainer] reference (< 1 ms).
 * - Asynchronously warms up the bundled lexicon, custom packs, and 4 offline public-domain classics.
 */
class MixReadApp : Application() {

    lateinit var container: MixReadAppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        val appContainer = MixReadAppContainer(this)
        container = appContainer
        instance = this
        appScope.launch {
            appContainer.warmUpAsync(Dispatchers.IO)
        }
    }

    companion object {
        @Volatile
        lateinit var instance: MixReadApp
            private set
    }
}
