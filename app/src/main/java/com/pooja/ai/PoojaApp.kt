package com.pooja.ai

import android.app.Application
import com.pooja.ai.assistant.TorchController

class PoojaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Register the real torch state observer so the UI and command processor
        // always reflect the actual hardware state.
        TorchController.init(this)
    }
}
