package com.pooja.ai.assistant

/**
 * Pure decision + honest message policy for direct phone calls.
 *
 * Kept free of Android framework calls so JVM tests can verify that:
 * - ACTION_CALL is only chosen after confirmation and with CALL_PHONE granted;
 * - otherwise the runtime permission explanation flow runs first;
 * - a failed launch never produces a message claiming the call was placed.
 */
object DirectCallPlanner {

    enum class Phase { ACTION_CALL, REQUEST_PERMISSION }

    enum class DialerReason { PERMISSION_DENIED, CALL_FAILED }

    /** Route for an already-confirmed call based on the actual permission state. */
    fun initialPhase(hasCallPermission: Boolean): Phase =
        if (hasCallPermission) Phase.ACTION_CALL else Phase.REQUEST_PERMISSION

    /**
     * Direct Call mode: unambiguous single-contact/single-number calls execute
     * without an extra confirmation only when the user explicitly enabled it.
     */
    fun shouldDirectCall(directCallModeEnabled: Boolean, uniqueRecipient: Boolean): Boolean =
        directCallModeEnabled && uniqueRecipient

    fun directCallingDisabledMessage(displayName: String, number: String): String =
        "${displayName.ifBlank { "नंबर" }} ($number) के लिए Direct Call Mode बंद है — पुष्टि के बाद कॉल लगेगी।"

    fun emergencyCallRefusedMessage(number: String): String =
        "$number emergency नंबर है। सुरक्षा कारणों से DREAM AI emergency नंबर अपने-आप call नहीं करती — " +
            "कृपया Phone/Dialer खोलकर खुद Dial करें।"

    fun contactsPermissionRequiredMessage(displayName: String): String =
        "'$displayName' का नंबर ढूँढने के लिए Contacts अनुमति चाहिए। Settings > Apps > DREAM AI > Permissions में " +
            "Contacts allow करें, या सीधे नंबर बोलकर कॉल करें।"

    /** Explanation shown by the runtime-permission activity before requesting CALL_PHONE. */
    fun permissionRationale(displayName: String, number: String): String {
        val who = if (displayName.isBlank()) "इस नंबर" else "$displayName ($number)"
        return "सीधे कॉल लगाने के लिए Android को Phone (CALL_PHONE) permission चाहिए। " +
            "यह अनुमति सिर्फ़ तब इस्तेमाल होगी जब आप कॉल Confirm करें; कॉल कहीं भेजी या सेव नहीं की जाती। " +
            "आप अनुमति न दें तो भी $who का नंबर सिर्फ़ Dialer में खोला जाएगा — Call आप खुद दबाएँगे।"
    }

    fun callRequestedMessage(displayName: String): String {
        val who = displayName.ifBlank { "नंबर" }
        return "$who को कॉल करने का अनुरोध Phone app को भेजा गया है।"
    }

    fun dialerMessage(displayName: String, reason: DialerReason): String {
        val who = displayName.ifBlank { "नंबर" }
        return when (reason) {
            DialerReason.PERMISSION_DENIED ->
                "CALL_PHONE permission नहीं मिली, इसलिए Dialer में $who का नंबर खोल दिया है — Call दबाइए।"
            DialerReason.CALL_FAILED ->
                "सीधा कॉल शुरू नहीं हो सका, इसलिए Dialer में $who का नंबर खोल दिया है — Call दबाइए।"
        }
    }

    fun failureMessage(): String =
        "Dialer नहीं खुल सका — कॉल नहीं लगा। कृपया फोन का Phone app जाँचें।"

    fun cancelledMessage(): String = "कॉल रद्द कर दिया गया।"

    fun permissionTimeoutMessage(): String =
        "Phone permission का जवाब नहीं मिला — कॉल नहीं लगा। कृपया फिर से कोशिश करें।"
}
