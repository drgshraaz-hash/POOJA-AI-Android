package com.pooja.ai

import com.pooja.ai.assistant.ContactMatcher
import com.pooja.ai.assistant.ContactPhoneRow
import com.pooja.ai.assistant.ContactResolution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactMatcherTest {

    @Test
    fun transliteratesDevanagariNamesToComparableLatin() {
        assertEquals("rahul", ContactMatcher.transliterateDevanagari("राहुल"))
        assertTrue(ContactMatcher.transliterateDevanagari("कोमल").startsWith("komal"))
        assertTrue(ContactMatcher.normalizeName("राहुल").isNotBlank())
        assertTrue(ContactMatcher.normalizeName("Rahul").isNotBlank())
    }

    @Test
    fun exactNameMatchResolvesUniqueNumber() {
        val rows = listOf(
            ContactPhoneRow(1L, "Rahul Sharma", "+91 98765 43210"),
            ContactPhoneRow(2L, "Komal Verma", "+91 91234 56789")
        )
        val result = ContactMatcher.resolve("rahul sharma", rows)
        assertTrue(result is ContactResolution.Unique)
        result as ContactResolution.Unique
        assertEquals("Rahul Sharma", result.displayName)
        assertEquals("+91 98765 43210", result.number)
        assertEquals(1L, result.contactId)
    }

    @Test
    fun devanagariQueryMatchesStoredLatinContact() {
        val rows = listOf(
            ContactPhoneRow(1L, "Rahul", "9876543210"),
            ContactPhoneRow(2L, "Komal", "9123456789")
        )
        val result = ContactMatcher.resolve("राहुल", rows)
        assertTrue(result is ContactResolution.Unique)
        assertEquals("Rahul", (result as ContactResolution.Unique).displayName)
    }

    @Test
    fun hinglishAliasMatchesMom() {
        val rows = listOf(ContactPhoneRow(3L, "Mami", "9988776655"))
        val result = ContactMatcher.resolve("mummy", rows)
        assertTrue(result is ContactResolution.Unique)
        assertEquals("Mami", (result as ContactResolution.Unique).displayName)
    }

    @Test
    fun duplicateNamesAreAmbiguousNeverGuessed() {
        val rows = listOf(
            ContactPhoneRow(1L, "Rahul Sharma", "9876543210"),
            ContactPhoneRow(2L, "Rahul Sharma", "9123456789")
        )
        val result = ContactMatcher.resolve("Rahul Sharma", rows)
        assertTrue(result is ContactResolution.Ambiguous)
        result as ContactResolution.Ambiguous
        assertEquals("multiple_contacts", result.reason)
        assertEquals(2, result.options.size)
    }

    @Test
    fun singleContactWithMultipleNumbersIsAmbiguous() {
        val rows = listOf(
            ContactPhoneRow(1L, "Rahul", "9876543210"),
            ContactPhoneRow(1L, "Rahul", "9123456789")
        )
        val result = ContactMatcher.resolve("Rahul", rows)
        assertTrue(result is ContactResolution.Ambiguous)
        result as ContactResolution.Ambiguous
        assertEquals("multiple_numbers", result.reason)
        assertEquals(2, result.options.size)
    }

    @Test
    fun duplicateSameNumberRowsAreDeduplicated() {
        val rows = listOf(
            ContactPhoneRow(1L, "Rahul", "9876543210"),
            ContactPhoneRow(1L, "Rahul", "+91 98765 43210")
        )
        val result = ContactMatcher.resolve("Rahul", rows)
        assertTrue(result is ContactResolution.Unique)
    }

    @Test
    fun partialExactNameMatchesWhenUnique() {
        val rows = listOf(
            ContactPhoneRow(1L, "Rahul Sharma", "9876543210"),
            ContactPhoneRow(2L, "Rahul Verma", "9123456789")
        )
        val result = ContactMatcher.resolve("Rahul Verma", rows)
        assertTrue(result is ContactResolution.Unique)
        assertEquals("Rahul Verma", (result as ContactResolution.Unique).displayName)
    }

    @Test
    fun weakSubstringDoesNotMatchWrongContact() {
        val rows = listOf(ContactPhoneRow(1L, "Sharma", "9876543210"))
        val result = ContactMatcher.resolve("ram", rows)
        assertTrue(result is ContactResolution.None)
    }

    @Test
    fun emergencyNumbersAreDetectedAccurately() {
        assertTrue(ContactMatcher.isEmergencyNumber("100"))
        assertTrue(ContactMatcher.isEmergencyNumber("112"))
        assertTrue(ContactMatcher.isEmergencyNumber("+91 112"))
        assertTrue(ContactMatcher.isEmergencyNumber("108"))
        assertTrue(ContactMatcher.isEmergencyNumber("911"))
        assertFalse(ContactMatcher.isEmergencyNumber("9876543210"))
        assertFalse(ContactMatcher.isEmergencyNumber(""))
    }

    @Test
    fun normalizesIndianPrefixesAndZeroPrefix() {
        assertEquals("9876543210", ContactMatcher.normalizeNumber("+91 98765 43210"))
        assertEquals("9876543210", ContactMatcher.normalizeNumber("09876543210"))
        assertEquals("9876543210", ContactMatcher.normalizeNumber("98765-43210"))
    }
}
