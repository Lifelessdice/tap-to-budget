package app.taptobudget

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.time.Instant
import java.util.concurrent.Executors

class PaymentListener : NotificationListenerService() {
    override fun onListenerConnected() {
        CaptureCheck.onConnectionChanged(applicationContext, true)
    }

    override fun onListenerDisconnected() {
        CaptureCheck.onConnectionChanged(applicationContext, false)
    }

    override fun onNotificationPosted(event: StatusBarNotification) {
        val app = applicationContext
        val sourcePackage = event.packageName
        if (sourcePackage == app.packageName) {
            CaptureCheck.onNotificationPosted(app, event)
            return
        }
        worker.execute {
            try {
                BudgetStore(app).use { store ->
                    val parsed = readAllowedNotification(store.isCaptureEnabled(), store.sources(), sourcePackage) {
                        val notification = event.notification
                        if (notification.flags and (Notification.FLAG_GROUP_SUMMARY or Notification.FLAG_ONGOING_EVENT) != 0) {
                            return@readAllowedNotification null
                        }
                        readPaymentText(notification, if (sourcePackage in walletPackages) {
                            ::parseWalletNotification
                        } else {
                            ::parsePurchaseNotification
                        })
                    } ?: return@execute
                    val id = notificationPurchaseId(sourcePackage, event.key, event.postTime)
                    val time = Instant.ofEpochMilli(event.postTime)
                    val source = if (sourcePackage in walletPackages) "wallet" else "bank"
                    if (store.recordNotification(id, parsed, time, source)) {
                        if (parsed.amountMinor != null) AutoSync(app).schedule()
                        sendBroadcast(Intent(MainActivity.ACTION_BUDGET_CHANGED).setPackage(packageName))
                        val current = store.snapshot(currentMonth(time)).purchases.firstOrNull { it.id == id }
                        if (current?.category == null || parsed.amountMinor == null) showReviewPrompt()
                    }
                }
            } catch (_: android.database.sqlite.SQLiteException) {
                // Capture can resume after local storage recovers. Never log notification contents.
            }
        }
    }

    private fun showReviewPrompt() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (!manager.areNotificationsEnabled()) return
        manager.createNotificationChannel(NotificationChannel(REVIEW_CHANNEL, "Purchase review", NotificationManager.IMPORTANCE_DEFAULT))
        val review = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_REVIEW),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(REVIEW_NOTIFICATION, Notification.Builder(this, REVIEW_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Purchase to review")
            .setContentText("Open Tap to Budget to review.")
            .setContentIntent(review)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setAutoCancel(true)
            .build())
    }

    private companion object {
        val worker = Executors.newSingleThreadExecutor()
        val walletPackages = setOf("com.google.android.apps.walletnfcrel")
        const val REVIEW_CHANNEL = "purchase-review"
        const val REVIEW_NOTIFICATION = 1
    }
}

internal fun readPaymentText(
    notification: Notification,
    parse: (String, String) -> ParsedPurchase?,
): ParsedPurchase? {
    val extras = notification.extras ?: return null
    val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
    val body = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
        ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
    return parse(title, body)
}
