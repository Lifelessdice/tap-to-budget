package app.taptobudget;

import android.database.DatabaseUtils;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, manifest = Config.NONE, packageName = "app.taptobudget")
@SQLiteMode(SQLiteMode.Mode.LEGACY)
public class ManualRulesTest {
    @Test
    public void manualPurchasesLearnAndKeepOneOffOverridesLocal() {
        var context = RuntimeEnvironment.getApplication();
        var now = Instant.parse("2026-06-15T12:00:00Z");
        var month = YearMonth.from(now.atZone(ZoneId.of("Europe/Stockholm")));
        String first;
        try (var store = new BudgetStore(context)) {
            store.saveBudget(month, 100_000L);
            store.saveCategory(month, "groceries", 40_000L, false);
            store.saveCategory(month, "fun", 60_000L, false);
            first = store.recordManual("TEST MARKET", 7_500L, now);
            var snapshot = store.snapshot(month);
            assertEquals(92_500L, snapshot.getRemainingMinor());
            assertEquals(7_500L, snapshot.getAwaitingMinor());
            assertEquals(1, snapshot.getPurchases().size());
            assertEquals("1 queued · Sync has not run", store.syncStatus());
            assertNull(store.syncOrigin());

            store.correct(first, "groceries", true);
            snapshot = store.snapshot(month);
            assertEquals(92_500L, snapshot.getRemainingMinor());
            assertEquals(0L, snapshot.getAwaitingMinor());
            assertEquals(32_500L, category(snapshot, "groceries").getRemainingMinor());
            assertEquals(1, snapshot.getPurchases().size());
            assertEquals("groceries", store.rules().get(0).getCategory());
        }

        try (var store = new BudgetStore(context)) {
            String second = store.recordManual("TEST MARKET", 7_500L, now.plusSeconds(1));
            assertNotEquals(first, second);
            var snapshot = store.snapshot(month);
            assertEquals(85_000L, snapshot.getRemainingMinor());
            assertEquals(0L, snapshot.getAwaitingMinor());
            assertEquals(25_000L, category(snapshot, "groceries").getRemainingMinor());
            assertEquals("groceries", snapshot.getPurchases().stream()
                .filter(p -> p.getId().equals(second)).findFirst().orElseThrow().getCategory());

            store.correct(second, "fun", false);
            assertEquals("groceries", store.rules().get(0).getCategory());
            String third = store.recordManual("TEST MARKET", 1_000L, now.plusSeconds(2));
            snapshot = store.snapshot(month);
            assertEquals(84_000L, snapshot.getRemainingMinor());
            assertEquals(3, snapshot.getPurchases().size());
            assertEquals("groceries", snapshot.getPurchases().stream()
                .filter(p -> p.getId().equals(third)).findFirst().orElseThrow().getCategory());
            assertEquals(31_500L, category(snapshot, "groceries").getRemainingMinor());
            assertEquals(52_500L, category(snapshot, "fun").getRemainingMinor());
            assertTrue(store.syncStatus().startsWith("3 queued"));
            assertNull(store.syncOrigin());

            String refund = store.recordRefund(second, 2_500L, now.plusSeconds(3));
            assertEquals(86_500L, store.snapshot(month).getRemainingMinor());
            assertThrows(IllegalArgumentException.class, () -> store.deletePurchase(second));
            store.deletePurchase(refund);
            store.deletePurchase(second);
            snapshot = store.snapshot(month);
            assertEquals(91_500L, snapshot.getRemainingMinor());
            assertEquals(2, snapshot.getPurchases().size());
            // Three purchases and one refund. Deletions update their existing rows.
            assertEquals(4L, DatabaseUtils.queryNumEntries(store.getReadableDatabase(), "purchases"));
            assertTrue(store.syncStatus().startsWith("4 queued"));
            assertNull(store.syncOrigin());
        }
    }

    @Test
    public void manualEntryAppliesCategoryAndRuleOnSave() {
        var now = Instant.parse("2026-06-15T12:00:00Z");
        var month = YearMonth.of(2026, 6);
        try (var store = new BudgetStore(RuntimeEnvironment.getApplication())) {
            store.saveBudget(month, 100_000L);
            store.saveCategory(month, "groceries", 40_000L, false);
            store.saveCategory(month, "fun", 60_000L, false);

            store.recordManual("TEST MARKET", 7_500L, now, "groceries", true);
            var snapshot = store.snapshot(month);
            assertEquals(92_500L, snapshot.getRemainingMinor());
            assertEquals(0L, snapshot.getAwaitingMinor());
            assertEquals(1, snapshot.getPurchases().size());
            assertEquals("groceries", snapshot.getPurchases().get(0).getCategory());
            assertEquals("1 queued · Sync has not run", store.syncStatus());

            String override = store.recordManual("TEST MARKET", 7_500L, now.plusSeconds(1), "fun", false);
            String repeat = store.recordManual("TEST MARKET", 7_500L, now.plusSeconds(2), null, false);
            snapshot = store.snapshot(month);
            assertEquals(77_500L, snapshot.getRemainingMinor());
            assertEquals("fun", snapshot.getPurchases().stream()
                .filter(p -> p.getId().equals(override)).findFirst().orElseThrow().getCategory());
            assertEquals("groceries", snapshot.getPurchases().stream()
                .filter(p -> p.getId().equals(repeat)).findFirst().orElseThrow().getCategory());
            assertEquals("groceries", store.rules().get(0).getCategory());
            assertEquals(1L, DatabaseUtils.queryNumEntries(store.getReadableDatabase(), "purchases", "was_unknown = 1"));
        }
    }

    @Test
    public void invalidManualCategoryOrRuleLeavesNoPurchaseOrRule() {
        var now = Instant.parse("2026-06-15T12:00:00Z");
        var month = YearMonth.of(2026, 6);
        try (var store = new BudgetStore(RuntimeEnvironment.getApplication())) {
            store.saveBudget(month, 100_000L);
            store.saveCategory(month, "groceries", 40_000L, false);
            store.saveCategory(month, "fixed", 10_000L, true);

            assertThrows(IllegalArgumentException.class,
                () -> store.recordManual("TEST MARKET", 7_500L, now, "fun", true));
            assertThrows(IllegalArgumentException.class,
                () -> store.recordManual(null, 7_500L, now, "groceries", true));
            assertThrows(IllegalArgumentException.class,
                () -> store.recordManual("TEST MARKET", 7_500L, now, "fixed", true));
            assertThrows(IllegalArgumentException.class,
                () -> store.recordManual("TEST MARKET", 7_500L, now, null, true));

            assertTrue(store.snapshot(month).getPurchases().isEmpty());
            assertTrue(store.rules().isEmpty());
        }
    }

    private static CategoryBalance category(BudgetSnapshot snapshot, String name) {
        return snapshot.getCategories().stream().filter(c -> c.getName().equals(name)).findFirst().orElseThrow();
    }
}
