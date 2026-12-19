package com.startupmini.nyachat.data.repository

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.data.local.AppDatabase
import com.startupmini.nyachat.data.local.RecurringRule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

/** FASE 3.2: CRUD aturan + auto-post jatuh tempo (idempoten, catch-up, batas). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecurringRepositoryTest {

    private lateinit var db: AppDatabase
    private lateinit var repository: FinanceRepository

    private fun ts(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        Calendar.getInstance().apply {
            clear()
            set(year, month - 1, day, hour, 0, 0)
        }.timeInMillis

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = FinanceRepository(db, db.chatMessageDao(), db.transactionDao(), db.pendingOpDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `saveRecurringRule valid menyimpan dan menolak input tidak valid`() = runBlocking {
        val ok = repository.saveRecurringRule(
            cloudId = null,
            title = "Listrik",
            type = Constants.TransactionTypes.EXPENSE,
            category = Constants.Categories.UTILITIES,
            amount = 450_000.0,
            cadence = "MONTHLY",
            dayOfCycle = 15,
            loggedBy = "Suami"
        )
        assertTrue(ok)
        val rules = repository.allRecurringRules.first()
        assertEquals(1, rules.size)
        val rule = rules.first()
        assertEquals("Listrik", rule.title)
        assertEquals(450_000.0, rule.amount, 0.001)
        assertEquals("MONTHLY", rule.cadence)
        assertEquals(15, rule.dayOfCycle)
        assertTrue(rule.nextRunAt > System.currentTimeMillis() - 1000L)
        assertNotNull(rule.cloudId)

        assertFalse(
            repository.saveRecurringRule(
                null, "X", Constants.TransactionTypes.EXPENSE, Constants.Categories.FOOD,
                0.0, "MONTHLY", 1, loggedBy = "Suami"
            )
        )
        assertFalse(
            repository.saveRecurringRule(
                null, "X", Constants.TransactionTypes.EXPENSE, Constants.Categories.FOOD,
                1000.0, "DAILY", 1, loggedBy = "Suami"
            )
        )
        assertFalse(
            repository.saveRecurringRule(
                null, "  ", Constants.TransactionTypes.EXPENSE, Constants.Categories.FOOD,
                1000.0, "MONTHLY", 1, loggedBy = "Suami"
            )
        )
        assertEquals(1, repository.allRecurringRules.first().size)
    }

    @Test
    fun `auto-post mencatat semua siklus jatuh tempo dan idempoten`() = runBlocking {
        db.recurringRuleDao().upsert(
            RecurringRule(
                cloudId = "rule-rent",
                title = "Sewa Rumah",
                type = Constants.TransactionTypes.EXPENSE,
                category = Constants.Categories.UTILITIES,
                amount = 1_500_000.0,
                cadence = "MONTHLY",
                dayOfCycle = 31,
                nextRunAt = ts(2026, 1, 31, 0),
                loggedBy = "Suami"
            )
        )
        val now = ts(2026, 4, 1)
        val postings = repository.processDueRecurringRules(now)
        assertEquals(1, postings.size)
        assertEquals(3, postings.first().occurrences)
        assertEquals(4_500_000.0, postings.first().totalAmount, 0.001)

        val txs = db.transactionDao().getAllTransactions().first()
        assertEquals(3, txs.size)
        assertEquals(
            setOf(
                "rule-rent_${ts(2026, 1, 31, 0)}",
                "rule-rent_${ts(2026, 2, 28, 0)}",
                "rule-rent_${ts(2026, 3, 31, 0)}"
            ),
            txs.mapNotNull { it.cloudId }.toSet()
        )
        val updated = db.recurringRuleDao().getByCloudId("rule-rent")!!
        assertEquals(ts(2026, 4, 30, 0), updated.nextRunAt)

        // Panggilan ulang pada waktu sama tidak menggandakan transaksi.
        val again = repository.processDueRecurringRules(now)
        assertTrue(again.isEmpty())
        assertEquals(3, db.transactionDao().getAllTransactions().first().size)

        // Satu siklus berikutnya.
        val next = repository.processDueRecurringRules(ts(2026, 5, 1))
        assertEquals(1, next.first().occurrences)
        assertEquals(4, db.transactionDao().getAllTransactions().first().size)
        assertEquals(ts(2026, 5, 31, 0), db.recurringRuleDao().getByCloudId("rule-rent")!!.nextRunAt)
    }

    @Test
    fun `aturan nonaktif atau autoPost false tidak diproses`() = runBlocking {
        db.recurringRuleDao().upsert(
            RecurringRule(
                cloudId = "inactive", title = "Nonaktif", type = Constants.TransactionTypes.EXPENSE,
                category = Constants.Categories.FOOD, amount = 100_000.0, cadence = "MONTHLY",
                dayOfCycle = 1, nextRunAt = ts(2026, 1, 1, 0), isActive = false
            )
        )
        db.recurringRuleDao().upsert(
            RecurringRule(
                cloudId = "manual", title = "Manual", type = Constants.TransactionTypes.EXPENSE,
                category = Constants.Categories.FOOD, amount = 100_000.0, cadence = "MONTHLY",
                dayOfCycle = 1, nextRunAt = ts(2026, 1, 1, 0), autoPost = false
            )
        )
        val postings = repository.processDueRecurringRules(ts(2026, 3, 1))
        assertTrue(postings.isEmpty())
        assertTrue(db.transactionDao().getAllTransactions().first().isEmpty())
    }

    @Test
    fun `deleteRecurringRule menghapus lokal`() = runBlocking {
        db.recurringRuleDao().upsert(
            RecurringRule(
                cloudId = "del", title = "Hapus", type = Constants.TransactionTypes.EXPENSE,
                category = Constants.Categories.FOOD, amount = 100_000.0, cadence = "WEEKLY",
                dayOfCycle = 1, nextRunAt = ts(2026, 3, 1, 0)
            )
        )
        repository.deleteRecurringRule("del")
        assertTrue(repository.allRecurringRules.first().isEmpty())
    }
}
