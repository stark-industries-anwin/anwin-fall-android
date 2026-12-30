package com.anwinfall.android

import android.app.Application
import com.anwinfall.android.data.AppState
import com.anwinfall.android.security.SecureStore

class AnwinFallApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val store = SecureStore(this)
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
