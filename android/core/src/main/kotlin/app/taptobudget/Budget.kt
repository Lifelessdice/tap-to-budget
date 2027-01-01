package app.taptobudget

import java.text.Normalizer
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import java.util.UUID

const val MAX_MINOR = 99_999_999_999L
private val stockholm = ZoneId.of("Europe/Stockholm")

fun currentMonth(at: Instant = Instant.now()): YearMonth = YearMonth.from(at.atZone(stockholm))

data class SpendingPace(val days: Int, val dailyMinor: Long, val nextWeekMinor: Long)

fun spendingPace(month: YearMonth, remainingMinor: Long, at: Instant = Instant.now()): SpendingPace {
    val today = at.atZone(stockholm).toLocalDate()
    val current = YearMonth.from(today)
    val days = when {
        month < current -> 0
        month == current -> month.lengthOfMonth() - today.dayOfMonth + 1
        else -> month.lengthOfMonth()
    }
    if (days == 0) return SpendingPace(0, 0, 0)
    val available = remainingMinor.coerceAtLeast(0)
    val nextWeek = minOf(7, days)
    return SpendingPace(days, available / days, available * nextWeek / days)
}

data class Purchase(
    val id: String,
    val merchant: String?,
    val amountMinor: Long?,
    val category: String?,
    val occurredAt: Instant,
    val dirty: Boolean,
    val confirmed: Boolean = false,
)

data class MerchantRule(val merchantKey: String, val category: String)

data class CategoryBalance(val name: String, val limitMinor: Long, val spentMinor: Long, val fixed: Boolean) {
    val remainingMinor: Long get() = limitMinor - spentMinor
}

data class BudgetSnapshot(
    val allowanceMinor: Long,
    val remainingMinor: Long,
    val awaitingMinor: Long,
    val categories: List<CategoryBalance>,
    val purchases: List<Purchase>,
)

fun summarizeBudget(
    allowanceMinor: Long,
    categories: List<CategoryBalance>,
    purchases: List<Purchase>,
): BudgetSnapshot {
    val spentByCategory = purchases.groupingBy { it.category }.fold(0L) { sum, item ->
        sum + (item.amountMinor ?: 0)
    }
    val balances = categories.map { it.copy(spentMinor = spentByCategory[it.name] ?: 0) }
    val fixed = balances.filter { it.fixed }
    val fixedCovered = fixed.sumOf { minOf(it.limitMinor, it.spentMinor) }
    val grossSpent = spentByCategory.values.sum()
    return BudgetSnapshot(
        allowanceMinor,
        allowanceMinor - (grossSpent - fixedCovered),
        spentByCategory[null] ?: 0,
        balances,
        purchases,
    )
}

fun merchantKey(merchant: String?): String? {
    if (merchant == null) return null
    val name = Normalizer.normalize(merchant, Normalizer.Form.NFC)
        .trim()
        .replace(Regex("[\\s\\p{Zs}]+"), " ")
        .lowercase(Locale.ROOT)
    return name.takeIf { it.length in 3..120 && it.any(Char::isLetter) && it !in vagueNames }
}

private val vagueNames = setOf(
    "unknown", "okänd", "wallet", "google wallet", "kortköp", "kortbetalning", "card purchase",
)

/** Notification key identifies the slot and Android's post time distinguishes separate uses of that slot. */
fun notificationPurchaseId(packageName: String, notificationKey: String, postedAtMillis: Long): String =
    UUID.nameUUIDFromBytes("notification-v1\u0000$packageName\u0000$notificationKey\u0000$postedAtMillis".toByteArray())
        .toString()

/** Evaluate the package gate before the platform adapter reads any notification extras. */
fun <T> readAllowedNotification(enabled: Boolean, sources: Set<String>, packageName: String, read: () -> T): T? =
    if (enabled && packageName in sources) read() else null
