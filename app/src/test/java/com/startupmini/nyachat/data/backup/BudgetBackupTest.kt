package com.startupmini.nyachat.data.backup

import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.data.local.CategoryBudget
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** FASE 3.1: backup/restore anggaran per kategori + kompatibilitas backup lama. */
class BudgetBackupTest {

    @Test
    fun `budgets ikut tersimpan dan terparse dengan nilai yang sama`() {
        val budgets = listOf(
            CategoryBudget(
                category = Constants.Categories.FOOD,
                monthlyLimitAmount = 1_500_000.0,
                alertThresholdPercent = 75,
                updatedAt = 1_752_000_000_000L
            ),
            CategoryBudget(
                category = Constants.Categories.TRANSPORT,
                monthlyLimitAmount = 400_000.0,
                alertThresholdPercent = 90,
                updatedAt = 1_752_000_111_000L
            )
        )
        val json = DataExporter.buildBackupJson(
            transactions = emptyList(),
            messages = emptyList(),
            versionName = "test",
            familyId = "1234",
            budgets = budgets
        )
        val parsed = DataExporter.parseBackupJson(json)!!
        val restored = parsed.budgets!!
        assertEquals(2, restored.size)
        val food = restored.first { it.category == Constants.Categories.FOOD }
        assertEquals(1_500_000.0, food.monthlyLimitAmount, 0.001)
        assertEquals(75, food.alertThresholdPercent)
        assertEquals(1_752_000_000_000L, food.updatedAt)
        val transport = restored.first { it.category == Constants.Categories.TRANSPORT }
        assertEquals(400_000.0, transport.monthlyLimitAmount, 0.001)
        assertEquals(90, transport.alertThresholdPercent)
    }

    @Test
    fun `backup lama tanpa field budgets menghasilkan budgets null`() {
        val old = JSONObject()
            .put("app", "Nyachat")
            .put("format", 1)
            .put("transactions", JSONArray())
            .put("messages", JSONArray())
            .toString()
        val parsed = DataExporter.parseBackupJson(old)!!
        assertNull(parsed.budgets)
    }

    @Test
    fun `entri anggaran tidak valid di backup dilewati saat parse`() {
        val root = JSONObject()
            .put("app", "Nyachat")
            .put("format", 1)
            .put("transactions", JSONArray())
            .put("messages", JSONArray())
            .put(
                "budgets",
                JSONArray()
                    .put(JSONObject().put("category", "").put("monthlyLimitAmount", 100000.0))
                    .put(JSONObject().put("category", "Transportasi").put("monthlyLimitAmount", 0.0))
                    .put(
                        JSONObject()
                            .put("category", "Transportasi")
                            .put("monthlyLimitAmount", 250000.0)
                            .put("alertThresholdPercent", 500)
                    )
            )
        val parsed = DataExporter.parseBackupJson(root.toString())!!
        val budgets = parsed.budgets!!
        assertEquals(1, budgets.size)
        assertEquals("Transportasi", budgets.first().category)
        assertEquals(250_000.0, budgets.first().monthlyLimitAmount, 0.001)
        // Ambang di luar 1..100 dijepit ke 100.
        assertEquals(100, budgets.first().alertThresholdPercent)
        assertTrue(parsed.budgets != null)
    }
}
