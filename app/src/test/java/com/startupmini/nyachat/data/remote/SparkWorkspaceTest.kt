package com.startupmini.nyachat.data.remote

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SPARK (r1.9): alur workspace tanpa Cloud Functions. Tes murni untuk kontrak
 * format yang dipakai jalur Firestore langsung (PIN/kode undangan, kapasitas).
 */
class SparkWorkspaceTest {

    @Test
    fun `pin legacy 6-8 digit dikenali sebagai id keluarga`() {
        assertTrue(WorkspaceCodeFormat.isLegacyPin("12345678"))
        assertTrue(WorkspaceCodeFormat.isLegacyPin("123456"))
        assertFalse(WorkspaceCodeFormat.isLegacyPin("123456789"))
        assertFalse(WorkspaceCodeFormat.isLegacyPin("ABCD2345"))
    }

    @Test
    fun `kode undangan alfanumerik 6-12 karakter diterima`() {
        assertTrue(WorkspaceCodeFormat.isValidInviteCode("ABCD2345"))
        assertTrue(WorkspaceCodeFormat.isValidInviteCode("ABC234"))
        assertFalse(WorkspaceCodeFormat.isValidInviteCode("ABC"))
        assertFalse(WorkspaceCodeFormat.isValidInviteCode("ABCD234567890"))
    }

    @Test
    fun `normalize menyaring non alfanumerik dan uppercase`() {
        assertTrue(WorkspaceCodeFormat.normalize(" ab-cd 1234 ") == "ABCD1234")
        assertTrue(WorkspaceCodeFormat.normalize("") == "")
    }

    @Test
    fun `kapasitas plan free 2 dan pro 6 - guard approve klien`() {
        assertTrue(MembershipManager.memberLimitFor("free") == 2)
        assertTrue(MembershipManager.memberLimitFor("pro") == 6)
    }
}
