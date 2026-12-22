package com.pooja.ai.assistant

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.pooja.ai.data.settings.SettingsRepository

/**
 * Restarts the Always Ready assistant after reboot only if the user enabled
 * Always Ready + Wake Word and microphone permission is still granted.
 * On Android 14+ a microphone foreground service may not be startable from
 * BOOT_COMPLETED; in that case the exception is swallowed and the user simply
 * opens the app (the service then starts normally from the foreground UI).
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val settings = SettingsRepository(context)
        if (!settings.isAlwaysReadyMode() || !settings.isWakeWordEnabled()) return
        if (!AssistantLauncher.hasMicPermission(context)) return
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, PoojaAssistantService::class.java)
                    .setAction(PoojaAssistantService.ACTION_START)
            )
        } catch (e: Exception) {
            // Background microphone start may be restricted by the OS; opening the app starts it.
        }
    }
}
