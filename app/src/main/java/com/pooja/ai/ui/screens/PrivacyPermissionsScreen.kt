package com.pooja.ai.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.pooja.ai.ui.components.GlassCard
import com.pooja.ai.ui.components.PremiumBackground
import com.pooja.ai.ui.components.isDarkPremiumTheme
import com.pooja.ai.ui.theme.NeonGreen
import com.pooja.ai.viewmodel.SettingsViewModel
import kotlinx.coroutines.delay

private fun granted(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

/**
 * Dedicated contextual Privacy & Permissions Center.
 * Shows live runtime-permission state, lets the user request each permission
 * only when they choose to, and explains every data flow honestly.
 */
@Composable
fun PrivacyPermissionsScreen(
    settingsViewModel: SettingsViewModel,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit = {}
) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    var feedback by remember { mutableStateOf("") }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        tick++
        val changed = result.entries.joinToString(", ") { (perm, ok) ->
            "${perm.substringAfterLast('.')}: ${if (ok) "Allowed" else "Denied"}"
        }
        feedback = if (changed.isBlank()) "अनुमति स्थिति अपडेट हुई।" else changed
    }

    fun requestPermissions(vararg permissions: String) {
        try {
            launcher.launch(arrayOf(*permissions))
        } catch (e: Exception) {
            feedback = "Permission dialog नहीं खुल सका — Settings में manually allow करें।"
        }
    }

    fun openAppSettings() {
        try {
            context.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            feedback = "App settings नहीं खुल सकीं।"
        }
    }

    fun openAction(action: String) {
        try {
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            feedback = "Settings स्क्रीन खोली गई।"
        } catch (e: Exception) {
            feedback = "यह Settings स्क्रीन इस डिवाइस पर नहीं खुल सकी।"
        }
    }

    fun batteryOptimizationIgnored(): Boolean {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.isIgnoringBatteryOptimizations(context.packageName)
        } catch (e: Exception) {
            false
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1200)
            tick++
        }
    }
    BackHandler { onBack() }

    PremiumBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.Default.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "PRIVACY & PERMISSIONS",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.4.sp
                    )
                    Text(
                        text = "DREAM AI — आपकी अनुमति, आपका डेटा",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp
                    )
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(
                        Icons.Default.Settings,
                        contentDescription = "Settings",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Local AI Only (Privacy Lock)",
                                color = MaterialTheme.colorScheme.onBackground,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "चालू होने पर कोई cloud AI/Gemini/DeepSeek/Web Search request नहीं भेजी जाएगी। जवाब सिर्फ़ installed DREAM Personal AI model देगा; न होने पर साफ़ कारण बताया जाएगा — नकली जवाब नहीं।",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp,
                                lineHeight = 14.sp
                            )
                        }
                        Switch(
                            checked = settingsViewModel.localAiOnly,
                            onCheckedChange = {
                                settingsViewModel.updateLocalAiOnly(it)
                                feedback = if (it) "Local AI Only चालू है — cloud AI बंद।" else "Local AI Only बंद है।"
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                checkedTrackColor = MaterialTheme.colorScheme.primary
                            )
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    val status = settingsViewModel.localAiStatus
                    Text(
                        text = "DREAM Personal AI: ${status?.statusText ?: "status लोड हो रहा है…"}",
                        color = if (status?.ready == true) (if (isDarkPremiumTheme()) NeonGreen else Color(0xFF0B8F63))
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "Runtime Permissions (सिर्फ़ ज़रूरत पर माँगी जाती हैं)",
                        color = MaterialTheme.colorScheme.onBackground,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "कोई भी permission ऐप खुलते ही अपने-आप नहीं माँगी जाती। नीचे स्थिति असली Android runtime check से है — टिक होने का मतलब है permission दी हुई है।",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                    Spacer(Modifier.height(10.dp))

                    PermissionVisualRow(
                        icon = Icons.Default.Mic,
                        title = "Microphone (RECORD_AUDIO)",
                        detail = "Voice assistant, wake word और speech recognition के लिए। केवल Assistant चालू होने पर foreground service में सुनता है; Notification में हमेशा दिखता है।",
                        status = if (granted(context, Manifest.permission.RECORD_AUDIO)) "Allowed" else "Not allowed",
                        actionLabel = if (granted(context, Manifest.permission.RECORD_AUDIO)) "Manage" else "Allow",
                        onAction = {
                            if (granted(context, Manifest.permission.RECORD_AUDIO)) openAppSettings()
                            else {
                                val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
                                if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
                                requestPermissions(*perms.toTypedArray())
                            }
                        }
                    )
                    PermissionVisualRow(
                        icon = Icons.Default.Contacts,
                        title = "Contacts (READ_CONTACTS)",
                        detail = "सिर्फ़ तब माँगी जाती है जब आप नाम से कॉल/SMS/WhatsApp कहें। Contacts फ़ोन पर ही match होती हैं, कहीं upload नहीं होतीं।",
                        status = if (granted(context, Manifest.permission.READ_CONTACTS)) "Allowed" else "Not allowed",
                        actionLabel = if (granted(context, Manifest.permission.READ_CONTACTS)) "Manage" else "Allow",
                        onAction = {
                            if (granted(context, Manifest.permission.READ_CONTACTS)) openAppSettings()
                            else requestPermissions(Manifest.permission.READ_CONTACTS)
                        }
                    )
                    PermissionVisualRow(
                        icon = Icons.Default.Call,
                        title = "Phone / Direct Call (CALL_PHONE)",
                        detail = "सीधे कॉल लगाने के लिए — confirmation के बाद (या Direct Call Mode ON हो और contact unambiguous हो)। न मिलने पर सिर्फ़ Dialer खुलेगा।",
                        status = if (granted(context, Manifest.permission.CALL_PHONE)) "Allowed" else "Not allowed",
                        actionLabel = if (granted(context, Manifest.permission.CALL_PHONE)) "Manage" else "Allow",
                        onAction = {
                            if (granted(context, Manifest.permission.CALL_PHONE)) openAppSettings()
                            else requestPermissions(Manifest.permission.CALL_PHONE)
                        }
                    )
                    PermissionVisualRow(
                        icon = Icons.Default.Sms,
                        title = "SMS (SEND_SMS)",
                        detail = "SMS भेजने के लिए — हमेशा confirmation के बाद। Permission न होने पर SMS app में message तैयार खुलता है।",
                        status = if (granted(context, Manifest.permission.SEND_SMS)) "Allowed" else "Not allowed",
                        actionLabel = if (granted(context, Manifest.permission.SEND_SMS)) "Manage" else "Allow",
                        onAction = {
                            if (granted(context, Manifest.permission.SEND_SMS)) openAppSettings()
                            else requestPermissions(Manifest.permission.SEND_SMS)
                        }
                    )
                    PermissionVisualRow(
                        icon = Icons.Default.CameraAlt,
                        title = "Camera (CAMERA)",
                        detail = "सिर्फ़ Scan/attachment photo लेने के लिए जब आप खुद Camera दबाएँ।",
                        status = if (granted(context, Manifest.permission.CAMERA)) "Allowed" else "Not allowed",
                        actionLabel = if (granted(context, Manifest.permission.CAMERA)) "Manage" else "Allow",
                        onAction = {
                            if (granted(context, Manifest.permission.CAMERA)) openAppSettings()
                            else requestPermissions(Manifest.permission.CAMERA)
                        }
                    )
                    PermissionVisualRow(
                        icon = Icons.Default.LocationOn,
                        title = "Location (मौसम के लिए)",
                        detail = "सिर्फ़ मौसम पूछने पर approximate/precise location; अनुमति न होने पर Delhi का default weather प्रयोग होता है और यह साफ़ बताया जाता है।",
                        status = if (granted(context, Manifest.permission.ACCESS_FINE_LOCATION) ||
                            granted(context, Manifest.permission.ACCESS_COARSE_LOCATION)) "Allowed" else "Not allowed",
                        actionLabel = "Allow",
                        onAction = {
                            requestPermissions(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            )
                        }
                    )
                    PermissionVisualRow(
                        icon = Icons.Default.Notifications,
                        title = "Notifications (POST_NOTIFICATIONS)",
                        detail = "Assistant चालू होने का visible status और Replies के लिए (Android 13+)。",
                        status = if (Build.VERSION.SDK_INT < 33 || granted(context, Manifest.permission.POST_NOTIFICATIONS)) "Allowed" else "Not allowed",
                        actionLabel = if (Build.VERSION.SDK_INT < 33 || granted(context, Manifest.permission.POST_NOTIFICATIONS)) "Manage" else "Allow",
                        onAction = {
                            if (Build.VERSION.SDK_INT < 33 || granted(context, Manifest.permission.POST_NOTIFICATIONS)) openAppSettings()
                            else requestPermissions(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    )
                    PermissionVisualRow(
                        icon = Icons.Default.Settings,
                        title = "System Settings सुविधाएँ",
                        detail = "Brightness बदलने के लिए WRITE_SETTINGS (special access) और battery optimization exemption (optional) — दोनों सिर्फ़ आपकी मंज़ूरी से।",
                        status = if (Settings.System.canWrite(context)) "Allowed" else "Not allowed",
                        actionLabel = "Open",
                        onAction = {
                            try {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_WRITE_SETTINGS,
                                        Uri.parse("package:${context.packageName}")
                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            } catch (e: Exception) {
                                feedback = "Write Settings स्क्रीन नहीं खुल सकी।"
                            }
                        }
                    )
                    PermissionVisualRow(
                        icon = Icons.Default.BatteryChargingFull,
                        title = "Battery Optimization (Optional)",
                        detail = "Always Ready मोड में Android द्वारा ऐप बंद होने से बचाने के लिए — ज़रूरी नहीं।",
                        status = if (batteryOptimizationIgnored()) "Ignoring (Allowed)" else "Not excluded",
                        actionLabel = "Open",
                        onAction = {
                            try {
                                context.startActivity(
                                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            } catch (e: Exception) {
                                feedback = "Battery settings नहीं खुल सकीं।"
                            }
                        }
                    )
                }

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Data Flow & Privacy Policy (स्पष्ट भाषा में)",
                            color = MaterialTheme.colorScheme.onBackground,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "1. On-device data: Contacts (आपकी अनुमति से, केवल नाम-नंबर match के लिए), Memories/Yaadein, Notes, Chat history, Reminders, Scans और settings इसी फ़ोन की private app storage/SQLite में रहते हैं।\n\n" +
                            "2. Cloud AI: आपके चुने हुए provider (Gemini, DeepSeek या Custom) को आपका message, हाल की chat history, relevant saved memories और ज़रूरत पर web search context HTTPS से भेजा जाता है। Provider की अपनी privacy policy लागू होती है। जब Local Provider चुना हो या Local AI Only ON हो, तब कोई cloud AI request नहीं जाती।\n\n" +
                            "3. DREAM Personal AI (Local): GGUF model और आपकी बातें फ़ोन पर ही रहती हैं। Model import/download आपकी शुरुआत पर होता है और download URL/शर्तें आपकी ज़िम्मेदारी हैं।\n\n" +
                            "4. Permissions: हर permission सिर्फ़ उसी सुविधा के लिए, जब आप उसे माँगें। Emergency numbers और untrusted/memory-sourced नंबर कभी auto-call नहीं होते।\n\n" +
                            "5. आपका नियंत्रण: Settings से Local AI Only चालू करें, API Keys हटाएँ, Memories/Chat clear करें या backup export करें; Android Settings से permissions हमेशा वापस ले सकते हैं।",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp,
                        lineHeight = 15.sp
                    )
                }

                if (feedback.isNotBlank()) {
                    Text(
                        text = feedback,
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
                    ) {
                        Text("App Settings", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Button(
                        onClick = { openAppSettings() },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Text("System App Info", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun PermissionVisualRow(
    icon: ImageVector,
    title: String,
    detail: String,
    status: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    val allowed = status.startsWith("Allowed") || status.startsWith("Ignoring")
    val statusColor = if (allowed) {
        if (isDarkPremiumTheme()) NeonGreen else Color(0xFF0B8F63)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(17.dp))
            }
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = MaterialTheme.colorScheme.onBackground,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = status,
                        color = statusColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            OutlinedButton(
                onClick = onAction,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
            ) {
                Text(actionLabel, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = detail,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 9.sp,
            lineHeight = 13.sp,
            modifier = Modifier.padding(start = 40.dp)
        )
    }
}
