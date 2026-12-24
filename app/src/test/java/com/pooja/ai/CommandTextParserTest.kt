package com.pooja.ai

import com.pooja.ai.assistant.CommandTextParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CommandTextParserTest {

    @Test
    fun contactNamesContainingCommandWordsAreNotCorrupted() {
        assertEquals("राहुल", CommandTextParser.extractRecipientName("राहुल को कॉल लगाओ"))
        assertEquals("कोमल", CommandTextParser.extractRecipientName("कोमल को कॉल कर दो"))
        assertEquals("करन", CommandTextParser.extractRecipientName("करन को फोन करो"))
        assertEquals("परवीन", CommandTextParser.extractRecipientName("परवीन को कॉल लगाओ"))
        assertEquals("जान", CommandTextParser.extractRecipientName("मेरी जान को कॉल करो"))
    }

    @Test
    fun extractsFormattedIndianAndInternationalNumbers() {
        assertEquals(
            "9876543210",
            CommandTextParser.findPhoneNumberInMessage("राहुल को 98765 43210 पर कॉल करो")
        )
        assertEquals(
            "+919876543210",
            CommandTextParser.findPhoneNumberInMessage("+91-98765-43210 को फोन करो")
        )
        assertNull(CommandTextParser.findPhoneNumberInMessage("राहुल को कॉल करो"))
    }

    @Test
    fun resolvesDuplicateContactChoiceByOrdinalNumberOrName() {
        val options = listOf(
            "राहुल शर्मा" to "+919876543210",
            "राहुल वर्मा" to "+919876543211",
            "राहुल गुप्ता" to "+919876543212"
        )
        assertEquals(options[0], CommandTextParser.resolveContactChoice("पहला", options))
        assertEquals(options[1], CommandTextParser.resolveContactChoice("दूसरा वाला", options))
        assertEquals(options[2], CommandTextParser.resolveContactChoice("9876543212", options))
        assertEquals(options[1], CommandTextParser.resolveContactChoice("राहुल वर्मा", options))
        assertNull(CommandTextParser.resolveContactChoice("कुछ और", options))
    }
}
