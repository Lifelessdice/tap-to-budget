package app.taptobudget

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import java.time.Instant
import java.util.UUID

/** Runs with adb against a throwaway database in the target app's private directory. */
class OfflineBudgetInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val app = targetContext
        val dbName = "synthetic-${UUID.randomUUID()}.db"
        val result = Bundle()
        val code = try {
            runScenario { BudgetStore(app, dbName) }
            result.putString("stream", "\nSynthetic SQLite capture, reopen, correction, rule, and sync-state checks passed.\n")
            Activity.RESULT_OK
        } catch (failure: Throwable) {
            result.putString("stream", "\n${failure.stackTraceToString()}\n")
            Activity.RESULT_CANCELED
        } finally {
            app.deleteDatabase(dbName)
        }
        finish(code, result)
    }

    private fun runScenario(open: () -> BudgetStore) {
        val at = Instant.parse("2027-01-19T16:42:00Z")
        val month = currentMonth(at)
        val first = "synthetic-first"
        val second = "synthetic-second"
        val payment = ParsedPurchase("MARKET 042", 7_500)
        open().use { store ->
            store.saveBudget(month, 100_000)
            store.saveCategory(month, "groceries", 40_000, fixed = false)
            val seed = BudgetSeed(month, 110_000, mapOf("groceries" to 50_000L, "fun" to 30_000L,
                "household" to 10_000L, "miscellaneous" to 10_000L, "buffer" to 10_000L, "fixed" to 50_000L))
            store.finishSync(emptyMap(), emptySet(), emptySet(), seed)
            val nextMonth = store.snapshot(month.plusMonths(1))
            check(nextMonth.allowanceMinor == 100_000L)
            check(nextMonth.categories.single { it.name == "groceries" }.limitMinor == 40_000L)
            check(store.recordNotification(first, payment, at, "wallet"))
            check(!store.recordNotification(first, payment, at, "wallet"))
            val snapshot = store.snapshot(month)
            check(snapshot.remainingMinor == 92_500L)
            check(snapshot.awaitingMinor == 7_500L)
            check(snapshot.purchases.size == 1)
        }
        open().use { store ->
            val originalRevision = store.pendingSync().single().revision
            store.correct(first, "groceries", remember = true)
            check(store.snapshot(month).remainingMinor == 92_500L)
            check(store.snapshot(month).categories.single { it.name == "groceries" }.remainingMinor == 32_500L)
            check(store.snapshot(month).awaitingMinor == 0L)
            store.finishSync(mapOf(first to originalRevision), emptySet(), setOf(MerchantRule("market 042", "fun")))
            check(store.pendingSync().single().revision > originalRevision)
            check(store.suggestions().isEmpty())
        }
        open().use { store ->
            check(store.recordNotification(second, payment, at.plusSeconds(1), "wallet"))
            val snapshot = store.snapshot(month)
            check(snapshot.purchases.size == 2)
            check(snapshot.purchases.all { it.category == "groceries" })
            check(snapshot.remainingMinor == 85_000L)
            check(snapshot.categories.single { it.name == "groceries" }.remainingMinor == 25_000L)
            val revisions = store.pendingSync().associate { it.purchase.id to it.revision }
            store.finishSync(revisions, setOf(first, second), emptySet())
            store.finishSync(revisions, setOf(first, second), emptySet())
            check(store.pendingSync().isEmpty())
            check(store.snapshot(month).purchases.count { it.confirmed } == 2)
            check(store.snapshot(month).remainingMinor == 85_000L)
            val refund = store.recordRefund(first, 2_500, at.plusSeconds(2))
            check(store.snapshot(month).remainingMinor == 87_500L)
            check(store.pendingSync().single().purchase.id == refund)
            store.deletePurchase(refund)
            val tombstone = store.pendingSync().single()
            check(tombstone.deleted && tombstone.revision == 2L)
            check(store.snapshot(month).remainingMinor == 85_000L)
        }
    }
}
