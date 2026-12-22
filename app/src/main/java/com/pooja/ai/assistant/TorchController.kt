package com.pooja.ai.assistant

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Observable real device state shared with the Compose UI. */
object DeviceState {
    var torchOn by mutableStateOf(false)
    var torchAvailable by mutableStateOf(true)
}

/**
 * Single place that controls the real camera torch via [CameraManager.setTorchMode]
 * and observes the actual hardware state through [CameraManager.TorchCallback].
 */
object TorchController {

    private var initialized = false
    private var callback: CameraManager.TorchCallback? = null

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val ctx = context.applicationContext
        try {
            val manager = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            DeviceState.torchAvailable =
                ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)
            val cb = object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                    if (isTorchCamera(manager, cameraId)) {
                        DeviceState.torchOn = enabled
                    }
                }

                override fun onTorchModeUnavailable(cameraId: String) {
                    if (isTorchCamera(manager, cameraId)) {
                        DeviceState.torchOn = false
                    }
                }
            }
            manager.registerTorchCallback(cb, Handler(Looper.getMainLooper()))
            callback = cb
        } catch (e: Exception) {
            // Torch unavailable or camera service restricted; UI will show unavailable.
        }
    }

    private fun isTorchCamera(manager: CameraManager, cameraId: String): Boolean {
        return try {
            manager.getCameraCharacteristics(cameraId)
                .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } catch (e: Exception) {
            false
        }
    }

    private fun findTorchCameraId(manager: CameraManager): String? {
        return try {
            manager.cameraIdList.firstOrNull { id ->
                try {
                    manager.getCameraCharacteristics(id)
                        .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                } catch (e: Exception) {
                    false
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Sets the torch to [on]. Returns the applied state (true/false) or null on failure,
     * together with a user-facing message based on the actual result.
     */
    @Synchronized
    fun setTorch(context: Context, on: Boolean): Pair<Boolean?, String> {
        init(context)
        if (!DeviceState.torchAvailable) {
            return Pair<Boolean?, String>(null, "इस फोन में टॉर्च/फ्लैश उपलब्ध नहीं है।")
        }
        return try {
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val torchId = findTorchCameraId(manager)
                ?: return Pair<Boolean?, String>(null, "इस फोन में टॉर्च उपलब्ध नहीं है।")
            manager.setTorchMode(torchId, on)
            DeviceState.torchOn = on
            Pair(on, if (on) "टॉर्च जला दी है।" else "टॉर्च बंद कर दी है।")
        } catch (e: Exception) {
            Pair<Boolean?, String>(null, "टॉर्च बदलने में समस्या आई: ${e.localizedMessage ?: "अनुमति या डिवाइस सीमा"}")
        }
    }

    /** Toggles the torch using the current real hardware state. */
    fun toggle(context: Context): Pair<Boolean?, String> =
        setTorch(context, !DeviceState.torchOn)
}
