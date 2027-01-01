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
            assertVisible(activity, "Monthly spending allowance remaining");

            click(activity, "Purchases");
            assertVisible(activity, "No purchases need review this month.");

            click(activity, "Settings");
            assertVisible(activity, "Android notification access is off");

            click(activity, "Budget");
            assertVisible(activity, "Monthly spending allowance remaining");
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
            assertVisible(activity, "925,00 SEK");
            click(activity, "Settings");
            assertVisible(activity, "Google Wallet");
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

    private static void assertLedgerEmpty(MainActivity activity) {
        try (BudgetStore store = new BudgetStore(activity)) {
            assertEquals(0L, DatabaseUtils.queryNumEntries(store.getReadableDatabase(), "purchases"));
            assertTrue(store.syncStatus().startsWith("0 queued"));
        }
    }

    private static void click(MainActivity activity, String label) {
        TextView match = findText(activity.getWindow().getDecorView(), label);
        assertTrue("Missing button " + label, match instanceof Button);
        assertTrue("Button did not respond " + label, match.performClick());
    }

    private static void assertVisible(MainActivity activity, String label) {
        TextView match = findText(activity.getWindow().getDecorView(), label);
        assertNotNull("Missing text " + label, match);
        assertTrue("Hidden text " + label, match.isShown());
    }

    private static TextView findText(View root, String label) {
        if (root instanceof TextView text && label.contentEquals(text.getText())) {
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
