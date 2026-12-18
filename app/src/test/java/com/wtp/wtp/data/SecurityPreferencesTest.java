package com.wtp.wtp.data;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for Phase 1 PIN format validation and salted SHA-256 hashing.
 */
public class SecurityPreferencesTest {

    @Test
    public void isValidPinFormat_acceptsFourDigits() {
        assertTrue(SecurityPreferences.isValidPinFormat("0000"));
        assertTrue(SecurityPreferences.isValidPinFormat("4829"));
    }

    @Test
    public void isValidPinFormat_rejectsInvalidInputs() {
        assertFalse(SecurityPreferences.isValidPinFormat(null));
        assertFalse(SecurityPreferences.isValidPinFormat(""));
        assertFalse(SecurityPreferences.isValidPinFormat("123"));
        assertFalse(SecurityPreferences.isValidPinFormat("12345"));
        assertFalse(SecurityPreferences.isValidPinFormat("12a4"));
    }

    @Test
    public void hashPin_isDeterministicForSameSaltAndDifferentAcrossSalts() {
        String hashA1 = SecurityPreferences.hashPin("2580", "salt_alpha");
        String hashA2 = SecurityPreferences.hashPin("2580", "salt_alpha");
        String hashB = SecurityPreferences.hashPin("2580", "salt_beta");

        assertEquals(64, hashA1.length());
        assertEquals(hashA1, hashA2);
        assertNotEquals(hashA1, hashB);
    }
}
