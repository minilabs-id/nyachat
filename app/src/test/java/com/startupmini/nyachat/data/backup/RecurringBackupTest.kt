package com.startupmini.nyachat.data.backup

import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.data.local.RecurringRule
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** FASE 3.2: backup/restore aturan transaksi berulang + kompatibilitas backup lama. */
class RecurringBackupTest {

    @Test
    fun `recurringRules round-trip lewat backup JSON`() {
        val rule = RecurringRule(
            cloudId = "rule-1",
            title = "Internet Bulanan",
            type = Constants.TransactionTypes.EXPENSE,
            category = Constants.Categories.UTILITIES,
            amount = 350_000.0,
            cadence = "MONTHLY",
            dayOfCycle = 20,
            nextRunAt = 1_770_000_000_000L,
            autoPost = true,
            isActive = true,
            loggedBy = "Suami",
            createdAt = 1_750_000_000_000L,
            updatedAt = 1_760_000_000_000L
        )
        val json = DataExporter.buildBackupJson(
            transactions = emptyList(),
            messages = emptyList(),
            versionName = "test",
            familyId = "ws",
            recurringRules = listOf(rule)
        )
        val parsed = DataExporter.parseBackupJson(json)!!
        val rules = parsed.recurringRules!!
        assertEquals(1, rules.size)
        val r = rules.first()
        assertEquals("rule-1", r.cloudId)
        assertEquals("Internet Bulanan", r.title)
        assertEquals(Constants.TransactionTypes.EXPENSE, r.type)
        assertEquals(Constants.Categories.UTILITIES, r.category)
        assertEquals(350_000.0, r.amount, 0.001)
        assertEquals("MONTHLY", r.cadence)
        assertEquals(20, r.dayOfCycle)
        assertEquals(1_770_000_000_000L, r.nextRunAt)
        assertTrue(r.autoPost)
        assertTrue(r.isActive)
        assertEquals("Suami", r.loggedBy)
        assertEquals(1_750_000_000_000L, r.createdAt)
        assertEquals(1_760_000_000_000L, r.updatedAt)
    }

    @Test
    fun `backup lama tanpa recurringRules menghasilkan null`() {
        val old = JSONObject()
            .put("app", "Nyachat")
            .put("format", 1)
            .put("transactions", JSONArray())
            .put("messages", JSONArray())
            .toString()
        assertNull(DataExporter.parseBackupJson(old)!!.recurringRules)
    }

    @Test
    fun `aturan tidak valid di backup dibuang saat parse`() {
        val root = JSONObject()
            .put("app", "Nyachat")
            .put("format", 1)
            .put("transactions", JSONArray())
            .put("messages", JSONArray())
            .put(
                "recurringRules",
                JSONArray()
                    .put(JSONObject().put("cloudId", "x").put("title", "").put("amount", 1000.0))
                    .put(
                        JSONObject().put("cloudId", "ok").put("title", "Gaji").put("amount", 5_000_000.0)
                            .put("type", Constants.TransactionTypes.INCOME)
                            .put("category", Constants.Categories.SALARY)
                            .put("cadence", "MONTHLY").put("dayOfCycle", 25)
                            .put("nextRunAt", 123L)
                    )
            )
        val rules = DataExporter.parseBackupJson(root.toString())!!.recurringRules!!
        assertEquals(1, rules.size)
        assertEquals("ok", rules.first().cloudId)
        assertEquals(5_000_000.0, rules.first().amount, 0.001)
    }
}
