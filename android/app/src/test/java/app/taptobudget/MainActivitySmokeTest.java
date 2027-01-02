package app.taptobudget;

import android.Manifest;
import android.app.NotificationManager;
import android.app.AlertDialog;
import android.database.DatabaseUtils;
import android.content.ComponentName;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;
import org.robolectric.shadows.ShadowDialog;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.robolectric.Shadows.shadowOf;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, manifest = Config.NONE, packageName = "app.taptobudget", qualifiers = "w390dp-h844dp")
@SQLiteMode(SQLiteMode.Mode.LEGACY)
public class MainActivitySmokeTest {
    @Test
    public void coldLaunchAndNavigateWithEmptyLocalDatabase() {
        try (var controller = Robolectric.buildActivity(MainActivity.class)) {
            MainActivity activity = controller.setup().get();
            assertVisible(activity, "Left to spend");

            click(activity, "Purchases");
            assertVisible(activity, "No purchases need review this month.");

            click(activity, "Settings");
            assertVisible(activity, "Android notification access is off");
            click(activity, "Back");
            assertVisible(activity, "Needs review");
            click(activity, "Budget");
            assertVisible(activity, "Left to spend");
        }
    }

    @Test
    public void reopenKeepsLocalAllowanceQueueAndChosenSource() {
        var now = Instant.now();
        var month = YearMonth.from(now.atZone(ZoneId.of("Europe/Stockholm")));
        var wallet = "com.google.android.apps.walletnfcrel";
        try (var store = new BudgetStore(org.robolectric.RuntimeEnvironment.getApplication())) {
            store.saveBudget(month, 100_000L);
            store.saveCategory(month, "groceries", 40_000L, false);
            store.setSource(wallet, true);
            store.recordManual("LOCAL MARKET", 7_500L, now);
        }
        try (var controller = Robolectric.buildActivity(MainActivity.class)) {
            MainActivity activity = controller.setup().get();
            assertVisible(activity, "925,00 kr");
            click(activity, "Settings");
            assertVisible(activity, "Google Wallet");
            click(activity, "Back");
            click(activity, "Purchases");
            assertVisible(activity, "LOCAL MARKET");
            try (var store = new BudgetStore(activity)) {
                assertTrue(store.syncStatus().startsWith("1 queued"));
                assertEquals(1L, DatabaseUtils.queryNumEntries(store.getReadableDatabase(), "purchases"));
            }
        }
    }

    @Test
    public void captureCheckPublishesAndHandlesDemoAlertWithoutLedgerEntry() {
        try (var controller = Robolectric.buildActivity(MainActivity.class)) {
            MainActivity activity = controller.setup().get();
            var application = activity.getApplication();
            var notifications = application.getSystemService(NotificationManager.class);
            var shadowNotifications = shadowOf(notifications);
            shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
            shadowNotifications.setNotificationsEnabled(true);
            shadowNotifications.setNotificationListenerAccessGranted(new ComponentName(application, PaymentListener.class), true);

            var listenerController = Robolectric.buildService(PaymentListener.class).create();
            PaymentListener listener = listenerController.get();
            try {
                listener.onListenerConnected();
                click(activity, "Settings");
                var toggle = findText(activity.getWindow().getDecorView(), "Capture purchases from allowed sources");
                assertNotNull("Missing capture toggle", toggle);
                toggle.performClick();
                try (BudgetStore store = new BudgetStore(activity)) {
                    assertTrue("Capture did not turn on", store.isCaptureEnabled());
                }

                click(activity, "Test notification capture");
                shadowOf(Looper.getMainLooper()).idle();
                assertVisible(activity, "Checking…");
                var active = shadowNotifications.getActiveNotifications();
                assertEquals(1, active.length);
                assertEquals("capture-check", active[0].getNotification().getChannelId());

                listener.onNotificationPosted(active[0]);
                shadowOf(Looper.getMainLooper()).idle();
                assertVisible(activity, "Capture test passed. Android delivered TEST MARKET for 75 SEK.");
                assertEquals(0, shadowNotifications.getActiveNotifications().length);

                // A replay from the first run must not complete a new test.
                click(activity, "Test notification capture");
                shadowOf(Looper.getMainLooper()).idle();
                listener.onNotificationPosted(active[0]);
                shadowOf(Looper.getMainLooper()).idle();
                assertVisible(activity, "Checking…");
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(9));
                assertVisible(activity, "Android did not deliver the test notification. Check notification access and try again.");
                assertEquals(0, shadowNotifications.getActiveNotifications().length);

                click(activity, "Back");
                click(activity, "Purchases");
                assertVisible(activity, "No purchases need review this month.");
                assertLedgerEmpty(activity);
            } finally {
                listener.onListenerDisconnected();
                listenerController.destroy();
            }
        }
    }

    @Test
    public void sampleAssignmentUpdatesOnlyPreview() {
        try (var controller = Robolectric.buildActivity(MainActivity.class)) {
            MainActivity activity = controller.setup().get();
            click(activity, "Settings");
            click(activity, "Preview sample purchase");
            AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
            TextView details = dialog.findViewById(android.R.id.message);
            assertTrue(details.getText().toString().contains("Remaining   925,00 SEK"));
            assertTrue(details.getText().toString().contains("Groceries   400,00 SEK"));
            assertTrue(details.getText().toString().contains("Uncategorised   75,00 SEK"));

            Button assign = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            assertTrue(assign.performClick());
            assertTrue(details.getText().toString().contains("Remaining   925,00 SEK"));
            assertTrue(details.getText().toString().contains("Groceries   325,00 SEK"));
            assertTrue(details.getText().toString().contains("Uncategorised   0,00 SEK"));
            assertTrue(!assign.isEnabled());

            dialog.dismiss();
            assertLedgerEmpty(activity);
        }
    }

    @Test
    public void quickPurchaseSavesCategoryAndMerchantRule() {
        var month = YearMonth.now(ZoneId.of("Europe/Stockholm"));
        try (var store = new BudgetStore(org.robolectric.RuntimeEnvironment.getApplication())) {
            store.saveBudget(month, 100_000L);
            store.saveCategory(month, "groceries", 40_000L, false);
        }

        try (var controller = Robolectric.buildActivity(MainActivity.class)) {
            MainActivity activity = controller.setup().get();
            click(activity, "Add purchase");
            var entry = ShadowDialog.getLatestDialog();
            var form = entry.getWindow().getDecorView();
            var amount = findField(form, "Amount in SEK");
            var merchant = findField(form, "Merchant (optional)");
            assertNotNull(amount);
            assertNotNull(merchant);
            amount.setText("-75,50");
            click(form, "Save purchase");
            assertTrue(entry.isShowing());
            assertNotNull(amount.getError());
            assertLedgerEmpty(activity);
            amount.setText("75,50");
            merchant.setText("SYNTH MARKET");
            click(form, "Automatic");

            var chooser = (AlertDialog) ShadowDialog.getLatestDialog();
            var categories = chooser.getListView();
            assertEquals("Automatic", categories.getAdapter().getItem(0).toString());
            assertEquals("Groceries", categories.getAdapter().getItem(1).toString());
            assertTrue(categories.performItemClick(categories.getChildAt(1), 1, categories.getItemIdAtPosition(1)));
            assertTrue(!chooser.isShowing());

            var remember = findText(form, "Remember this merchant");
            assertTrue(remember instanceof CheckBox);
            assertTrue(remember.isShown());
            remember.performClick();
            assertTrue(((CheckBox) remember).isChecked());
            click(form, "Save purchase");
            shadowOf(Looper.getMainLooper()).idle();

            assertVisible(activity, "924,50 kr");
            try (var store = new BudgetStore(activity)) {
                var purchases = store.snapshot(month).getPurchases();
                assertEquals(1, purchases.size());
                assertEquals("groceries", purchases.get(0).getCategory());
                assertTrue(store.syncStatus().startsWith("1 queued"));
                assertEquals(1, store.rules().size());
                assertEquals("groceries", store.rules().get(0).getCategory());
            }
        }
    }

    @Test
    public void purchasesSearchFiltersByMerchantAndCategory() {
        var now = Instant.now();
        var month = YearMonth.from(now.atZone(ZoneId.of("Europe/Stockholm")));
        try (var store = new BudgetStore(org.robolectric.RuntimeEnvironment.getApplication())) {
            store.saveBudget(month, 100_000L);
            store.saveCategory(month, "fun", 40_000L, false);
            store.recordManual("SYNTH BAKERY", 1_000L, now);
            store.recordManual("EXAMPLE CAFE", 2_000L, now, "fun", false);
        }

        try (var controller = Robolectric.buildActivity(MainActivity.class)) {
            MainActivity activity = controller.setup().get();
            click(activity, "Purchases");
            var root = activity.getWindow().getDecorView();
            var search = findField(root, "Search merchant or category");
            assertNotNull(search);

            search.setText("bakery");
            assertVisible(activity, "SYNTH BAKERY");
            assertNull(findText(root, "EXAMPLE CAFE"));

            search.setText("fun");
            assertVisible(activity, "EXAMPLE CAFE");
            assertNull(findText(root, "SYNTH BAKERY"));

            search.setText("nonexistent");
            assertVisible(activity, "No matching purchases.");
            assertNull(findText(root, "SYNTH BAKERY"));
            assertNull(findText(root, "EXAMPLE CAFE"));

            search.setText("");
            assertVisible(activity, "SYNTH BAKERY");
            assertVisible(activity, "EXAMPLE CAFE");
            try (var store = new BudgetStore(activity)) {
                assertEquals(2, store.snapshot(month).getPurchases().size());
                assertEquals(97_000L, store.snapshot(month).getRemainingMinor());
                assertTrue(store.syncStatus().startsWith("2 queued"));
            }
        }
    }

    private static EditText findField(View root, String hint) {
        if (root instanceof EditText field && hint.equals(field.getHint())) {
            return field;
        }
        if (root instanceof ViewGroup group) {
            for (int index = 0; index < group.getChildCount(); index++) {
                EditText field = findField(group.getChildAt(index), hint);
                if (field != null) {
                    return field;
                }
            }
        }
        return null;
    }

    private static void assertLedgerEmpty(MainActivity activity) {
        try (BudgetStore store = new BudgetStore(activity)) {
            assertEquals(0L, DatabaseUtils.queryNumEntries(store.getReadableDatabase(), "purchases"));
            assertTrue(store.syncStatus().startsWith("0 queued"));
        }
    }

    private static void click(MainActivity activity, String label) {
        click(activity.getWindow().getDecorView(), label);
    }

    private static void click(View root, String label) {
        TextView match = findText(root, label);
        assertTrue("Missing button " + label, match instanceof Button);
        assertTrue("Button did not respond " + label, match.performClick());
    }

    private static void assertVisible(MainActivity activity, String label) {
        TextView match = findText(activity.getWindow().getDecorView(), label);
        assertNotNull("Missing text " + label, match);
        assertTrue("Hidden text " + label, match.isShown());
    }

    private static TextView findText(View root, String label) {
        if (root instanceof TextView text && (label.contentEquals(text.getText())
            || label.equals(text.getContentDescription()))) {
            return text;
        }
        if (root instanceof ViewGroup group) {
            for (int index = 0; index < group.getChildCount(); index++) {
                TextView match = findText(group.getChildAt(index), label);
                if (match != null) {
                    return match;
                }
            }
        }
        return null;
    }
}
