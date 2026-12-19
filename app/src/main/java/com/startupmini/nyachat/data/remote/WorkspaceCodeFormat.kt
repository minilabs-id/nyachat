package com.startupmini.nyachat.data.remote

/**
 * FASE 2.1 — format kode undangan workspace.
 *
 * - Undangan baru: 6–12 karakter A-Z/0-9 (server membangkitkan 8 karakter dari
 *   alfabet tanpa karakter ambigu).
 * - PIN legacy 6–8 digit tetap diterima sebagai kode undangan (server
 *   `resolveAndRequestJoin` melakukan fallback ke workspace PIN lama).
 */
object WorkspaceCodeFormat {
    private val INVITE_RE = Regex("^[A-Z0-9]{6,12}$")
    private val LEGACY_PIN_RE = Regex("^\\d{6,8}$")

    /** Saring hanya ASCII alfanumerik lalu uppercase; batasi 12 karakter. */
    fun normalize(raw: String): String = buildString {
        for (c in raw) {
            if ((c in 'a'..'z') || (c in 'A'..'Z') || (c in '0'..'9')) {
                append(c.uppercaseChar())
            }
        }
    }.take(12)

    fun isValidInviteCode(code: String): Boolean = INVITE_RE.matches(code)

    fun isLegacyPin(code: String): Boolean = LEGACY_PIN_RE.matches(code)
}
