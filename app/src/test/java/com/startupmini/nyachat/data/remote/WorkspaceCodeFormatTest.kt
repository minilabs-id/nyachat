package com.startupmini.nyachat.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceCodeFormatTest {

    @Test
    fun `normalize menyaring non alfanumerik uppercase dan membatasi 12 karakter`() {
        assertEquals("ABC234", WorkspaceCodeFormat.normalize(" ab-c 234! "))
        assertEquals("ABCDEFGHIJKL", WorkspaceCodeFormat.normalize("abcdefghijklmnop"))
        assertEquals("", WorkspaceCodeFormat.normalize("--- !!!"))
    }

    @Test
    fun `kode undangan valid 6 sampai 12 alfanumerik`() {
        assertTrue(WorkspaceCodeFormat.isValidInviteCode("ABCDEFGH"))
        assertTrue(WorkspaceCodeFormat.isValidInviteCode("ABC234"))
        assertTrue(WorkspaceCodeFormat.isValidInviteCode("12345678"))
        assertFalse(WorkspaceCodeFormat.isValidInviteCode("ABC"))
        assertFalse(WorkspaceCodeFormat.isValidInviteCode("abcdefgh"))
        assertFalse(WorkspaceCodeFormat.isValidInviteCode("ABCDEFGHIJKLM"))
        assertFalse(WorkspaceCodeFormat.isValidInviteCode("ABC-DEFG"))
    }

    @Test
    fun `PIN legacy dikenali terpisah dari kode undangan umum`() {
        assertTrue(WorkspaceCodeFormat.isLegacyPin("123456"))
        assertTrue(WorkspaceCodeFormat.isLegacyPin("12345678"))
        assertFalse(WorkspaceCodeFormat.isLegacyPin("123456789"))
        assertFalse(WorkspaceCodeFormat.isLegacyPin("ABCDEFGH"))
        // PIN 6/8 digit tetap diterima sebagai input join karena juga alfanumerik.
        assertTrue(WorkspaceCodeFormat.isValidInviteCode("12345678"))
    }
}
