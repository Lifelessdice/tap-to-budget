package app.taptobudget

import java.time.Instant
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineBudgetTest {
    private val time = Instant.parse("2027-01-19T16:42:00Z")
    private val groceries = CategoryBalance("groceries", 40_000, 0, false)

    @Test
    fun walletOnlyFieldsAndRedaction() {
        val sample = ParsedPurchase("MARKET 042", 7500)
        assertEquals(sample, parseWalletNotification("MARKET 042", "75,00 kr"))
        assertEquals(sample, parseWalletNotification("SEK 75.00", "MARKET 042"))
        assertNull(parsePurchaseNotification("MARKET 042", "75,00 kr"))
        for (invalid in listOf("Erbjudande", "Balance", "Refund", "Card 1234", "PIN 123456", "Bonus", "Account")) {
            assertNull(parseWalletNotification(invalid, "75,00 kr"))
        }
        assertNull(parseWalletNotification("MARKET", "75,00 kr\nSaldo 100 kr"))
        assertNull(parsePurchaseNotification("Paid: Verification code 123456", "75,00 kr")?.merchant)
    }

    @Test
    fun acceptsSwedishAndEnglishSekWithoutFloatingPoint() {
        val cases = mapOf(
            "75,00 kr" to 7_500L,
            "SEK 75.00" to 7_500L,
            "1\u00a0234,56 kr" to 123_456L,
            "1\u202f234,56 kr" to 123_456L,
            "1,234.56 SEK" to 123_456L,
            "1.234,56 kr" to 123_456L,
            "1 234 kr" to 123_400L,
            "75,5" to 7_550L,
        )
        for ((text, expected) in cases) assertEquals(text, expected, parseSekAmount(text))
        for (text in listOf("1,234", "1.234", "75,0000", "12 34", "12,345,67", "-75,00 kr", "€75,00", "1e4", "0.001")) {
            assertNull(text, parseSekAmount(text))
        }
    }

    @Test
    fun identifiesPaymentsAndLeavesUncertainAmountForReview() {
        assertEquals(ParsedPurchase("MARKET 042", 7_500), parsePurchaseNotification("Kortköp: MARKET 042", "75,00 kr"))
        assertEquals(ParsedPurchase("MARKET 042", 7_500), parsePurchaseNotification("Card purchase at MARKET 042", "SEK 75.00"))
        assertEquals(ParsedPurchase("MARKET 042", null), parsePurchaseNotification("Kortköp: MARKET 042", "Belopp saknas"))
        assertEquals(ParsedPurchase(null, 7_500), parsePurchaseNotification("Kortköp", "75,00 kr"))
        assertEquals(ParsedPurchase("MARKET 042", null), parsePurchaseNotification("Kortköp: MARKET 042", "75 kr\n1 000 kr"))
        assertEquals(ParsedPurchase("MARKET 042", null), parsePurchaseNotification("Kortköp: MARKET 042", "Tillgängligt saldo 75,00 kr"))
        assertEquals(ParsedPurchase("MARKET 042", 7_500), parsePurchaseNotification("Kortköp: MARKET 042", "Belopp: 75,00 kr"))
        assertNull(parsePurchaseNotification("Erbjudande från MARKET 042", "75,00 kr"))
        assertNull(parsePurchaseNotification("Kortköp: MARKET 042", "Återbetalning 75,00 kr"))
    }

    @Test
    fun browserCaptureCheckLeavesAmountUnknownAndRequiresSelectedSource() {
        val source = "com.android.chrome"
        fun parseAlert() = parsePurchaseNotification(
            "Card purchase: TEST MARKET", "Tap to Budget capture check. No money spent."
        )
        val parsed = readAllowedNotification(true, setOf(source), source) { parseAlert() }
        assertEquals(ParsedPurchase("TEST MARKET", null), parsed)
        val total = summarizeBudget(100_000, listOf(groceries), listOf(purchase("check", parsed?.amountMinor, null)))
        assertEquals(100_000L, total.remainingMinor)
        assertEquals(0L, total.awaitingMinor)
        var read = false
        assertNull(readAllowedNotification(true, emptySet(), source) { read = true; parseAlert() })
        assertFalse(read)
    }

    @Test
    fun rejectsUnselectedSourcesBeforeReadingContent() {
        var read = false
        val sources = setOf("example.wallet")
        assertNull(readAllowedNotification(false, sources, "example.wallet") { read = true })
        assertNull(readAllowedNotification(true, sources, "example.offer") { read = true })
        assertFalse(read)
        readAllowedNotification(true, sources, "example.wallet") { read = true }
        assertTrue(read)
    }

    @Test
    fun sameEventReplaysButEqualPurchasesUseDistinctIds() {
        val first = notificationPurchaseId("example.wallet", "slot", 100L)
        assertEquals(first, notificationPurchaseId("example.wallet", "slot", 100L))
        assertNotEquals(first, notificationPurchaseId("example.wallet", "other-slot", 100L))
        assertNotEquals(first, notificationPurchaseId("example.wallet", "slot", 101L))
        assertNotEquals(first, notificationPurchaseId("example.bank", "slot", 100L))
    }

    @Test
    fun categoryCorrectionMovesOnlyCategoryAndAwaitingAmount() {
        val unknown = purchase("first", 7_500, null)
        val captured = summarizeBudget(100_000, listOf(groceries), listOf(unknown))
        assertEquals(92_500L, captured.remainingMinor)
        assertEquals(40_000L, captured.categories.single().remainingMinor)
        assertEquals(7_500L, captured.awaitingMinor)

        val corrected = unknown.copy(category = "groceries")
        val adjusted = summarizeBudget(100_000, listOf(groceries), listOf(corrected))
        assertEquals(92_500L, adjusted.remainingMinor)
        assertEquals(32_500L, adjusted.categories.single().remainingMinor)
        assertEquals(0L, adjusted.awaitingMinor)

        val second = corrected.copy(id = "second")
        val total = summarizeBudget(100_000, listOf(groceries), listOf(corrected, second))
        assertEquals(85_000L, total.remainingMinor)
        assertEquals(25_000L, total.categories.single().remainingMinor)
    }

    @Test
    fun fixedBillsUseReservationAndRefundsReverseOnlyTheirAmount() {
        val fixed = CategoryBalance("fixed", 25_000, 0, true)
        val bill = purchase("bill", 28_000, "fixed")
        val fixedRefund = purchase("bill-refund", -2_000, "fixed")
        val food = purchase("food", 7_500, "groceries")
        val refund = purchase("food-refund", -2_500, "groceries")
        val incomplete = purchase("incomplete", null, null)
        val total = summarizeBudget(100_000, listOf(groceries, fixed), listOf(bill, fixedRefund, food, refund, incomplete))
        assertEquals(94_000L, total.remainingMinor)
        assertEquals(35_000L, total.categories.first().remainingMinor)
        assertEquals(-1_000L, total.categories.last().remainingMinor)
        assertEquals(0L, total.awaitingMinor)
        assertEquals(5, total.purchases.size)
    }

    @Test
    fun normalizesExactMerchantKeysWithoutBroadeningThem() {
        assertEquals("market 042", merchantKey(" MARKET\u00a0 042 "))
        assertEquals("vård", merchantKey("Va\u030ard"))
        assertNotEquals(merchantKey("market 042"), merchantKey("market 043"))
        assertNull(merchantKey(null))
        assertNull(merchantKey("Okänd"))
        assertNull(merchantKey("042"))
    }

    @Test
    fun monthUsesStockholmMidnightInWinterAndSummer() {
        assertEquals(YearMonth.of(2027, 2), currentMonth(Instant.parse("2027-01-31T23:00:00Z")))
        assertEquals(YearMonth.of(2027, 7), currentMonth(Instant.parse("2027-06-30T22:00:00Z")))
    }

    @Test
    fun spendingPaceUsesRemainingStockholmDaysAndStopsAtZero() {
        val lastThreeDays = Instant.parse("2027-01-28T23:00:00Z")
        val january = YearMonth.of(2027, 1)
        assertEquals(SpendingPace(3, 3_333, 10_000), spendingPace(january, 10_000, lastThreeDays))
        assertEquals(SpendingPace(3, 0, 0), spendingPace(january, -50, lastThreeDays))
        assertEquals(SpendingPace(0, 0, 0), spendingPace(january.minusMonths(1), 10_000, lastThreeDays))
    }

    private fun purchase(id: String, amount: Long?, category: String?) =
        Purchase(id, "MARKET 042", amount, category, time, dirty = true)
}
