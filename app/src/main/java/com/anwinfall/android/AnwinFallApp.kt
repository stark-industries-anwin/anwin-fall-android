package com.anwinfall.android

import android.app.Application
import com.anwinfall.android.data.AppState
import com.anwinfall.android.security.SecureStore

class AnwinFallApp : Application() {
    lateinit var store: SecureStore
        private set

    override fun onCreate() {
        super.onCreate()
        store = SecureStore(this)
        AppState.update {
            it.copy(
                activeModel = store.model,
                activeMode = store.mode,
                hasApiKey = store.getApiKey().isNotBlank(),
                hardwareEncrypted = store.isHardwareEncrypted,
                overlayEnabled = store.overlayEnabled,
                memoryCount = store.getMemories().size,
            )
        }
    }
}
