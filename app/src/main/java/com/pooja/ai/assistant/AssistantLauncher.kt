package com.pooja.ai.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat

object AssistantLauncher {

    fun hasMicPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun start(context: Context) {
        if (!hasMicPermission(context)) return
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, PoojaAssistantService::class.java)
                    .setAction(PoojaAssistantService.ACTION_START)
            )
        } catch (e: Exception) {
            PoojaAssistantState.statusText = "Foreground service शुरू नहीं हो सकी: ${e.localizedMessage ?: "अज्ञात कारण"}"
            PoojaAssistantState.mode = AssistantMode.ERROR
        }
    }

    fun listenNow(context: Context) {
        if (!hasMicPermission(context)) return
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, PoojaAssistantService::class.java)
                    .setAction(PoojaAssistantService.ACTION_LISTEN_NOW)
            )
        } catch (e: Exception) {
            PoojaAssistantState.statusText = "Assistant शुरू नहीं हो सका: ${e.localizedMessage ?: "अज्ञात कारण"}"
            PoojaAssistantState.mode = AssistantMode.ERROR
        }
    }

    private fun control(context: Context, action: String) {
        if (!PoojaAssistantState.serviceActive) return
        try {
            context.startService(
                Intent(context, PoojaAssistantService::class.java).setAction(action)
            )
        } catch (e: Exception) {
            // Service is not running or background start restricted.
        }
    }

    fun pause(context: Context) = control(context, PoojaAssistantService.ACTION_PAUSE)
    fun resume(context: Context) = control(context, PoojaAssistantService.ACTION_RESUME)
    fun stop(context: Context) = control(context, PoojaAssistantService.ACTION_STOP)
    fun confirm(context: Context) = control(context, PoojaAssistantService.ACTION_CONFIRM)
    fun cancel(context: Context) = control(context, PoojaAssistantService.ACTION_CANCEL)

    fun refreshIfActive(context: Context) {
        if (PoojaAssistantState.serviceActive) {
            control(context, PoojaAssistantService.ACTION_REFRESH_CONFIG)
        }
    }
}
