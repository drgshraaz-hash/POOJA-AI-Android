package com.pooja.ai.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.core.content.ContextCompat

/**
 * Process-local result bridge between [CallPermissionActivity] (an Activity can
 * request Android runtime permissions) and [PhoneCommandProcessor.executeCall].
 */
object DirectCallBridge {
    private var nextId: Long = 0L
    private var pendingId: Long = 0L
    private var pending: ((String) -> Unit)? = null

    /** Registers the single in-flight call request and returns its token. */
    fun register(callback: (String) -> Unit): Long {
        val old = pending
        pending = null
        old?.invoke(DirectCallPlanner.cancelledMessage())
        nextId += 1
        pendingId = nextId
        pending = callback
        return pendingId
    }

    /** Clears only the matching request so a stale Activity result is ignored. */
    fun reset(requestId: Long) {
        if (requestId == pendingId) {
            pending = null
        }
    }

    fun complete(requestId: Long, message: String) {
        if (requestId != pendingId) return
        val callback = pending
        pending = null
        pendingId = 0L
        callback?.invoke(message)
    }
}

/**
 * Transparent Activity that explains why CALL_PHONE is needed, requests the
 * runtime permission, and only then executes ACTION_CALL (or falls back to
 * ACTION_DIAL on denial/failure). It always returns an honest result message
 * through [DirectCallBridge]; never claims a call was placed if no intent
 * could be launched.
 */
class CallPermissionActivity : ComponentActivity() {

    private var displayName: String = ""
    private var number: String = ""
    private var requestId: Long = 0L
    private var completed = false

    companion object {
        private const val EXTRA_NAME = "extra_display_name"
        private const val EXTRA_NUMBER = "extra_number"
        private const val EXTRA_REQUEST_ID = "extra_request_id"

        fun intent(context: Context, displayName: String, number: String, requestId: Long): Intent =
            Intent(context, CallPermissionActivity::class.java)
                .putExtra(EXTRA_NAME, displayName)
                .putExtra(EXTRA_NUMBER, number)
                .putExtra(EXTRA_REQUEST_ID, requestId)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        displayName = intent?.getStringExtra(EXTRA_NAME).orEmpty()
        number = intent?.getStringExtra(EXTRA_NUMBER).orEmpty()
        requestId = intent?.getLongExtra(EXTRA_REQUEST_ID, 0L) ?: 0L
        if (number.isBlank() || requestId <= 0L) {
            finishWith(DirectCallPlanner.failureMessage())
            return
        }

        setContent {
            MaterialTheme {
                val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { granted ->
                    handlePermissionResult(granted)
                }
                AlertDialog(
                    onDismissRequest = { finishWith(DirectCallPlanner.cancelledMessage()) },
                    title = { Text("कॉल के लिए Phone permission") },
                    text = { Text(DirectCallPlanner.permissionRationale(displayName, number)) },
                    confirmButton = {
                        TextButton(onClick = {
                            launcher.launch(Manifest.permission.CALL_PHONE)
                        }) {
                            Text("अनुमति दें और कॉल करें")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            openDialer(DirectCallPlanner.DialerReason.PERMISSION_DENIED)
                        }) {
                            Text("बस Dialer खोलें")
                        }
                    }
                )
            }
        }
    }

    private fun hasCallPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED

    private fun handlePermissionResult(granted: Boolean) {
        if (granted || hasCallPermission()) {
            attemptDirectCall()
        } else {
            openDialer(DirectCallPlanner.DialerReason.PERMISSION_DENIED)
        }
    }

    private fun attemptDirectCall() {
        if (!hasCallPermission()) {
            openDialer(DirectCallPlanner.DialerReason.PERMISSION_DENIED)
            return
        }
        val uri = Uri.parse("tel:${Uri.encode(number)}")
        val launched = try {
            startActivity(Intent(Intent.ACTION_CALL, uri))
            true
        } catch (e: Exception) {
            false
        }
        if (launched) {
            finishWith(DirectCallPlanner.callRequestedMessage(displayName))
        } else {
            openDialer(DirectCallPlanner.DialerReason.CALL_FAILED)
        }
    }

    private fun openDialer(reason: DirectCallPlanner.DialerReason) {
        val uri = Uri.parse("tel:${Uri.encode(number)}")
        val launched = try {
            startActivity(Intent(Intent.ACTION_DIAL, uri))
            true
        } catch (e: Exception) {
            false
        }
        finishWith(
            if (launched) DirectCallPlanner.dialerMessage(displayName, reason)
            else DirectCallPlanner.failureMessage()
        )
    }

    private fun finishWith(message: String) {
        if (completed) return
        completed = true
        DirectCallBridge.complete(requestId, message)
        finish()
    }

    override fun onDestroy() {
        if (!completed && isFinishing) {
            completed = true
            DirectCallBridge.complete(requestId, DirectCallPlanner.cancelledMessage())
        }
        super.onDestroy()
    }
}
