package com.pooja.ai.assistant

/** Honest offline fallback: basic conversation and capability guidance only, never fake AI answers. */
object OfflineResponder {

    const val OFFLINE_CAPABILITY_LIST =
        "इंटरनेट बंद होने पर मैं ये काम बोलकर कर सकती हूँ: " +
            "टॉर्च ON/OFF, आवाज़ कम/ज़्यादा/Mute, Brightness, गाना Play/Pause/Next/Previous, " +
            "local गाना खोजना, YouTube खोलना, Camera, Wi-Fi/Bluetooth/Display/Sound/Battery/Location Settings, " +
            "कोई भी App खोलना, Alarm, Timer, Calendar Event, Notes, Calculator, Battery, Date/Time, " +
            "याद रखना/मिटाना, और Calls/SMS/WhatsApp के लिए draft व confirmation।"

    fun respond(input: String): String {
        val t = input.lowercase().trim()
        val asksOffline = t.contains("इंटरनेट") || t.contains("ऑफलाइन") || t.contains("offline") ||
            t.contains("बंद है") || t.contains("कौन से काम") || t.contains("कौन-कौन से काम")
        if (asksOffline) {
            return "अभी इंटरनेट उपलब्ध नहीं है। $OFFLINE_CAPABILITY_LIST"
        }
        return when {
            listOf("नमस्ते", "नमस्कार", "hello", "हैलो", "hi ", "hey").any { t.contains(it) } ->
                "नमस्ते! मैं DREAM AI हूँ। अभी इंटरनेट नहीं है, इसलिए पूरी AI बातचीत उपलब्ध नहीं है — लेकिन फोन के बहुत से काम मैं अभी भी कर सकती हूँ।"
            t.contains("कैसी हो") || t.contains("कैसी है") || t.contains("how are you") ->
                "मैं बिल्कुल ठीक हूँ! आप बताइए, मैं आपकी क्या मदद करूँ?"
            t.contains("कौन हो") || t.contains("तुम कौन") || t.contains("तुम्हारा नाम") || t.contains("your name") ->
                "मैं DREAM AI हूँ — आपकी AI साथी। मैं इंसान नहीं, एक AI हूँ, और अभी इंटरनेट के बिना भी आपके फोन के कई काम कर सकती हूँ।"
            t.contains("क्या कर सकती") || t.contains("क्या कर सकती हो") || t.contains("help") || t.contains("मदद") ->
                "मैं टॉर्च, आवाज़, Brightness, Music, YouTube, Apps, Settings, Alarm, Timer, Notes, Calculator, Battery, Date/Time, Calls/SMS और यादें संभाल सकती हूँ। पूरी AI बातचीत के लिए इंटरनेट चालू करें।"
            t.contains("धन्यवाद") || t.contains("शुक्रिया") || t.contains("thanks") || t.contains("thank you") ->
                "आपकी सेवा में हमेशा हाज़िर हूँ!"
            t.contains("अलविदा") || t.contains("बाय") || t.contains("bye") ->
                "अलविदा! फिर मिलते हैं।"
            t.contains("गुड मॉर्निंग") || t.contains("सुप्रभात") ->
                "गुड मॉर्निंग! आपका दिन शुभ हो।"
            t.contains("गुड नाइट") || t.contains("शुभ रात्रि") ->
                "गुड नाइट! आराम से सोइए।"
            t.contains("समय") || t.contains("time") || t.contains("तारीख") || t.contains("date") ->
                "अभी समय और तारीख बताने के लिए कहिए — मैं सीधे फोन की घड़ी से बता दूँगी।"
            else ->
                "अभी इंटरनेट नहीं है, इसलिए मैं यह पूरा AI जवाब नहीं दे सकती। $OFFLINE_CAPABILITY_LIST"
        }
    }
}
