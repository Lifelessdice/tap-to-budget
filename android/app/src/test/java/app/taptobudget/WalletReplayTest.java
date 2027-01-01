package app.taptobudget;

import android.app.Notification;
import android.app.job.JobScheduler;
import android.database.DatabaseUtils;
import android.os.Process;
import android.service.notification.StatusBarNotification;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
public class WalletReplayTest {
    @Test
    public void walletIsOptInAndDuplicateCallbacksDoNotDuplicateThePurchase() throws Exception {
        final String wallet = "com.google.android.apps.walletnfcrel";
        var controller = Robolectric.buildService(PaymentListener.class).create();
        PaymentListener listener = controller.get();
        var app = listener.getApplicationContext();
        var received = Instant.now();
        var month = YearMonth.from(received.atZone(ZoneId.of("Europe/Stockholm")));
        var notification = new Notification.Builder(app, "synthetic-wallet")
                .setContentTitle("TEST MARKET")
                .setContentText("75,00 kr")
                .build();
        @SuppressWarnings("deprecation") // Public fixture constructor, only used in this JVM test.
        var event = new StatusBarNotification(wallet, wallet, 9, "synthetic", 11000, 0,
                0, notification, Process.myUserHandle(), received.toEpochMilli());
        try {
            try (BudgetStore store = new BudgetStore(app)) {
                store.setCaptureEnabled(true);
                assertNull(store.syncOrigin());
            }
            listener.onNotificationPosted(event);
            waitForListenerWorker();
            try (BudgetStore store = new BudgetStore(app)) {
                assertEquals(0, DatabaseUtils.queryNumEntries(store.getReadableDatabase(), "purchases"));
                assertTrue(store.syncStatus().startsWith("0 queued"));
                store.setSource(wallet, true);
            }

            listener.onNotificationPosted(event);
            waitForListenerWorker();
            listener.onNotificationPosted(event);
            waitForListenerWorker();
            try (BudgetStore store = new BudgetStore(app)) {
                assertEquals(1, DatabaseUtils.queryNumEntries(store.getReadableDatabase(), "purchases"));
                var purchases = store.snapshot(month).getPurchases();
                assertEquals(1, purchases.size());
                assertEquals("TEST MARKET", purchases.get(0).getMerchant());
                assertEquals(Long.valueOf(7500L), purchases.get(0).getAmountMinor());
                assertTrue(store.syncStatus().startsWith("1 queued"));
                assertNull(store.syncOrigin());
            }
            assertTrue(app.getSystemService(JobScheduler.class).getAllPendingJobs().isEmpty());
        } finally {
            controller.destroy();
        }
    }

    private static void waitForListenerWorker() throws Exception {
        var field = PaymentListener.class.getDeclaredField("worker");
        field.setAccessible(true);
        var worker = (ExecutorService) field.get(null);
        worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
    }
}
