package com.pooja.ai

import com.pooja.ai.assistant.DirectCallPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectCallPlannerTest {

    @Test
    fun directCallOnlyWhenPermissionGranted() {
        assertEquals(DirectCallPlanner.Phase.ACTION_CALL, DirectCallPlanner.initialPhase(true))
        assertEquals(DirectCallPlanner.Phase.REQUEST_PERMISSION, DirectCallPlanner.initialPhase(false))
    }

    @Test
    fun directCallModeOnlyAutoCallsUnambiguousUniqueRecipient() {
        assertTrue(DirectCallPlanner.shouldDirectCall(directCallModeEnabled = true, uniqueRecipient = true))
        assertFalse(DirectCallPlanner.shouldDirectCall(directCallModeEnabled = false, uniqueRecipient = true))
        assertFalse(DirectCallPlanner.shouldDirectCall(directCallModeEnabled = true, uniqueRecipient = false))
        assertFalse(DirectCallPlanner.shouldDirectCall(directCallModeEnabled = false, uniqueRecipient = false))
        val disabled = DirectCallPlanner.directCallingDisabledMessage("Rahul", "9876543210")
        assertTrue(disabled.contains("Direct Call Mode"))
        assertTrue(disabled.contains("Rahul"))
    }

    @Test
    fun emergencyNumbersAreRefusedAndContactsPermissionHasGuidance() {
        val refused = DirectCallPlanner.emergencyCallRefusedMessage("112")
        assertTrue(refused.contains("emergency"))
        assertTrue(refused.contains("112"))
        assertTrue(refused.contains("Dialer"))
        assertFalse(refused.contains("लग गई"))
        val contacts = DirectCallPlanner.contactsPermissionRequiredMessage("Rahul")
        assertTrue(contacts.contains("Contacts"))
        assertTrue(contacts.contains("Rahul"))
    }

    @Test
    fun permissionRationaleExplainsUseAndDialerFallback() {
        val rationale = DirectCallPlanner.permissionRationale("राहुल", "+919876543210")
        assertTrue(rationale.contains("CALL_PHONE"))
        assertTrue(rationale.contains("राहुल"))
        assertTrue(rationale.contains("+919876543210"))
        assertTrue(rationale.contains("Dialer"))
        assertTrue(rationale.contains("Confirm"))
    }

    @Test
    fun denialAndFailureFallBackToDialerHonestly() {
        val denied = DirectCallPlanner.dialerMessage("राहुल", DirectCallPlanner.DialerReason.PERMISSION_DENIED)
        assertTrue(denied.contains("Dialer"))
        assertTrue(denied.contains("राहुल"))
        assertTrue(denied.contains("Call दबाइए"))

        val failed = DirectCallPlanner.dialerMessage("राहुल", DirectCallPlanner.DialerReason.CALL_FAILED)
        assertTrue(failed.contains("Dialer"))
        assertTrue(failed.contains("शुरू नहीं हो सका"))

        val failure = DirectCallPlanner.failureMessage()
        assertTrue(failure.contains("कॉल नहीं लगा"))
        assertFalse(failure.contains("लग गया"))

        val requested = DirectCallPlanner.callRequestedMessage("राहुल")
        assertTrue(requested.contains("अनुरोध"))
        assertFalse(requested.contains("बात हो रही है"))
        val timeout = DirectCallPlanner.permissionTimeoutMessage()
        assertTrue(timeout.contains("कॉल नहीं लगा"))
        assertTrue(DirectCallPlanner.cancelledMessage().contains("रद्द"))
    }
}
