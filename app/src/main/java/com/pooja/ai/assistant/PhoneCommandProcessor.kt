package com.pooja.ai.assistant

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.SmsManager
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.google.gson.JsonParser
import com.pooja.ai.data.local.MemoryDao
import com.pooja.ai.data.local.MemoryEntity
import com.pooja.ai.data.local.NoteDao
import com.pooja.ai.data.local.NoteEntity
import com.pooja.ai.data.local.PoojaDatabase
import com.pooja.ai.data.local.ReminderDao
import com.pooja.ai.data.local.ReminderEntity
import com.pooja.ai.data.repository.ConversationRepository
import com.pooja.ai.data.settings.SettingsRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.pow

sealed class CommandOutcome {
    data class Reply(val text: String) : CommandOutcome()
    data class Confirm(val prompt: String, val action: PendingAction) : CommandOutcome()
}

sealed class PendingAction {
    data class Call(val displayName: String, val number: String) : PendingAction()
    data class SendSms(val displayName: String, val number: String, val body: String) : PendingAction()
    data class WhatsAppMessage(val displayName: String, val number: String?, val body: String) : PendingAction()
    class ClearMemories : PendingAction()
    class ClearNotes : PendingAction()
    class ClearChat : PendingAction()
}

/**
 * Understands natural Hindi/Hinglish voice/typed commands and executes real
 * Android actions. All work that needs confirmation returns [CommandOutcome.Confirm].
 * If nothing matches, returns null so the caller can use online/offline AI.
 */
class PhoneCommandProcessor(private val context: Context) {

    private data class ContactChoice(
        val kind: String, // "call" | "sms" | "whatsapp"
        val body: String,
        val options: List<Pair<String, String>>
    )

    companion object {
        private const val TARGET_TORCH = "torch"
        private const val TARGET_MUSIC = "music"
        private const val TARGET_BRIGHTNESS = "brightness"
        private const val TARGET_VOLUME = "volume"

        /** Remembers the last device controlled so follow-ups like "अब बंद कर दो" work. */
        private var lastDeviceTarget: String? = null

        /** Multi-contact disambiguation waiting for the user's next answer. */
        private var pendingChoice: ContactChoice? = null

        fun clearTransientState() {
            pendingChoice = null
        }
    }

    fun hasPendingChoice(): Boolean = pendingChoice != null

    fun clearPendingChoice() {
        pendingChoice = null
    }

    private val db by lazy { PoojaDatabase.getDatabase(context) }
    private val memoryDao: MemoryDao get() = db.memoryDao()
    private val noteDao: NoteDao get() = db.noteDao()
    private val reminderDao: ReminderDao get() = db.reminderDao()
    private val chatDao get() = db.chatMessageDao()

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun handle(rawInput: String): CommandOutcome? {
        val raw = stripWake(rawInput).trim()
        if (raw.isBlank()) return null
        val t = normalize(raw)

        // ---------- pending multi-contact choice from previous turn ----------
        val choice = pendingChoice
        if (choice != null) {
            pendingChoice = null
            val selected = CommandTextParser.resolveContactChoice(t, choice.options)
            if (selected != null) {
                return when (choice.kind) {
                    "call" -> CommandOutcome.Confirm(
                        "${selected.first} (${selected.second}) को कॉल लगाना है? हाँ या Confirm कहें।",
                        PendingAction.Call(selected.first, selected.second)
                    )
                    "sms" -> CommandOutcome.Confirm(
                        "${selected.first} (${selected.second}) को SMS भेजना है: \"${choice.body.take(80)}\"? हाँ या Confirm कहें।",
                        PendingAction.SendSms(selected.first, selected.second, choice.body)
                    )
                    else -> CommandOutcome.Confirm(
                        "${selected.first} (${selected.second}) को WhatsApp मैसेज तैयार करना है: \"${choice.body.take(80)}\"? हाँ या Confirm कहें।",
                        PendingAction.WhatsAppMessage(selected.first, selected.second, choice.body)
                    )
                }
            }
            if (containsAny(t, "रद्द", "cancel", "नहीं", "नही", "छोड़ो", "छोडो", "रहने दो", "मत करो")) {
                return CommandOutcome.Reply("ठीक है, रद्द कर दिया।")
            }
            // Otherwise treat the input as a fresh command.
        }

        // ---------- vague follow-ups for the last controlled device ----------
        if (lastDeviceTarget == TARGET_TORCH &&
            !containsExplicitTarget(t) &&
            t.length <= 32 &&
            containsAny(t, "बंद कर दो", "बंद करो", "बंद कर", "बुझा दो", "बुझा", "off कर दो", "turn off", "turn it off", "चालू कर दो", "चालू करो", "जला दो", "जला", "on कर दो", "turn on") &&
            !containsAny(t, "मत करो", "मत कर")
        ) {
            val wantsOff = containsAny(t, "बंद", "बुझा", "off")
            val wantsOn = containsAny(t, "चालू", "जला", "on", "turn on")
            if (wantsOff || wantsOn) {
                val result = TorchController.setTorch(context, wantsOn && !wantsOff)
                lastDeviceTarget = TARGET_TORCH
                return CommandOutcome.Reply(result.second)
            }
        }

        // ---------- explicit memory directives ----------
        val explicitMemory = MemoryHelper.extractExplicitMemory(rawInput)
        if (explicitMemory != null) {
            val saved = MemoryHelper.saveExplicitMemory(memoryDao, explicitMemory)
            return CommandOutcome.Reply(
                if (saved) "याद रख लिया! मैं इसे हमेशा याद रखूँगी।"
                else "यह बात मुझे पहले से याद है।"
            )
        }
        if (containsAny(t, "सारी यादें", "सभी यादें", "सारी memories", "clear memory", "memory साफ", "यादें मिटाओ", "यादें साफ")) {
            return CommandOutcome.Confirm(
                "क्या सच में सारी सेव की गई यादें हमेशा के लिए मिटा दूँ?",
                PendingAction.ClearMemories()
            )
        }
        if (containsAny(t, "चैट हिस्ट्री", "chat history", "चैट साफ", "चैट मिटाओ", "clear chat")) {
            return CommandOutcome.Confirm(
                "क्या चैट इतिहास साफ़ कर दूँ?",
                PendingAction.ClearChat()
            )
        }
        if (containsAny(t, "सारे नोट्स", "सभी नोट्स", "नोट्स मिटाओ", "नोट्स साफ", "clear notes") &&
            containsAny(t, "मिटाओ", "साफ", "clear", "delete", "हटाओ")
        ) {
            return CommandOutcome.Confirm(
                "क्या सारे नोट्स मिटा दूँ?",
                PendingAction.ClearNotes()
            )
        }

        // ---------- memory search / recall ----------
        if (containsAny(t, "याद है", "यादें बताओ", "मेरी यादें", "क्या याद", "do you remember", "what do you remember", "याद क्या है")) {
            val memories = withContext(Dispatchers.IO) { memoryDao.getAllMemoriesOnce() }
            if (memories.isEmpty()) return CommandOutcome.Reply("अभी तक आपने मुझे कोई खास बात याद रखने के लिए नहीं कही है।")
            val query = t
                .replace("क्या तुम्हें", " ").replace("तुम्हें", " ").replace("क्या", " ")
                .replace("याद है", " ").replace("do you remember", " ").replace("remember", " ")
                .replace("याद", " ").replace("है", " ").replace("?", " ").trim()
            if (query.length >= 2) {
                val filtered = memories.filter {
                    it.title.lowercase().contains(query) || it.content.lowercase().contains(query)
                }
                if (filtered.isNotEmpty()) {
                    val list = filtered.take(5).joinToString("\n") { "• ${it.content}" }
                    return CommandOutcome.Reply("हाँ, मुझे याद है:\n$list")
                }
            }
            val recent = memories.take(5).joinToString("\n") { "• ${it.content}" }
            return CommandOutcome.Reply("मुझे ये बातें याद हैं:\n$recent")
        }

        // ---------- UI/offline capability guide ----------
        if (containsAny(t, "कौन कौन से काम", "कौन-कौन से काम", "क्या कर सकती हो", "क्या कर सकती है", "offline में क्या", "इंटरनेट बंद") &&
            !containsAny(t, "weather", "मौसम")
        ) {
            return CommandOutcome.Reply(OfflineResponder.OFFLINE_CAPABILITY_LIST)
        }

        // ---------- time / date / battery / network / calculator ----------
        if (containsAny(t, "समय क्या", "क्या समय", "टाइम क्या", "what time", "time क्या") ||
            t == "समय" || t == "time" || t.contains("बजे क्या")
        ) {
            val fmt = SimpleDateFormat("h:mm a", Locale.US)
            return CommandOutcome.Reply("अभी समय ${fmt.format(Date())} है।")
        }
        if (containsAny(t, "आज की तारीख", "आज कौन सी तारीख", "date क्या", "what date", "आज क्या दिन", "what day") ||
            t == "तारीख" || t == "date"
        ) {
            val fmt = SimpleDateFormat("EEEE, d MMMM yyyy", Locale("hi", "IN"))
            return CommandOutcome.Reply("आज ${fmt.format(Date())} है।")
        }
        if (containsAny(t, "battery", "बैटरी") &&
            !containsAny(t, "settings", "सेटिंग", "optimization", "saver", "सेविंग", "बचा", "बचाने")
        ) {
            return CommandOutcome.Reply(readBatteryStatus())
        }
        if (containsAny(t, "मेरी लोकेशन", "मेरा लोकेशन", "लोकेशन बताओ", "कहाँ हूँ", "कहां हूं", "कहा हूँ", "कहाँ हूं", "where am i", "current location", "my location")) {
            return CommandOutcome.Reply(readLocationReply())
        }
        if (containsAny(t, "इंटरनेट चालू", "इंटरनेट है", "network status", "नेटवर्क", "online हूँ", "internet connection") &&
            !containsAny(t, "खोल", "settings")
        ) {
            val online = isOnline()
            return CommandOutcome.Reply(if (online) "जी, इंटरनेट चालू है और Online Mode उपलब्ध है।" else "अभी इंटरनेट बंद है, मैं Offline Mode में हूँ।")
        }
        handleCalculator(t)?.let { return CommandOutcome.Reply(it) }

        // ---------- flashlight ----------
        if (containsAny(t, "टॉर्च", "torch", "flashlight", "फ्लैशलाइट") || (t.contains("लाइट") && containsAny(t, "जला", "बंद", "चालू", "on", "off") && !t.contains("brightness"))) {
            val wantsOff = containsAny(t, "बंद", "बुझा", "off", "बुझ", "हटा")
            val wantsOn = containsAny(t, "जला", "चालू", "on", "ऑन", "start")
            val wantsToggle = containsAny(t, "toggle", "बदलो", "उलटा", "पलट")
            if (!wantsOff && !wantsOn && !wantsToggle) {
                return CommandOutcome.Reply("टॉर्च चालू करने के लिए कहिए 'टॉर्च जला दो', बंद करने के लिए 'टॉर्च बंद करो'।")
            }
            val result = if (wantsToggle && !wantsOff && !wantsOn) {
                TorchController.toggle(context)
            } else {
                TorchController.setTorch(context, wantsOn && !wantsOff)
            }
            lastDeviceTarget = TARGET_TORCH
            return CommandOutcome.Reply(result.second)
        }

        // ---------- volume ----------
        if (containsAny(t, "आवाज़", "आवाज", "volume", "वॉल्यूम", "साउंड")) {
            val volumeOutcome = handleVolume(t)
            if (volumeOutcome != null) {
                lastDeviceTarget = TARGET_VOLUME
                return CommandOutcome.Reply(volumeOutcome)
            }
        }

        // ---------- brightness ----------
        if (containsAny(t, "brightness", "ब्राइटनेस", "चमक") &&
            !containsAny(t, "settings", "सेटिंग", "सेटिंग्स")
        ) {
            lastDeviceTarget = TARGET_BRIGHTNESS
            return CommandOutcome.Reply(handleBrightness(t))
        }

        // ---------- YouTube / video playback controls ----------
        if (containsAny(t, "youtube", "यूट्यूब", "यूट्युब") ||
            (containsAny(t, "वीडियो", "video") &&
                containsAny(t, "pause", "play", "resume", "रोको", "रोक", "चलाओ", "चालू", "बंद", "देखो", "खोज"))
        ) {
            return CommandOutcome.Reply(handleYouTube(raw, t))
        }

        // ---------- music ----------
        val musicFollowUp = lastDeviceTarget == TARGET_MUSIC &&
            !containsExplicitTarget(t) &&
            t.length <= 32 &&
            containsAny(t, "बंद कर दो", "रोक दो", "pause", "stop", "फिर से चला", "चालू कर दो", "अगला", "पिछला")
        if (isMusicCommand(t) || musicFollowUp) {
            lastDeviceTarget = TARGET_MUSIC
            return CommandOutcome.Reply(handleMusic(raw, t))
        }

        // ---------- WhatsApp / SMS / Call ----------
        if (containsAny(t, "whatsapp", "व्हाट्सएप", "वाट्सएप", "व्हाट्सऐप") &&
            containsAny(t, "मैसेज", "मेसेज", "message", "भेजो", "भेज", "लिखो", "draft", "करो")
        ) {
            return handleWhatsApp(t)
        }
        if (containsAny(t, "मैसेज", "मेसेज", "message", "sms", "एसएमएस") &&
            containsAny(t, "भेजो", "भेज", "करो", "कर दो", "लिखो", "draft", "send")
        ) {
            return handleSms(t)
        }
        if (containsAny(t, "कॉल", "call", "डायल", "dial") ||
            (containsAny(t, "फोन", "phone") && containsAny(t, "लगाओ", "मिलाओ", "करो", "कर दो"))
        ) {
            return handleCall(t)
        }

        // ---------- alarm / timer / reminder / calendar ----------
        if (containsAny(t, "अलार्म", "alarm", "उठाना", "जगाना", "wake me")) {
            return handleAlarm(t)
        }
        if (containsAny(t, "टाइमर", "timer")) {
            return handleTimer(t)
        }
        if (containsAny(t, "रिमाइंडर", "reminder", "याद दिलाना", "याद दिलाओ", "remind me")) {
            return handleReminder(raw, t)
        }
        if (containsAny(t, "calendar", "कैलेंडर", "इवेंट", "event", "मीटिंग", "meeting")) {
            return handleCalendar(raw, t)
        }

        // ---------- notes ----------
        if (containsAny(t, "नोट", "note", "नोट्स", "notes")) {
            handleNotes(raw, t)?.let { return CommandOutcome.Reply(it) }
        }

        // ---------- navigation / maps ----------
        if (containsAny(t, "maps", "मैप्स", "नक्शा", "रास्ता", "नेविगेट", "navigation", "कैसे जाऊँ", "कैसे जाऊं", "रास्ता बताओ")) {
            return CommandOutcome.Reply(handleMaps(raw, t))
        }

        // ---------- screenshot ----------
        if (containsAny(t, "स्क्रीनशॉट", "screenshot", "screen shot")) {
            return CommandOutcome.Reply(
                "Android की सुरक्षा नीतियों के कारण मैं अपने आप screenshot नहीं ले सकती। " +
                    "फोन में Power + Volume Down बटन एक साथ दबाएँ, या Quick Settings से Screenshot चुनें।"
            )
        }

        // ---------- system settings ----------
        handleSettings(t)?.let { return CommandOutcome.Reply(it) }

        // ---------- weather (online) ----------
        if (containsAny(t, "मौसम", "weather", "तापमान", "temperature", "बारिश", "गर्मी", "ठंड")) {
            return CommandOutcome.Reply(fetchWeatherReply())
        }

        // ---------- open apps ----------
        if (isOpenCommand(t)) {
            handleAppLaunch(raw, t)?.let { return CommandOutcome.Reply(it) }
        }

        return null
    }

    suspend fun executePending(action: PendingAction): String {
        return when (action) {
            is PendingAction.Call -> executeCall(action)
            is PendingAction.SendSms -> executeSms(action)
            is PendingAction.WhatsAppMessage -> executeWhatsApp(action)
            is PendingAction.ClearMemories -> {
                withContext(Dispatchers.IO) { memoryDao.clearAllMemories() }
                "सारी यादें साफ हो गईं।"
            }
            is PendingAction.ClearNotes -> {
                withContext(Dispatchers.IO) { noteDao.clearAllNotes() }
                "सारे नोट्स साफ हो गए।"
            }
            is PendingAction.ClearChat -> {
                withContext(Dispatchers.IO) {
                    ConversationRepository(db, SettingsRepository(context)).clearAll()
                }
                "चैट इतिहास साफ हो गया।"
            }
        }
    }

    // =========================== helpers ===========================

    private fun normalize(input: String): String =
        input.lowercase(Locale("hi", "IN"))
            .replace("\u200c", "")
            .replace("\u200d", "")
            .replace(Regex("[।!?,\"']"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun stripWake(input: String): String {
        var text = input.trim()
        val wakePrefixes = listOf(
            "hey dream", "hey dream ai", "ok dream", "okay dream", "hello dream", "hi dream",
            "सुनो ड्रीम", "हे ड्रीम", "अरे ड्रीम", "ड्रीम सुनो", "ड्रीम", "dream ai", "dream",
            "hey pooja", "ok pooja", "okay pooja", "hello pooja", "hi pooja",
            "सुनो पूजा", "हे पूजा", "अरे पूजा", "पूजा सुनो", "पूजा",
            "pooja", "hey puja", "suno pooja"
        )
        var changed = true
        while (changed) {
            changed = false
            val lower = text.lowercase()
            for (prefix in wakePrefixes) {
                if (lower.startsWith(prefix)) {
                    text = text.substring(prefix.length).trimStart(' ', ',', ':', '-', '।')
                    changed = true
                    break
                }
            }
        }
        return text
    }

    private fun containsAny(t: String, vararg keys: String): Boolean = keys.any { t.contains(it) }

    private fun containsExplicitTarget(t: String): Boolean = containsAny(
        t, "टॉर्च", "torch", "flashlight", "फ्लैशलाइट", "लाइट", "light",
        "गाना", "गाने", "song", "music", "म्यूजिक", "संगीत", "वीडियो", "video",
        "youtube", "यूट्यूब", "यूट्युब", "whatsapp", "व्हाट्सएप", "वाट्सएप",
        "sms", "एसएमएस", "मैसेज", "मेसेज", "message", "कॉल", "call",
        "brightness", "ब्राइटनेस", "चमक", "आवाज", "आवाज़", "volume", "वॉल्यूम",
        "settings", "सेटिंग", "सेटिंग्स", "wifi", "वाईफाई", "bluetooth", "ब्लूटूथ"
    )

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun launch(intent: Intent): Boolean {
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun launchFirst(vararg intents: Intent): Boolean {
        for (intent in intents) {
            if (launch(intent)) return true
        }
        return false
    }

    fun isOnline(): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } catch (e: Exception) {
            false
        }
    }

    private fun readBatteryStatus(): String {
        return try {
            val intent = context.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
            if (level < 0 || scale <= 0) return "बैटरी की जानकारी उपलब्ध नहीं है।"
            val pct = (level * 100) / scale
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL || plugged != 0
            if (charging) "फोन की बैटरी $pct% है और चार्ज हो रही है।"
            else "फोन की बैटरी $pct% है।"
        } catch (e: Exception) {
            "बैटरी की जानकारी नहीं मिल सकी।"
        }
    }

    private fun handleCalculator(t: String): String? {
        val mathKeywords = containsAny(t, "calculate", "calculator", "कैलकुलेट", "गणना", "कितना होगा", "कितने होते", "बराबर", "plus", "minus", "multiply", "divide", "प्लस", "माइनस", "गुणा", "भाग", "प्रतिशत", "percent")
        val percentPattern1 = Regex("(\\d+(?:\\.\\d+)?)\\s*(?:%|प्रतिशत|percent)\\s*(?:of|का)\\s*(\\d+(?:\\.\\d+)?)").find(t)
        if (percentPattern1 != null) {
            val p = percentPattern1.groupValues[1].toDoubleOrNull()
            val n = percentPattern1.groupValues[2].toDoubleOrNull()
            if (p != null && n != null) return "उत्तर: ${formatNumber(p * n / 100.0)}"
        }
        val percentPattern2 = Regex("(\\d+(?:\\.\\d+)?)\\s*का\\s*(\\d+(?:\\.\\d+)?)\\s*(?:%|प्रतिशत|percent)").find(t)
        if (percentPattern2 != null) {
            val n = percentPattern2.groupValues[1].toDoubleOrNull()
            val p = percentPattern2.groupValues[2].toDoubleOrNull()
            if (n != null && p != null) return "उत्तर: ${formatNumber(p * n / 100.0)}"
        }
        var expr = t
            .replace("जोड़ो", "+").replace("जोड़", "+").replace("प्लस", "+").replace("plus", "+")
            .replace("घटाओ", "-").replace("घटा", "-").replace("माइनस", "-").replace("minus", "-")
            .replace("गुणा", "*").replace("guna", "*").replace("multiply", "*").replace("इनटू", "*")
            .replace("भाग", "/").replace("divide", "/").replace("बटा", "/")
            .replace("पावर", "^").replace("power", "^").replace("घात", "^")
        expr = expr.replace(Regex("(?<=\\d)\\s*[x×]\\s*(?=\\d)"), "*")
        val candidates = Regex("[0-9+\\-*/%^().\\s]+").findAll(expr)
            .map { it.value.trim() }
            .filter { it.any { c -> c.isDigit() } && it.any { c -> c in "+-*/%^" } }
            .sortedByDescending { it.length }
            .toList()
        val longest = candidates.firstOrNull() ?: return null
        if (!mathKeywords && longest.length < 3) return null
        val result = MathExpressionEvaluator(longest).evaluate() ?: return null
        return "उत्तर: ${formatNumber(result)}"
    }

    private fun formatNumber(value: Double): String {
        if (value.isNaN() || value.isInfinite()) return "अमान्य"
        return if (kotlin.math.abs(value - value.toLong()) < 1e-9) {
            value.toLong().toString()
        } else {
            String.format(Locale.US, "%.4f", value).trimEnd('0').trimEnd('.')
        }
    }

    private fun getLocationOrNull(): Pair<Double, Double>? {
        return try {
            if (hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
                hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
            ) {
                val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
                val providers = listOf(
                    LocationManager.GPS_PROVIDER,
                    LocationManager.NETWORK_PROVIDER,
                    LocationManager.PASSIVE_PROVIDER
                )
                var best: Pair<Double, Double>? = null
                var bestTime = 0L
                for (provider in providers) {
                    try {
                        val loc = lm.getLastKnownLocation(provider) ?: continue
                        if (loc.time >= bestTime) {
                            bestTime = loc.time
                            best = Pair(loc.latitude, loc.longitude)
                        }
                    } catch (e: Exception) {
                        // try next provider
                    }
                }
                best
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun readLocationReply(): String {
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) &&
            !hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
        ) {
            return "आपकी लोकेशन बताने के लिए Settings > Permissions में Location अनुमति दें।"
        }
        val loc = getLocationOrNull()
            ?: return "अभी आपकी लोकेशन नहीं मिल सकी। कृपया फोन की Location/GPS चालू करें और फिर पूछें।"
        return "आपकी वर्तमान लोकेशन लगभग अक्षांश ${String.format(Locale.US, "%.4f", loc.first)}, " +
            "देशांतर ${String.format(Locale.US, "%.4f", loc.second)} है।"
    }

    private fun handleVolume(t: String): String? {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val minVol = if (Build.VERSION.SDK_INT >= 28) am.getStreamMinVolume(AudioManager.STREAM_MUSIC) else 0
        return try {
            val current = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val percentMatch = Regex("(\\d{1,3})\\s*(?:%|प्रतिशत|percent)").find(t)
            val plainNumber = Regex("(?:volume|वॉल्यूम|आवाज़|आवाज)\\s*(\\d{1,3})\\b").find(t)
            val newVolume: Int = when {
                containsAny(t, "म्यूट", "mute", "चुप") || (t.contains("आवाज़") && t.contains("बंद")) -> 0
                containsAny(t, "फुल", "full", "max", "पूरी", "ज़्यादा से ज़्यादा") && !containsAny(t, "कम", "down", "बढ़ा") -> maxVol
                percentMatch != null -> {
                    val pct = percentMatch.groupValues[1].toIntOrNull()?.coerceIn(0, 100) ?: return null
                    minVol + ((maxVol - minVol) * pct + 50) / 100
                }
                plainNumber != null -> {
                    val valNum = plainNumber.groupValues[1].toIntOrNull() ?: return null
                    if (valNum <= 100 && !containsAny(t, "स्टेप")) {
                        minVol + ((maxVol - minVol) * valNum.coerceIn(0, 100) + 50) / 100
                    } else {
                        valNum.coerceIn(minVol, maxVol)
                    }
                }
                containsAny(t, "कम", "धीमा", "down", "decrease", "घटा") -> (current - 2).coerceAtLeast(minVol)
                containsAny(t, "बढ़ा", "तेज़", "तेज", "up", "increase", "ज्यादा") -> (current + 2).coerceAtMost(maxVol)
                else -> return null
            }
            am.setStreamVolume(AudioManager.STREAM_MUSIC, newVolume, 0)
            val pct = if (maxVol > 0) (newVolume * 100) / maxVol else 0
            if (newVolume == 0) "आवाज़ Mute कर दी है।" else "आवाज़ $pct% कर दी है।"
        } catch (e: SecurityException) {
            "आवाज़ बदलने की अनुमति नहीं मिली (शायद Do Not Disturb चालू है)।"
        } catch (e: Exception) {
            "आवाज़ बदलने में समस्या आई।"
        }
    }

    private fun handleBrightness(t: String): String {
        return try {
            if (!Settings.System.canWrite(context)) {
                launch(
                    Intent(
                        Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        Uri.parse("package:${context.packageName}")
                    )
                )
                return "Brightness बदलने के लिए Settings में DREAM AI को 'Modify system settings' की अनुमति दें। मैंने अनुमति पेज खोलने की कोशिश की है।"
            }
            val current = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
            val percentMatch = Regex("(\\d{1,3})\\s*(?:%|प्रतिशत|percent)").find(t)
            val newValue: Int = when {
                percentMatch != null -> {
                    val pct = percentMatch.groupValues[1].toIntOrNull()?.coerceIn(1, 100) ?: return "Brightness प्रतिशत समझ नहीं आया।"
                    (pct * 255 + 50) / 100
                }
                containsAny(t, "कम", "धीमा", "down", "decrease", "घटा") -> (current - 35).coerceAtLeast(5)
                containsAny(t, "बढ़ा", "तेज़", "तेज", "up", "increase", "फुल", "full", "max") -> (current + 35).coerceAtMost(255)
                else -> return "Brightness बदलने के लिए कहिए 'brightness 50%' या 'brightness बढ़ा दो'।"
            }.coerceIn(1, 255)
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, newValue)
            "Brightness ${(newValue * 100 + 127) / 255}% कर दी है।"
        } catch (e: Exception) {
            "Brightness बदलने में समस्या आई।"
        }
    }

    private fun isPackageInstalled(pkg: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= 33) {
                context.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(pkg, 0)
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun mediaKey(code: Int) {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        } catch (e: Exception) {
            // ignore
        }
    }

    private fun handleYouTube(raw: String, t: String): String {
        val isYouTubeMusic = containsAny(
            t, "youtube music", "यूट्यूब म्यूजिक", "यूट्यूब संगीत", "yt music", "यूट्यूब म्यूज़िक"
        )
        val mentionsYouTube = containsAny(t, "youtube", "यूट्यूब", "यूट्युब")
        val videoControl = containsAny(t, "वीडियो", "video") && !mentionsYouTube

        // Pause / Resume / Play controls for whatever media (YouTube video) is active.
        if (!containsAny(t, "खोज", "search", "खोलो", "open", "देखो")) {
            if (containsAny(t, "pause", "रोको", "रोक", "बंद करो", "बंद कर")) {
                mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
                return "वीडियो Pause करने का निर्देश भेजा है।"
            }
            if (containsAny(t, "resume", "continue", "फिर से चला", "फिर चला", "चालू करो", "चालू कर")) {
                mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
                return "वीडियो Resume करने का निर्देश भेजा है।"
            }
        }
        if (videoControl && containsAny(t, "चलाओ", "play", "देखो")) {
            mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            return "वीडियो Play करने का निर्देश भेजा है।"
        }

        val urlRegex = Regex("(https?://\\S+|(?:www\\.)?youtube\\.com/\\S+|youtu\\.be/\\S+)")
        val url = urlRegex.find(raw)?.value
        if (url != null) {
            val fixed = if (url.startsWith("http")) url else "https://$url"
            val pkg = if (isYouTubeMusic) "com.google.android.apps.youtube.music" else "com.google.android.youtube"
            val ok = if (isPackageInstalled(pkg)) {
                launchFirst(
                    Intent(Intent.ACTION_VIEW, Uri.parse(fixed)).setPackage(pkg),
                    Intent(Intent.ACTION_VIEW, Uri.parse(fixed))
                )
            } else {
                launch(Intent(Intent.ACTION_VIEW, Uri.parse(fixed)))
            }
            return if (ok) "YouTube link खोल रही हूँ।" else "Link खोलने में समस्या आई।"
        }

        var query = t
        val removeWords = listOf(
            "youtube music", "youtube", "यूट्यूब", "यूट्युब", "music", "म्यूजिक", "म्यूज़िक", "संगीत",
            "खोलो", "खोल", "open", "और", "search", "खोजो", "खोज", "ढूंढो", "ढूंढ",
            "के गाने", "के गीत", "के वीडियो", "गाने", "गीत", "गाना", "play", "चलाओ", "चला", "लगाओ",
            "दो", "पर", "में", "पे", "वीडियो", "video", "देखना", "देखो", "करो", "कुछ", "अच्छा", "अच्छे",
            "जरा", "पूजा", "pooja", "song", "songs", "प्लीज़", "please"
        )
        for (word in removeWords) query = query.replace(word, " ")
        query = query.replace(Regex("\\s+"), " ").trim(' ', '-', ':', '।')

        val pkg = if (isYouTubeMusic) "com.google.android.apps.youtube.music" else "com.google.android.youtube"
        val installed = isPackageInstalled(pkg)
        if (query.isBlank()) {
            if (!installed) {
                val web = if (isYouTubeMusic) "https://music.youtube.com" else "https://m.youtube.com"
                val ok = launch(Intent(Intent.ACTION_VIEW, Uri.parse(web)))
                return if (ok) {
                    "YouTube app इंस्टॉल नहीं है, इसलिए browser में YouTube खोल रही हूँ।"
                } else {
                    "YouTube इस फोन में नहीं मिला।"
                }
            }
            val ok = launch(
                context.packageManager.getLaunchIntentForPackage(pkg)
                    ?: Intent(Intent.ACTION_VIEW, Uri.parse(if (isYouTubeMusic) "https://music.youtube.com" else "https://m.youtube.com"))
            )
            return if (ok) "YouTube खोल रही हूँ।" else "YouTube खोलने में समस्या आई।"
        }

        val encoded = URLEncoder.encode(query, "UTF-8")
        val searchUrl = if (isYouTubeMusic) {
            "https://music.youtube.com/search?q=$encoded"
        } else {
            "https://www.youtube.com/results?search_query=$encoded"
        }
        if (!installed) {
            val ok = launch(Intent(Intent.ACTION_VIEW, Uri.parse(searchUrl)))
            return if (ok) {
                "YouTube app इंस्टॉल नहीं है। Browser में '$query' की YouTube खोज खोल रही हूँ — Play दबाकर चलाइए।"
            } else {
                "YouTube app और browser दोनों उपलब्ध नहीं मिले।"
            }
        }
        val ok = launchFirst(
            Intent(Intent.ACTION_VIEW, Uri.parse(searchUrl)).setPackage(pkg),
            Intent(Intent.ACTION_VIEW, Uri.parse(searchUrl))
        )
        // Public YouTube/YouTube Music APIs do not permit silent auto-play from a query.
        // We open the real search results and state the limitation honestly.
        return if (ok) {
            "YouTube पर '$query' की खोज खोल दी है — पहला वीडियो/गाना चुनकर Play दबाइए। (YouTube की सुरक्षा नीति के कारण सीधा auto-play संभव नहीं है।)"
        } else {
            "YouTube खोलने में समस्या आई।"
        }
    }

    private fun isMusicCommand(t: String): Boolean {
        val mentionsMusic = containsAny(t, "गाना", "गाने", "गीत", "song", "music", "म्यूजिक", "म्यूज़िक", "संगीत")
        if (mentionsMusic) return true
        return containsAny(
            t, "play pause", "pause", "resume", "next song", "previous song",
            "अगला गाना", "पिछला गाना", "गाना बंद", "music बंद", "म्यूजिक बंद"
        )
    }

    private suspend fun handleMusic(raw: String, t: String): String {
        val wantsSearchOnly = containsAny(t, "search", "खोज", "ढूंढ", "find")
        val localOnly = containsAny(t, "local", "लोकल", "फोन में", "offline", "ऑफलाइन")
        val asksToPlaySomething = containsAny(
            t, "बजाओ", "बजा", "चलाओ", "चला", "लगाओ", "सुनाओ", "play", "search", "खोज", "खोलो", "खोल"
        )

        val pauseWanted = containsAny(t, "pause", "रोको", "रोक", "बंद करो", "बंद कर", "stop", "म्यूजिक बंद", "गाना बंद", "बंद कर दो")
        val resumeWanted = containsAny(t, "resume", "continue", "फिर से चला", "फिर चला", "चालू करो", "चालू कर", "start", "play again")
        val nextWanted = containsAny(t, "next", "अगला", "अगले")
        val prevWanted = containsAny(t, "previous", "पिछला", "पिछले", "back")

        if (pauseWanted && !asksToPlaySomething) {
            val pausedLocal = LocalMusicPlayer.pause()
            mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
            return if (pausedLocal) "गाना Pause कर दिया है।" else "गाना Pause करने का निर्देश भेजा है।"
        }
        if (nextWanted && !asksToPlaySomething) {
            if (LocalMusicPlayer.hasSession()) {
                val title = withContext(Dispatchers.IO) { LocalMusicPlayer.next(context) }
                if (title != null) return "अगला गाना चला रही हूँ: $title"
            }
            mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            return "अगला गाना लगाने का निर्देश भेजा है।"
        }
        if (prevWanted && !asksToPlaySomething) {
            if (LocalMusicPlayer.hasSession()) {
                val title = withContext(Dispatchers.IO) { LocalMusicPlayer.previous(context) }
                if (title != null) return "पिछला गाना चला रही हूँ: $title"
            }
            mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            return "पिछला गाना लगाने का निर्देश भेजा है।"
        }
        if (resumeWanted && !asksToPlaySomething) {
            if (LocalMusicPlayer.resume()) return "गाना Resume कर रही हूँ।"
            mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            return "गाना Resume करने का निर्देश भेजा है।"
        }

        var query = t
        val removeWords = listOf(
            "पूजा", "pooja", "ज़रा", "जरा", "जरूर", "कोई", "कोई भी", "अच्छा", "अच्छी", "अच्छे", "प्लीज़", "please",
            "गाना", "गाने", "गीत", "song", "songs", "music", "म्यूजिक", "म्यूज़िक", "संगीत",
            "play", "चला", "चलाओ", "चला दो", "लगाओ", "लगा", "बजाओ", "बजा", "सुनाओ", "सुनो", "दो", "करो",
            "local", "लोकल", "फोन", "में", "से", "search", "खोजो", "खोज", "ढूंढो", "ढूंढ",
            "offline", "ऑफलाइन", "और", "कुछ", "एक", "पर", "पे", "हिंदी", "हिन्दी", "hindi"
        )
        for (word in removeWords) query = query.replace(word, " ")
        query = query.replace(Regex("\\s+"), " ").trim(' ', '-', ':', '।')

        if (!hasAudioPermission()) {
            if (localOnly || wantsSearchOnly) {
                return "Local गाने खोजने/बजाने के लिए Settings > Permissions में Music/Audio permission दें।"
            }
            val ok = openMusicApp()
            return if (ok) {
                "Music/Audio permission नहीं है, इसलिए Music Player खोल रही हूँ। Local गाने सीधे बजाने के लिए Settings में Music permission दें।"
            } else {
                "Local गाने के लिए Music/Audio permission चाहिए।"
            }
        }

        val results = withContext(Dispatchers.IO) { searchLocalMusic(query.ifBlank { "" }, 50) }
        if (wantsSearchOnly) {
            if (results.isEmpty()) {
                return if (query.isBlank()) "फोन में कोई local गाना नहीं मिला।"
                else "फोन में '$query' नाम का कोई local गाना नहीं मिला।"
            }
            val list = results.take(5).joinToString("\n") { "• ${it.first} — ${it.second}" }
            return "Local गाने मिले:\n$list"
        }
        if (results.isEmpty()) {
            if (localOnly) {
                return if (query.isBlank()) "फोन में कोई local गाना नहीं मिला।"
                else "फोन में '$query' नाम का कोई local गाना नहीं मिला।"
            }
            if (isOnline()) {
                val ytQuery = query.ifBlank { "hindi songs" }
                return handleYouTube("youtube $ytQuery", "youtube $ytQuery")
            }
            return if (query.isBlank()) "फोन में कोई local गाना नहीं मिला और इंटरनेट भी बंद है।"
            else "फोन में '$query' नाम का गाना नहीं मिला और इंटरनेट भी बंद है।"
        }

        val tracks = results.map { item ->
            MusicTrack(
                title = item.first,
                artist = item.second,
                uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, item.third)
            )
        }
        val played = withContext(Dispatchers.IO) { LocalMusicPlayer.play(context, tracks, 0) }
        if (played != null) {
            return "गाना चला रही हूँ: $played"
        }
        // Fallback: hand the track URI to the system music player.
        val top = results.first()
        val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, top.third)
        val playIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "audio/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return if (launch(playIntent)) {
            "गाना चला रही हूँ: ${top.first} — ${top.second}"
        } else {
            val ok = openMusicApp()
            if (ok) "गाना मिला: ${top.first}, लेकिन default player ने सीधे नहीं खोला — Music Player खोल रही हूँ।"
            else "गाना चलाने में समस्या आई।"
        }
    }

    private fun hasAudioPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= 33) hasPermission(Manifest.permission.READ_MEDIA_AUDIO)
        else hasPermission(Manifest.permission.READ_EXTERNAL_STORAGE)

    private fun searchLocalMusic(query: String, limit: Int): List<Triple<String, String, Long>> {
        val results = mutableListOf<Triple<String, String, Long>>()
        return try {
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST
            )
            val selection: String
            val args: Array<String>?
            if (query.isBlank()) {
                selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
                args = null
            } else {
                selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND (${MediaStore.Audio.Media.TITLE} LIKE ? OR ${MediaStore.Audio.Media.ARTIST} LIKE ? OR ${MediaStore.Audio.Media.ALBUM} LIKE ?)"
                args = arrayOf("%$query%", "%$query%", "%$query%")
            }
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                args,
                "${MediaStore.Audio.Media.TITLE} ASC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                while (cursor.moveToNext() && results.size < limit) {
                    val id = cursor.getLong(idCol)
                    val title = cursor.getString(titleCol) ?: "Unknown"
                    val artist = cursor.getString(artistCol) ?: "Unknown Artist"
                    results.add(Triple(title, artist, id))
                }
            }
            results
        } catch (e: Exception) {
            results
        }
    }

    private fun openMusicApp(): Boolean {
        val selector = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)
        val playStoreish = Intent(Intent.ACTION_VIEW).setType("audio/*")
        return launchFirst(selector, playStoreish)
    }

    private fun findPhoneNumberInMessage(t: String): String? =
        CommandTextParser.findPhoneNumberInMessage(t)

    private suspend fun loadContactRows(): List<ContactPhoneRow> {
        if (!hasPermission(Manifest.permission.READ_CONTACTS)) return emptyList()
        return withContext(Dispatchers.IO) {
            val rows = ArrayList<ContactPhoneRow>()
            try {
                val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
                val projection = arrayOf(
                    ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                )
                context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                    val nameCol = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                    val numberCol = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idCol)
                        val name = cursor.getString(nameCol)?.trim().orEmpty()
                        val number = cursor.getString(numberCol)?.trim().orEmpty()
                        if (name.isBlank()) continue
                        val digits = number.filter { it.isDigit() }
                        if (digits.length < 3) continue
                        rows.add(ContactPhoneRow(id, name, number))
                    }
                }
            } catch (e: Exception) {
                // Return whatever was collected; caller reports not found honestly.
            }
            rows
        }
    }

    private suspend fun lookupRecipients(nameQuery: String): List<Pair<String, String>> {
        val queryText = nameQuery.trim()
        if (queryText.isBlank()) return emptyList()
        val rows = loadContactRows()
        return when (val resolved = ContactMatcher.resolve(queryText, rows)) {
            is ContactResolution.Unique -> listOf(resolved.displayName to resolved.number)
            is ContactResolution.Ambiguous -> resolved.options
            is ContactResolution.None -> {
                // Fallback: relation saved in memory (e.g. "पत्नी का नाम / नंबर").
                val memories = withContext(Dispatchers.IO) {
                    try { memoryDao.searchMemories(queryText) } catch (e: Exception) { emptyList() }
                }
                for (memory in memories) {
                    val number = Regex("(?:\\+?91[\\s-]?)?[6-9]\\d{9}").find(memory.content)?.value
                    if (number != null) return listOf(memory.title to number)
                    val nameMatch = Regex("(?:नाम|name)\\s*(?:है|is)?\\s*[:\\-]?\\s*([\\p{L}\\s]{2,40})").find(memory.content)
                    val name = nameMatch?.groupValues?.getOrNull(1)?.trim()
                    if (!name.isNullOrBlank()) {
                        val second = ContactMatcher.resolve(name, rows)
                        when (second) {
                            is ContactResolution.Unique -> return listOf(second.displayName to second.number)
                            is ContactResolution.Ambiguous -> return second.options
                            is ContactResolution.None -> Unit
                        }
                    }
                }
                emptyList()
            }
        }
    }

    private sealed class ContactTarget {
        data class DirectNumber(val number: String) : ContactTarget()
        data class Unique(
            val displayName: String,
            val number: String,
            val fromMemory: Boolean
        ) : ContactTarget()
        data class Ambiguous(val options: List<Pair<String, String>>) : ContactTarget()
        data class MissingPermission(val permanentlyDenied: Boolean) : ContactTarget()
        data class NotFound(val hadPermission: Boolean) : ContactTarget()
    }

    private suspend fun requestContactsPermission(): String {
        var requestId = 0L
        return try {
            val deferred = CompletableDeferred<String>()
            requestId = ContactsPermissionBridge.register { result ->
                if (!deferred.isCompleted) deferred.complete(result)
            }
            val intent = ContactsPermissionActivity.intent(context, requestId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (!launch(intent)) {
                ContactsPermissionBridge.reset(requestId)
                return "LAUNCH_FAILED"
            }
            withTimeoutOrNull(120_000L) { deferred.await() } ?: run {
                ContactsPermissionBridge.reset(requestId)
                "CANCELLED"
            }
        } catch (e: Exception) {
            ContactsPermissionBridge.reset(requestId)
            "CANCELLED"
        }
    }

    /**
     * Resolves a spoken/typed name or number. If READ_CONTACTS is missing for a
     * name lookup, shows the contextual permission dialog first (unless the
     * user permanently denied it, in which case we guide them to app settings).
     */
    private suspend fun resolveContactTarget(nameQuery: String, fullText: String): ContactTarget {
        val directNumber = findPhoneNumberInMessage(fullText)
        if (directNumber != null) return ContactTarget.DirectNumber(directNumber)

        val name = nameQuery.trim()
        if (name.isBlank()) return ContactTarget.NotFound(hasPermission(Manifest.permission.READ_CONTACTS))

        if (!hasPermission(Manifest.permission.READ_CONTACTS)) {
            val permanentlyDenied = ContactPermissionPolicy.isContactsPermanentlyDenied(context)
            val result = if (permanentlyDenied) "DENIED_PERMANENT" else requestContactsPermission()
            if (result != "GRANTED" && !hasPermission(Manifest.permission.READ_CONTACTS)) {
                return ContactTarget.MissingPermission(permanentlyDenied || result == "DENIED_PERMANENT")
            }
        }

        val rows = loadContactRows()
        when (val resolved = ContactMatcher.resolve(name, rows)) {
            is ContactResolution.Unique -> return ContactTarget.Unique(
                resolved.displayName,
                resolved.number,
                fromMemory = false
            )
            is ContactResolution.Ambiguous -> return ContactTarget.Ambiguous(resolved.options)
            is ContactResolution.None -> Unit
        }

        // Memory fallback (untrusted: always requires confirmation, never direct-called).
        val memories = withContext(Dispatchers.IO) {
            try { memoryDao.searchMemories(name) } catch (e: Exception) { emptyList() }
        }
        for (memory in memories) {
            val number = Regex("(?:\\+?91[\\s-]?)?[6-9]\\d{9}").find(memory.content)?.value
            if (number != null) {
                return ContactTarget.Unique(memory.title, number, fromMemory = true)
            }
            val nameMatch = Regex("(?:नाम|name)\\s*(?:है|is)?\\s*[:\\-]?\\s*([\\p{L}\\s]{2,40})").find(memory.content)
            val savedName = nameMatch?.groupValues?.getOrNull(1)?.trim()
            if (!savedName.isNullOrBlank()) {
                when (val second = ContactMatcher.resolve(savedName, rows)) {
                    is ContactResolution.Unique -> return ContactTarget.Unique(
                        second.displayName,
                        second.number,
                        fromMemory = true
                    )
                    is ContactResolution.Ambiguous -> return ContactTarget.Ambiguous(second.options)
                    is ContactResolution.None -> Unit
                }
            }
        }
        return ContactTarget.NotFound(hadPermission = true)
    }

    private suspend fun findRecipients(nameQuery: String, fullText: String): List<Pair<String, String>> {
        val directNumber = findPhoneNumberInMessage(fullText)
        if (directNumber != null) return listOf(Pair("Number $directNumber", directNumber))
        return lookupRecipients(nameQuery)
    }

    private fun extractRecipientName(t: String): String =
        CommandTextParser.extractRecipientName(t)

    private suspend fun handleCall(t: String): CommandOutcome {
        val name = extractRecipientName(t)
        if (name.isBlank() && findPhoneNumberInMessage(t) == null) {
            return CommandOutcome.Reply("किसे कॉल करना है? नाम बोलिए, जैसे 'राहुल को कॉल लगाओ'।")
        }
        return when (val target = resolveContactTarget(name, t)) {
            is ContactTarget.DirectNumber -> {
                if (ContactMatcher.isEmergencyNumber(target.number)) {
                    return CommandOutcome.Reply(DirectCallPlanner.emergencyCallRefusedMessage(target.number))
                }
                val directMode = SettingsRepository(context).isDirectCallEnabled()
                if (DirectCallPlanner.shouldDirectCall(directMode, uniqueRecipient = true)) {
                    CommandOutcome.Reply(executeCall(PendingAction.Call("", target.number)))
                } else {
                    CommandOutcome.Confirm(
                        "नंबर ${target.number} पर कॉल लगाना है? हाँ या Confirm कहें।",
                        PendingAction.Call("", target.number)
                    )
                }
            }
            is ContactTarget.Unique -> {
                if (ContactMatcher.isEmergencyNumber(target.number)) {
                    return CommandOutcome.Reply(DirectCallPlanner.emergencyCallRefusedMessage(target.number))
                }
                val directMode = SettingsRepository(context).isDirectCallEnabled()
                val canDirect = DirectCallPlanner.shouldDirectCall(
                    directCallModeEnabled = directMode,
                    uniqueRecipient = !target.fromMemory
                )
                if (canDirect) {
                    CommandOutcome.Reply(executeCall(PendingAction.Call(target.displayName, target.number)))
                } else {
                    val prefix = if (directMode && target.fromMemory) {
                        "(Memory से सेव नंबर — Direct Call नहीं, पुष्टि ज़रूरी) "
                    } else {
                        ""
                    }
                    CommandOutcome.Confirm(
                        "${prefix}${target.displayName} (${target.number}) को कॉल लगाना है? हाँ या Confirm कहें।",
                        PendingAction.Call(target.displayName, target.number)
                    )
                }
            }
            is ContactTarget.Ambiguous -> {
                pendingChoice = ContactChoice("call", "", target.options)
                val list = target.options.mapIndexed { index, item -> "${index + 1}. ${item.first} (${item.second})" }.joinToString("\n")
                CommandOutcome.Reply(
                    "'$name' के लिए कई contacts/नंबर मिले:\n$list\nकृपया नाम या नंबर बोलिए (जैसे 'पहला'), या 'रद्द' कहिए।"
                )
            }
            is ContactTarget.MissingPermission -> {
                val detail = if (target.permanentlyDenied) {
                    "Contacts अनुमति permanently बंद है। Settings > Apps > DREAM AI > Permissions में Contacts allow करें, या नंबर बोलिए।"
                } else {
                    DirectCallPlanner.contactsPermissionRequiredMessage(name)
                }
                CommandOutcome.Reply(detail)
            }
            is ContactTarget.NotFound -> {
                CommandOutcome.Reply(
                    if (!target.hadPermission)
                        DirectCallPlanner.contactsPermissionRequiredMessage(name)
                    else
                        "Contacts में '$name' नाम का कोई नंबर नहीं मिला। आप memory में '${name} का नंबर ...' याद रख सकते हैं या नंबर बोल सकते हैं।"
                )
            }
        }
    }

    private suspend fun executeCall(action: PendingAction.Call): String {
        if (ContactMatcher.isEmergencyNumber(action.number)) {
            return DirectCallPlanner.emergencyCallRefusedMessage(action.number)
        }
        val uri = Uri.parse("tel:${Uri.encode(action.number)}")
        // Direct ACTION_CALL only after confirmation AND with CALL_PHONE granted.
        if (hasPermission(Manifest.permission.CALL_PHONE)) {
            if (launch(Intent(Intent.ACTION_CALL, uri))) {
                return DirectCallPlanner.callRequestedMessage(action.displayName)
            }
            return if (launch(Intent(Intent.ACTION_DIAL, uri))) {
                DirectCallPlanner.dialerMessage(action.displayName, DirectCallPlanner.DialerReason.CALL_FAILED)
            } else {
                DirectCallPlanner.failureMessage()
            }
        }

        // No permission yet: show the in-context rationale + Android runtime
        // permission dialog, then ACTION_CALL on grant or ACTION_DIAL on denial.
        // The Activity owns the actual intent launch and returns an honest result.
        var requestId = 0L
        return try {
            val deferred = CompletableDeferred<String>()
            requestId = DirectCallBridge.register { message ->
                if (!deferred.isCompleted) deferred.complete(message)
            }
            val permissionIntent = CallPermissionActivity.intent(
                context,
                action.displayName,
                action.number,
                requestId
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (!launch(permissionIntent)) {
                DirectCallBridge.reset(requestId)
                return if (launch(Intent(Intent.ACTION_DIAL, uri))) {
                    DirectCallPlanner.dialerMessage(action.displayName, DirectCallPlanner.DialerReason.PERMISSION_DENIED)
                } else {
                    DirectCallPlanner.failureMessage()
                }
            }
            val result = withTimeoutOrNull(120_000L) { deferred.await() }
            if (result != null) {
                result
            } else {
                DirectCallBridge.reset(requestId)
                if (launch(Intent(Intent.ACTION_DIAL, uri))) {
                    DirectCallPlanner.dialerMessage(action.displayName, DirectCallPlanner.DialerReason.PERMISSION_DENIED)
                } else {
                    DirectCallPlanner.failureMessage()
                }
            }
        } catch (e: Exception) {
            DirectCallBridge.reset(requestId)
            if (launch(Intent(Intent.ACTION_DIAL, uri))) {
                DirectCallPlanner.dialerMessage(action.displayName, DirectCallPlanner.DialerReason.PERMISSION_DENIED)
            } else {
                DirectCallPlanner.failureMessage()
            }
        }
    }

    private fun parseMessageParts(t: String): Pair<String, String>? {
        val pattern1 = Regex("^(.*?)\\s*को\\s*(?:एक\\s+)?(?:मैसेज|मेसेज|message|sms|whatsapp|व्हाट्सएप|वाट्सएप|व्हाट्सऐप).*?(?:कि|that|:)\\s*(.+)$")
        val m1 = pattern1.find(t)
        if (m1 != null) {
            return Pair(m1.groupValues[1].trim(), m1.groupValues[2].trim())
        }
        val pattern2 = Regex("^(.*?)\\s*को\\s*(?:एक\\s+)?(?:मैसेज|मेसेज|message|sms|whatsapp|व्हाट्सएप|वाट्सएप|व्हाट्सऐप)\\s*(?:भेजो|भेज दो|करो|कर दो|लिखो|draft|send)?\\s*(.*)$")
        val m2 = pattern2.find(t)
        if (m2 != null) {
            return Pair(m2.groupValues[1].trim(), m2.groupValues[2].trim())
        }
        return null
    }

    private suspend fun handleSms(t: String): CommandOutcome {
        val parts = parseMessageParts(t)
            ?: return CommandOutcome.Reply("SMS भेजने के लिए ऐसे कहें: 'राहुल को मैसेज भेजो कि मैं आ रहा हूँ'।")
        val name = extractRecipientName(parts.first + " को ")
        val body = parts.second.trim(' ', '।', '.')
        if (body.isBlank()) return CommandOutcome.Reply("मैसेज में क्या लिखना है? ऐसे कहें: '${name.ifBlank { "राहुल" }} को मैसेज भेजो कि मैं आ रहा हूँ'।")
        if (name.isBlank() && findPhoneNumberInMessage(t) == null) {
            return CommandOutcome.Reply("किसे मैसेज भेजना है? नाम या नंबर बोलिए।")
        }
        val recipients = findRecipients(name, t)
        if (recipients.isEmpty()) {
            return CommandOutcome.Reply(
                if (!hasPermission(Manifest.permission.READ_CONTACTS))
                    "Contacts permission के बिना '$name' का नंबर नहीं मिल सकता। Settings में Contacts allow करें या नंबर बोलिए।"
                else "Contacts में '$name' नहीं मिला। नंबर बोलिए या memory में सेव करें।"
            )
        }
        if (recipients.size > 1) {
            pendingChoice = ContactChoice("sms", body, recipients)
            val list = recipients.mapIndexed { index, item -> "${index + 1}. ${item.first} (${item.second})" }.joinToString("\n")
            return CommandOutcome.Reply(
                "'$name' नाम के कई contacts मिले:\n$list\nकिसे SMS भेजना है? नाम या नंबर बोलिए, या 'रद्द' कहिए।"
            )
        }
        val recipient = recipients.first()
        return CommandOutcome.Confirm(
            "${recipient.first} (${recipient.second}) को SMS भेजना है: \"${body.take(80)}\"? हाँ या Confirm कहें।",
            PendingAction.SendSms(recipient.first, recipient.second, body)
        )
    }

    private suspend fun executeSms(action: PendingAction.SendSms): String {
        if (hasPermission(Manifest.permission.SEND_SMS)) {
            try {
                val smsManager: SmsManager = if (Build.VERSION.SDK_INT >= 31) {
                    context.getSystemService(SmsManager::class.java)
                } else {
                    SmsManager.getDefault()
                }
                val parts = smsManager.divideMessage(action.body)
                if (parts.size > 1) {
                    smsManager.sendMultipartTextMessage(action.number, null, parts, null, null)
                } else {
                    smsManager.sendTextMessage(action.number, null, action.body, null, null)
                }
                return "${action.displayName} को SMS भेज दिया है।"
            } catch (e: Exception) {
                // fall through to compose in SMS app
            }
        }
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${action.number}")).apply {
            putExtra("sms_body", action.body)
        }
        return if (launch(intent)) {
            "SMS app में ${action.displayName} के लिए मैसेज तैयार है — Send बटन दबाइए।"
        } else {
            "SMS app नहीं खुल सका।"
        }
    }

    private suspend fun handleWhatsApp(t: String): CommandOutcome {
        val parts = parseMessageParts(t)
        if (parts == null) {
            val ok = launch(
                context.packageManager.getLaunchIntentForPackage("com.whatsapp")
                    ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://web.whatsapp.com"))
            )
            return CommandOutcome.Reply(if (ok) "WhatsApp खोल रही हूँ।" else "WhatsApp इस फोन में नहीं मिला।")
        }
        val name = extractRecipientName(parts.first + " को ")
        val body = parts.second.trim(' ', '।', '.')
        if (body.isBlank()) return CommandOutcome.Reply("WhatsApp मैसेज में क्या लिखना है? जैसे: 'राहुल को WhatsApp करो कि मैं आ रहा हूँ'।")
        val recipients = findRecipients(name, t)
        if (recipients.isEmpty() && name.isNotBlank()) {
            return CommandOutcome.Reply(
                if (!hasPermission(Manifest.permission.READ_CONTACTS))
                    "Contacts permission चाहिए। Settings > Permissions में Contacts allow करें या नंबर बोलिए।"
                else "Contacts में '$name' नहीं मिला।"
            )
        }
        if (recipients.size > 1) {
            pendingChoice = ContactChoice("whatsapp", body, recipients)
            val list = recipients.mapIndexed { index, item -> "${index + 1}. ${item.first} (${item.second})" }.joinToString("\n")
            return CommandOutcome.Reply(
                "'$name' नाम के कई contacts मिले:\n$list\nकिसे WhatsApp मैसेज करना है? नाम या नंबर बोलिए, या 'रद्द' कहिए।"
            )
        }
        val recipient = recipients.firstOrNull()
        return CommandOutcome.Confirm(
            "${recipient?.first ?: "WhatsApp contact"} को WhatsApp मैसेज तैयार करना है: \"${body.take(80)}\"? हाँ या Confirm कहें।",
            PendingAction.WhatsAppMessage(recipient?.first ?: "WhatsApp", recipient?.second, body)
        )
    }

    private fun executeWhatsApp(action: PendingAction.WhatsAppMessage): String {
        val encoded = URLEncoder.encode(action.body, "UTF-8")
        val digits = action.number?.filter { it.isDigit() }?.takeLast(10)
        val uri = if (!digits.isNullOrBlank()) {
            Uri.parse("https://wa.me/$digits?text=$encoded")
        } else {
            Uri.parse("https://wa.me/?text=$encoded")
        }
        val whatsappIntent = Intent(Intent.ACTION_VIEW, uri).setPackage("com.whatsapp")
        val ok = launchFirst(
            whatsappIntent,
            Intent(Intent.ACTION_SEND).setType("text/plain").setPackage("com.whatsapp").putExtra(Intent.EXTRA_TEXT, action.body),
            Intent(Intent.ACTION_VIEW, uri)
        )
        return if (ok) "WhatsApp में मैसेज तैयार है — Send बटन दबाइए।"
        else "WhatsApp नहीं खुल सका।"
    }

    // ---------- time parsing ----------
    private data class TimeParts(val hour: Int, val minute: Int, val hasExplicit: Boolean)

    private fun parseTime(t: String): TimeParts? {
        val match = Regex("(\\d{1,2})(?:\\s*[:.]\\s*(\\d{1,2}))?").find(t) ?: return null
        var hour = match.groupValues[1].toIntOrNull() ?: return null
        var minute = match.groupValues[2].toIntOrNull() ?: 0
        if (hour !in 0..23 || minute !in 0..59) return null
        if (t.contains("साढ़े") || t.contains("साढे") || t.contains("sadhe")) minute = 30
        if (t.contains("सवा") || t.contains("sava")) minute = 15
        if (t.contains("पौने") || t.contains("paune")) {
            hour = (hour + 23) % 24
            minute = 45
        }
        val pm = t.contains("pm") || containsAny(t, "शाम", "दोपहर", "evening", "afternoon", "रात", "night")
        val am = t.contains("am") || containsAny(t, "सुबह", "subah", "morning")
        if (pm && hour < 12) hour += 12
        if (am && hour == 12) hour = 0
        return TimeParts(hour % 24, minute, true)
    }

    private suspend fun handleAlarm(t: String): CommandOutcome {
        val time = parseTime(t)
            ?: return CommandOutcome.Reply("कितने बजे का अलार्म लगाना है? जैसे: 'सुबह 7 बजे का अलार्म लगाओ'।")
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, time.hour)
            putExtra(AlarmClock.EXTRA_MINUTES, time.minute)
            putExtra(AlarmClock.EXTRA_MESSAGE, "DREAM AI Alarm")
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        }
        val ok = launch(intent)
        val display = String.format(Locale.US, "%02d:%02d", time.hour, time.minute)
        return CommandOutcome.Reply(
            if (ok) "अलार्म $display बजे के लिए सेट कर दिया है।"
            else "Alarm app नहीं खुला। कृपया फोन में कोई Alarm app सेट करें।"
        )
    }

    private suspend fun handleTimer(t: String): CommandOutcome {
        var seconds = 0L
        val matches = Regex("(\\d+)\\s*(घंटा|घंटे|hour|hours|hr|मिनट|मिनिट|minute|minutes|min|सेकंड|सेकेंड|second|seconds|sec)").findAll(t)
        for (m in matches) {
            val value = m.groupValues[1].toLongOrNull() ?: continue
            val unit = m.groupValues[2]
            seconds += when {
                unit.startsWith("घं") || unit.startsWith("hour") || unit == "hr" -> value * 3600
                unit.startsWith("मि") || unit.startsWith("min") -> value * 60
                else -> value
            }
        }
        if (seconds <= 0L) {
            val plain = Regex("(\\d+)\\s*(?:का\\s*)?(?:टाइमर|timer)").find(t)?.groupValues?.getOrNull(1)?.toLongOrNull()
            seconds = (plain ?: 0L) * 60
        }
        if (seconds <= 0L) return CommandOutcome.Reply("कितने समय का टाइमर लगाना है? जैसे: '5 मिनट का टाइमर लगाओ'।")
        if (seconds > 23 * 3600L) return CommandOutcome.Reply("टाइमर 23 घंटे से कम रखें।")
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds.toInt())
            putExtra(AlarmClock.EXTRA_MESSAGE, "DREAM AI Timer")
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        }
        val ok = launch(intent)
        val human = when {
            seconds >= 3600 && seconds % 3600 == 0L -> "${seconds / 3600} घंटे"
            seconds >= 60 && seconds % 60 == 0L -> "${seconds / 60} मिनट"
            else -> "$seconds सेकंड"
        }
        return CommandOutcome.Reply(
            if (ok) "$human का टाइमर सेट कर दिया है।"
            else "Timer app नहीं खुला।"
        )
    }

    private fun reminderTitle(t: String): String {
        var s = t
        for (word in listOf("रिमाइंडर", "reminder", "याद दिलाना", "याद दिलाओ", "remind me", "सेट करो", "लगाओ", "बनाओ", "करो", "दो", "पर", "पे")) {
            s = s.replace(word, " ")
        }
        return s.replace(Regex("\\s+"), " ").trim(' ', '-', ':', '।').ifBlank { "Reminder" }
    }

    private suspend fun handleReminder(raw: String, t: String): CommandOutcome {
        val title = reminderTitle(raw).take(100)
        withContext(Dispatchers.IO) {
            reminderDao.insertReminder(ReminderEntity(title = title, timeText = extractTimeText(t)))
        }
        val time = parseTime(t)
        if (time != null) {
            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, time.hour)
                set(Calendar.MINUTE, time.minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (containsAny(t, "कल", "tomorrow")) add(Calendar.DAY_OF_YEAR, 1)
                if (before(Calendar.getInstance())) add(Calendar.DAY_OF_YEAR, 1)
            }
            val intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).apply {
                putExtra(CalendarContract.Events.TITLE, title)
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, cal.timeInMillis)
                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, cal.timeInMillis + 30 * 60 * 1000L)
                putExtra(CalendarContract.Events.DESCRIPTION, "DREAM AI Reminder")
            }
            launch(intent)
        }
        return CommandOutcome.Reply("रिमाइंडर सेव कर लिया: \"$title\"।")
    }

    private fun extractTimeText(t: String): String {
        val time = parseTime(t)
        return if (time != null) String.format(Locale.US, "%02d:%02d", time.hour, time.minute) else ""
    }

    private suspend fun handleCalendar(raw: String, t: String): CommandOutcome {
        var title = raw
        for (word in listOf("calendar", "कैलेंडर", "इवेंट", "event", "मीटिंग", "meeting", "बनाओ", "बनाओ", "करो", "दो", "कल", "आज", "सुबह", "शाम", "रात", "दोपहर", "बजे", "am", "pm", "पर", "में", "पूजा", "pooja")) {
            title = title.replace(word, " ", ignoreCase = true)
        }
        title = title.replace(Regex("\\d{1,2}(?::\\d{2})?"), " ").replace(Regex("\\s+"), " ").trim(' ', '-', ':', '।')
        if (title.isBlank()) title = "Calendar Event"
        val time = parseTime(t)
        val beginCal = Calendar.getInstance().apply {
            if (time != null) {
                set(Calendar.HOUR_OF_DAY, time.hour)
                set(Calendar.MINUTE, time.minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            } else {
                add(Calendar.HOUR_OF_DAY, 1)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            if (containsAny(t, "कल", "tomorrow")) add(Calendar.DAY_OF_YEAR, 1)
            if (time != null && !containsAny(t, "कल", "tomorrow") && before(Calendar.getInstance())) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        val begin = beginCal.timeInMillis
        val intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).apply {
            putExtra(CalendarContract.Events.TITLE, title)
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, begin + 60 * 60 * 1000L)
            putExtra(CalendarContract.Events.DESCRIPTION, "Created by DREAM AI")
        }
        val ok = launch(intent)
        val fmt = SimpleDateFormat("d MMM, h:mm a", Locale.US)
        return CommandOutcome.Reply(
            if (ok) "Calendar में '$title' इवेंट ${fmt.format(Date(begin))} के लिए तैयार है — Save दबाइए।"
            else "Calendar app नहीं खुला।"
        )
    }

    private suspend fun handleNotes(raw: String, t: String): String? {
        if (containsAny(t, "नोट्स", "notes") && containsAny(t, "पढ़ो", "पढ़ाओ", "बताओ", "दिखाओ", "read", "list", "क्या है")) {
            val notes = withContext(Dispatchers.IO) { noteDao.getRecentNotes(5) }
            if (notes.isEmpty()) return "अभी कोई नोट सेव नहीं है। कहिए 'नोट लिखो ...'।"
            val list = notes.joinToString("\n") { "• ${it.content}" }
            return "आपके हाल के नोट्स:\n$list"
        }
        val triggers = listOf("नोट लिखो कि ", "नोट लिखो ", "नोट बनाओ ", "नोट सेव करो ", "नोट कर लो ", "note that ", "note ")
        var content: String? = null
        val lowerRaw = raw.lowercase()
        for (trigger in triggers) {
            val idx = lowerRaw.indexOf(trigger)
            if (idx >= 0) {
                content = raw.substring(idx + trigger.length).trim(' ', ':', '-', '।')
                break
            }
        }
        val noteContent = content?.trim().orEmpty()
        if (noteContent.isBlank()) {
            if (containsAny(t, "नोट", "note") && containsAny(t, "लिखो", "सेव", "बनाओ", "note")) {
                return "नोट में क्या लिखना है? जैसे: 'नोट लिखो कि कल दूध लाना है'।"
            }
            return null
        }
        withContext(Dispatchers.IO) {
            noteDao.insertNote(
                NoteEntity(
                    title = if (noteContent.length > 40) noteContent.take(40) + "…" else noteContent,
                    content = noteContent
                )
            )
        }
        return "नोट सेव कर लिया: \"${noteContent.take(100)}\""
    }

    private fun handleMaps(raw: String, t: String): String {
        val directOpen = containsAny(t, "maps खोलो", "open maps", "मैप्स खोलो", "नक्शा खोलो") &&
            !containsAny(t, "रास्ता", "नेविगेट", "navigation", "कैसे जाऊँ", "कैसे जाऊं")
        if (directOpen) {
            val ok = launchFirst(
                context.packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
                    ?: Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=maps")),
                Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=maps"))
            )
            return if (ok) "Maps खोल रही हूँ।" else "Maps app नहीं मिला।"
        }
        var place = raw
        for (word in listOf("पूजा", "pooja", "maps", "मैप्स", "में", "पर", "तक", "का", "की", "रास्ता", "बताओ", "दिखाओ", "खोलो", "नेविगेट", "navigation", "करो", "कैसे", "जाऊँ", "जाऊं", "navigate", "to", "open", "directions")) {
            place = place.replace(word, " ", ignoreCase = true)
        }
        place = place.replace(Regex("\\s+"), " ").trim(' ', '-', ':', '।')
        if (place.isBlank()) {
            val ok = launchFirst(
                context.packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
                    ?: Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=maps")),
                Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=maps"))
            )
            return if (ok) "Maps खोल रही हूँ।" else "Maps app नहीं मिला।"
        }
        val encoded = Uri.encode(place)
        val ok = launchFirst(
            Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$encoded")).setPackage("com.google.android.apps.maps"),
            Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$encoded"))
        )
        return if (ok) "Maps में '$place' का रास्ता खोल रही हूँ।" else "Maps नहीं खुल सका।"
    }

    private fun openSettingsTarget(t: String): String {
        val isBluetooth = containsAny(t, "bluetooth", "ब्लूटूथ")
        val isWifi = containsAny(t, "wifi", "वाईफाई", "वाई-फाई", "वाई फाई", "wi-fi")
        val toggleIntent = containsAny(t, "चालू", "बंद", "on", "off", "ऑन", "ऑफ", "enable", "disable", "करो", "कर दो")

        if (isBluetooth) {
            val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            val ok = launch(intent)
            return if (ok) {
                "Bluetooth Settings खोल दी हैं। Android की सुरक्षा नीति के कारण ऐप सीधे Bluetooth On/Off नहीं कर सकता — यहाँ से Toggle कर दीजिए।"
            } else {
                "Bluetooth Settings नहीं खुल सकी।"
            }
        }
        if (isWifi) {
            val intent = if (Build.VERSION.SDK_INT >= 29) {
                Intent(Settings.Panel.ACTION_WIFI)
            } else {
                Intent(Settings.ACTION_WIFI_SETTINGS)
            }
            val ok = if (Build.VERSION.SDK_INT >= 29 && toggleIntent) {
                launch(intent)
            } else {
                launch(Intent(Settings.ACTION_WIFI_SETTINGS))
            }
            return if (ok) {
                "Wi-Fi Settings/Panel खोल दिया है। Android 10+ पर ऐप सीधे Wi-Fi On/Off नहीं कर सकता — यहाँ से Toggle कर दीजिए।"
            } else {
                "Wi-Fi Settings नहीं खुल सकी।"
            }
        }
        return when {
            containsAny(t, "display", "डिस्प्ले", "screen") -> launchWithLabel(
                Intent(Settings.ACTION_DISPLAY_SETTINGS), "Display Settings खोल दी हैं।"
            )
            containsAny(t, "sound settings", "साउंड सेटिंग", "आवाज़ सेटिंग", "sound") -> launchWithLabel(
                Intent(Settings.ACTION_SOUND_SETTINGS), "Sound Settings खोल दी हैं।"
            )
            containsAny(t, "battery settings", "बैटरी सेटिंग", "battery saver", "battery saving", "बैटरी सेविंग", "battery optimization") -> launchWithLabel(
                Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS), "Battery Settings खोल दी हैं।"
            )
            containsAny(t, "location settings", "लोकेशन सेटिंग", "gps settings", "location") -> launchWithLabel(
                Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS), "Location Settings खोल दी हैं।"
            )
            containsAny(t, "brightness", "ब्राइटनेस", "चमक") -> launchWithLabel(
                Intent(Settings.ACTION_DISPLAY_SETTINGS), "Display/Brightness Settings खोल दी हैं।"
            )
            containsAny(t, "dnd", "do not disturb", "परेशान न करें") -> launchWithLabel(
                Intent("android.settings.NOTIFICATION_POLICY_ACCESS_SETTINGS"),
                "Do Not Disturb access Settings खोल दी हैं।"
            )
            containsAny(t, "notification settings", "नोटिफिकेशन सेटिंग", "notifications", "notification") -> launchWithLabel(
                Intent("android.settings.APP_NOTIFICATION_SETTINGS").apply {
                    putExtra("android.provider.extra.APP_PACKAGE", context.packageName)
                },
                "Notification Settings खोल दी हैं।"
            )
            containsAny(t, "app settings", "ऐप सेटिंग", "application settings") -> launchWithLabel(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${context.packageName}")
                ),
                "App Settings खोल दी हैं।"
            )
            else -> launchWithLabel(Intent(Settings.ACTION_SETTINGS), "Settings खोल दी हैं।")
        }
    }

    private fun launchWithLabel(intent: Intent, success: String): String =
        if (launch(intent)) success else "Settings खोलने में समस्या आई।"

    private fun handleSettings(t: String): String? {
        val mentionsSettings = containsAny(t, "settings", "सेटिंग", "सेटिंग्स", "setting")
        val mentionsKnownPanel = containsAny(
            t, "wifi", "वाईफाई", "वाई-फाई", "वाई फाई", "wi-fi", "bluetooth", "ब्लूटूथ",
            "display", "डिस्प्ले", "dnd", "do not disturb", "परेशान न करें",
            "बैटरी", "battery", "sound", "साउंड", "location", "लोकेशन", "brightness", "ब्राइटनेस", "चमक"
        )
        val wantsVerb = containsAny(
            t, "खोलो", "खोल", "open", "जाओ", "दिखाओ", "चालू", "बंद", "on", "off", "ऑन", "ऑफ", "करो", "कर दो"
        )
        if (!mentionsSettings && !mentionsKnownPanel) return null
        if (!mentionsSettings && !wantsVerb) return null
        // Do not hijack app launch commands like "Settings app खोलो" handled here intentionally,
        // but avoid catching brightness/volume first (they are handled earlier in handle()).
        return openSettingsTarget(t)
    }

    private fun isOpenCommand(t: String): Boolean {
        return containsAny(
            t, "खोलो", "खोल दो", "open ", "launch", "चालू करो", "शुरू करो", "start ",
            "installed apps", "apps list", "app list", "सभी apps", "कौन से apps", "ऐप्स की सूची",
            "इंस्टॉल apps", "सभी ऐप", "कौन से ऐप"
        ) || listOf("whatsapp", "youtube", "chrome", "instagram", "camera", "कैमरा", "gallery", "गैलरी").contains(t.trim())
    }

    private suspend fun handleAppLaunch(raw: String, t: String): String? {
        if (containsAny(t, "camera", "कैमरा")) {
            val ok = launchFirst(
                Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
                Intent(MediaStore.ACTION_IMAGE_CAPTURE)
            )
            return if (ok) "Camera खोल रही हूँ।" else "Camera app नहीं मिला।"
        }
        if (containsAny(t, "गैलरी", "gallery", "photos", "फोटो")) {
            val ok = launchFirst(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_GALLERY),
                Intent(Intent.ACTION_VIEW).setType("image/*")
            )
            return if (ok) "Gallery खोल रही हूँ।" else "Gallery app नहीं मिला।"
        }
        if (containsAny(t, "phone app", "फोन app", "फोन ऐप", "dialer", "डायलर") || t.trim() in listOf("फोन", "phone")) {
            return if (launch(Intent(Intent.ACTION_DIAL))) "Phone/Dialer खोल रही हूँ।" else "Dialer नहीं मिला।"
        }
        if (containsAny(t, "messages", "मैसेजेस", "messaging", "sms app", "मैसेज app", "मैसेज ऐप")) {
            val ok = launchFirst(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING),
                Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))
            )
            return if (ok) "Messages app खोल रही हूँ।" else "Messages app नहीं मिला।"
        }
        val wantsInstalledList = containsAny(
            t, "installed apps", "apps list", "app list", "सभी apps", "कौन से apps", "ऐप्स की सूची",
            "इंस्टॉल apps", "सभी ऐप", "कौन से ऐप"
        )
        var query = t
        val removeWords = listOf(
            "पूजा", "pooja", "open", "खोलो", "खोल", "दो", "launch", "start", "चालू", "करो", "कर", "शुरू",
            "ऐप", "app", "जरा", "please", "प्लीज़", "the", "को"
        )
        for (word in removeWords) query = query.replace(word, " ")
        query = query.replace(Regex("\\s+"), " ").trim()
        if (wantsInstalledList) {
            val apps = withContext(Dispatchers.IO) { installedApps() }
            if (apps.isEmpty()) return "इस फोन की installed apps सूची नहीं मिल सकी।"
            val names = apps.take(25).joinToString(", ") { it.first }
            return "इस फोन में ये apps मिले: $names"
        }
        if (query.isBlank()) return null

        val aliases = mapOf(
            "whatsapp" to "com.whatsapp", "व्हाट्सएप" to "com.whatsapp", "वाट्सएप" to "com.whatsapp",
            "youtube" to "com.google.android.youtube", "यूट्यूब" to "com.google.android.youtube",
            "chrome" to "com.android.chrome", "क्रोम" to "com.android.chrome",
            "instagram" to "com.instagram.android", "इंस्टाग्राम" to "com.instagram.android",
            "facebook" to "com.facebook.katana", "फेसबुक" to "com.facebook.katana",
            "telegram" to "org.telegram.messenger", "टेलीग्राम" to "org.telegram.messenger",
            "gmail" to "com.google.android.gm", "जीमेल" to "com.google.android.gm",
            "play store" to "com.android.vending", "प्ले स्टोर" to "com.android.vending",
            "maps" to "com.google.android.apps.maps", "मैप्स" to "com.google.android.apps.maps",
            "spotify" to "com.spotify.music", "स्पॉटिफाई" to "com.spotify.music",
            "paytm" to "net.one97.paytm", "पेटीएम" to "net.one97.paytm",
            "phonepe" to "com.phonepe.app", "फोनपे" to "com.phonepe.app"
        )
        for ((alias, pkg) in aliases) {
            if (query == alias || query.contains(alias)) {
                val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
                if (launchIntent != null && launch(launchIntent)) return "ऐप खोल रही हूँ: $alias"
            }
        }
        val apps = withContext(Dispatchers.IO) { installedApps() }
        val lowerQuery = query.lowercase()
        val labelAliases = mapOf(
            "कैलकुलेटर" to "calcul", "calculator" to "calcul",
            "घड़ी" to "clock", "clock" to "clock",
            "कैलेंडर" to "calendar", "calendar" to "calendar",
            "कॉन्टैक्ट" to "contact", "कॉन्टैक्ट्स" to "contact", "contacts" to "contact", "संपर्क" to "contact",
            "फाइल" to "file", "फाइल्स" to "file", "files" to "file",
            "सेटिंग" to "settings", "सेटिंग्स" to "settings",
            "म्यूजिक" to "music", "संगीत" to "music",
            "गैलरी" to "gallery", "photos" to "photo", "फोटो" to "photo",
            "मैसेज" to "messag", "मैसेजेस" to "messag",
            "क्रोम" to "chrome", "ब्राउज़र" to "browser", "browser" to "browser",
            "प्ले स्टोर" to "play store", "playstore" to "play store",
            "नोट्स" to "notes", "notes" to "notes", "नोट" to "notes",
            "कैमरा" to "camera"
        )
        val translatedQuery = labelAliases.entries.firstOrNull { (alias, _) ->
            query.equals(alias, ignoreCase = true) || lowerQuery.contains(alias)
        }?.value
        val match = apps.firstOrNull { it.first.equals(query, ignoreCase = true) }
            ?: apps.firstOrNull { it.first.lowercase().contains(lowerQuery) }
            ?: apps.firstOrNull { lowerQuery.contains(it.first.lowercase()) && it.first.length >= 4 }
            ?: translatedQuery?.let { key ->
                apps.firstOrNull { it.first.lowercase().contains(key) }
            }
        if (match != null) {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(match.second) ?: Intent().apply {
                setClassName(match.second, match.third)
            }
            return if (launch(launchIntent)) "ऐप खोल रही हूँ: ${match.first}" else "${match.first} खोलने में समस्या आई।"
        }
        return "'$query' नाम का कोई app नहीं मिला। कहिए 'installed apps की सूची बताओ' तो मैं सूची बता दूँगी।"
    }

    private fun installedApps(): List<Triple<String, String, String>> {
        return try {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            context.packageManager.queryIntentActivities(intent, 0).mapNotNull { info ->
                val label = info.loadLabel(context.packageManager)?.toString() ?: return@mapNotNull null
                Triple(label, info.activityInfo.packageName, info.activityInfo.name)
            }.distinctBy { it.second }.sortedBy { it.first.lowercase() }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private suspend fun fetchWeatherReply(): String {
        if (!isOnline()) {
            return "अभी इंटरनेट बंद है, इसलिए मौसम की जानकारी नहीं ला सकती। इंटरनेट चालू होते ही मैं मौसम बता दूँगी।"
        }
        val (lat, lon) = getLocationOrDefault()
        return try {
            withContext(Dispatchers.IO) {
                val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                    "&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m&timezone=auto"
                val request = Request.Builder().url(url).get().build()
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext "मौसम सेवा से जानकारी नहीं मिल सकी (HTTP ${response.code})।"
                    val body = response.body?.string().orEmpty()
                    val root = JsonParser().parse(body).asJsonObject
                    val current = root.getAsJsonObject("current") ?: return@withContext "मौसम की जानकारी नहीं मिली।"
                    val temp = current.get("temperature_2m")?.asDouble
                    val humidity = current.get("relative_humidity_2m")?.asInt
                    val wind = current.get("wind_speed_10m")?.asDouble
                    val code = current.get("weather_code")?.asInt ?: 0
                    val desc = weatherDescription(code)
                    val locLabel = if (lat in 28.4..28.9 && lon in 76.9..77.5) "दिल्ली" else "आपकी लोकेशन"
                    buildString {
                        append("$locLabel में अभी ")
                        if (temp != null) append("तापमान ${formatNumber(temp)}°C है")
                        append("। मौसम: $desc")
                        if (humidity != null) append(", नमी $humidity%")
                        if (wind != null) append(", हवा ${formatNumber(wind)} km/h")
                        append("।")
                    }
                }
            }
        } catch (e: Exception) {
            "मौसम की जानकारी लाने में नेटवर्क समस्या आई।"
        }
    }

    private fun getLocationOrDefault(): Pair<Double, Double> =
        getLocationOrNull() ?: Pair(28.6139, 77.2090) // New Delhi fallback for weather only

    private fun weatherDescription(code: Int): String = when (code) {
        0 -> "साफ आसमान"
        1, 2 -> "हल्के बादल"
        3 -> "बादल छाए हैं"
        45, 48 -> "कोहरा"
        51, 53, 55, 56, 57 -> "बूँदाबाँदी"
        61, 63, 65, 66, 67 -> "बारिश"
        71, 73, 75, 77 -> "बर्फबारी"
        80, 81, 82 -> "बारिश की बौछारें"
        85, 86 -> "बर्फ की बौछारें"
        95, 96, 99 -> "आंधी-तूफान"
        else -> "सामान्य"
    }

    class MathExpressionEvaluator(private val input: String) {
        private var pos = 0

        fun evaluate(): Double? {
            return try {
                val value = parseExpression()
                skipSpaces()
                if (pos != input.length) null else value
            } catch (e: Exception) {
                null
            }
        }

        private fun skipSpaces() {
            while (pos < input.length && input[pos].isWhitespace()) pos++
        }

        private fun parseExpression(): Double {
            var value = parseTerm()
            while (true) {
                skipSpaces()
                if (pos >= input.length) break
                when (input[pos]) {
                    '+' -> { pos++; value += parseTerm() }
                    '-' -> { pos++; value -= parseTerm() }
                    else -> break
                }
            }
            return value
        }

        private fun parseTerm(): Double {
            var value = parsePower()
            while (true) {
                skipSpaces()
                if (pos >= input.length) break
                when (input[pos]) {
                    '*' -> { pos++; value *= parsePower() }
                    '/' -> {
                        pos++
                        val divisor = parsePower()
                        if (divisor == 0.0) throw ArithmeticException("divide by zero")
                        value /= divisor
                    }
                    '%' -> {
                        pos++
                        val divisor = parsePower()
                        if (divisor == 0.0) throw ArithmeticException("mod by zero")
                        value %= divisor
                    }
                    else -> break
                }
            }
            return value
        }

        private fun parsePower(): Double {
            val base = parseUnary()
            skipSpaces()
            if (pos < input.length && input[pos] == '^') {
                pos++
                return base.pow(parsePower())
            }
            return base
        }

        private fun parseUnary(): Double {
            skipSpaces()
            if (pos < input.length && input[pos] == '-') {
                pos++
                return -parseUnary()
            }
            if (pos < input.length && input[pos] == '+') {
                pos++
                return parseUnary()
            }
            return parsePrimary()
        }

        private fun parsePrimary(): Double {
            skipSpaces()
            if (pos < input.length && input[pos] == '(') {
                pos++
                val value = parseExpression()
                skipSpaces()
                if (pos >= input.length || input[pos] != ')') throw IllegalArgumentException("missing )")
                pos++
                return value
            }
            val start = pos
            while (pos < input.length && (input[pos].isDigit() || input[pos] == '.')) pos++
            if (start == pos) throw IllegalArgumentException("number expected")
            return input.substring(start, pos).toDouble()
        }
    }
}
