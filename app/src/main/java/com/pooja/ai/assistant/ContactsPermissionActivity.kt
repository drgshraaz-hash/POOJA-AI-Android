package com.pooja.ai.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.core.content.ContextCompat

/** Persistent record of a permanently denied READ_CONTACTS permission. */
object ContactPermissionPolicy {
    private const val PREFS = "dream_permissions"
    private const val KEY_CONTACTS_PERMANENTLY_DENIED = "contacts_permanently_denied"

    fun isContactsPermanentlyDenied(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_CONTACTS_PERMANENTLY_DENIED, false)

    fun markContactsPermanentlyDenied(context: Context, denied: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_CONTACTS_PERMANENTLY_DENIED, denied)
            .apply()
    }

    fun openAppSettings(context: Context): Boolean = try {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (e: Exception) {
        false
    }
}

/** Process-local result bridge between [ContactsPermissionActivity] and the command processor. */
object ContactsPermissionBridge {
    private var nextId = 0L
    private var pendingId = 0L
    private var pending: ((String) -> Unit)? = null

    fun register(callback: (String) -> Unit): Long {
        val old = pending
        pending = null
        old?.invoke("CANCELLED")
        nextId += 1
        pendingId = nextId
        pending = callback
        return pendingId
    }

    fun reset(requestId: Long) {
        if (requestId == pendingId) {
            pending = null
            pendingId = 0L
        }
    }

    fun complete(requestId: Long, result: String) {
        if (requestId != pendingId) return
        val cb = pending
        pending = null
        pendingId = 0L
        cb?.invoke(result)
    }
}

/**
 * Transparent activity that requests READ_CONTACTS in-context only when the
 * user asks for a contact-based action. It never runs on app startup.
 */
class ContactsPermissionActivity : ComponentActivity() {

    private var requestId = 0L
    private var completed = false

    companion object {
        private const val EXTRA_REQUEST_ID = "extra_request_id"

        fun intent(context: Context, requestId: Long): Intent =
            Intent(context, ContactsPermissionActivity::class.java)
                .putExtra(EXTRA_REQUEST_ID, requestId)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestId = intent?.getLongExtra(EXTRA_REQUEST_ID, 0L) ?: 0L
        if (requestId <= 0L) {
            finish()
            return
        }
        if (hasContactsPermission()) {
            ContactPermissionPolicy.markContactsPermanentlyDenied(this, false)
            finishWith("GRANTED")
            return
        }
        setContent {
            MaterialTheme {
                val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { granted -> handleResult(granted) }
                AlertDialog(
                    onDismissRequest = { finishWith("CANCELLED") },
                    title = { Text("Contacts अनुमति चाहिए") },
                    text = {
                        Text(
                            "नाम से सही contact ढूँढने और कॉल/SMS/WhatsApp करने के लिए " +
                                "DREAM AI को Contacts पढ़ने की अनुमति चाहिए। " +
                                "आपकी contacts कहीं upload नहीं होतीं — सिर्फ़ इस फ़ोन पर मैच होती हैं। " +
                                "अनुमति न देने पर आप नंबर बोलकर कॉल कर सकते हैं।"
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = { launcher.launch(Manifest.permission.READ_CONTACTS) }) {
                            Text("Contacts अनुमति दें")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { finishWith("CANCELLED") }) {
                            Text("अभी नहीं")
                        }
                    }
                )
            }
        }
    }

    private fun hasContactsPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    private fun handleResult(granted: Boolean) {
        if (granted || hasContactsPermission()) {
            ContactPermissionPolicy.markContactsPermanentlyDenied(this, false)
            finishWith("GRANTED")
            return
        }
        val permanentlyDenied = !shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS)
        ContactPermissionPolicy.markContactsPermanentlyDenied(this, permanentlyDenied)
        finishWith(if (permanentlyDenied) "DENIED_PERMANENT" else "DENIED")
    }

    private fun finishWith(result: String) {
        if (completed) return
        completed = true
        ContactsPermissionBridge.complete(requestId, result)
        finish()
    }

    override fun onDestroy() {
        if (!completed && isFinishing) {
            completed = true
            ContactsPermissionBridge.complete(requestId, "CANCELLED")
        }
        super.onDestroy()
    }
}
