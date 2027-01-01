package app.taptobudget

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.UUID

internal object CaptureCheck {
    @Volatile var connected = false
        private set
    @Volatile var running = false
        private set
    @Volatile var result: String? = null
        private set

    private const val CHANNEL = "capture-check"
    private const val NOTIFICATION_ID = 2
    private const val TIMEOUT_MS = 8_000L
    private const val MERCHANT = "TEST MARKET"

    // Listener callbacks and all changes to the active test run on the main thread.
    private val main = Handler(Looper.getMainLooper())
    private var activeTag: String? = null
    private var posted = false

    fun start(context: Context) {
        val app = context.applicationContext
        main.post {
            if (running) return@post
            val manager = app.getSystemService(NotificationManager::class.java)
            if (manager == null) {
                result = "Android notifications are unavailable. Try again."
                announce(app)
                return@post
            }
            val listener = ComponentName(app, PaymentListener::class.java)
            result = try {
                checkRequirements(app, manager)
            } catch (_: RuntimeException) {
                "Android could not check notification settings. Try again."
            }
            if (result != null) {
                announce(app)
                return@post
            }

            val tag = UUID.randomUUID().toString()
            activeTag = tag
            running = true
            announce(app)
            main.postDelayed({
                if (activeTag == tag) {
                    finish(app, if (posted) {
                        "Android did not deliver the test notification. Check notification access and try again."
                    } else {
                        "The notification listener did not connect. Check notification access and try again."
                    })
                }
            }, TIMEOUT_MS)

            if (connected) {
                postTest(app, manager, tag)
            } else {
                try {
                    NotificationListenerService.requestRebind(listener)
                } catch (_: RuntimeException) {
                    finish(app, "Android could not reconnect the notification listener. Check notification access and try again.")
                }
            }
        }
    }

    fun hasAccess(context: Context): Boolean = try {
        val listener = ComponentName(context, PaymentListener::class.java)
        if (Build.VERSION.SDK_INT >= 27) {
            context.getSystemService(NotificationManager::class.java)
                ?.isNotificationListenerAccessGranted(listener) == true
        } else {
            Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
                .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == listener }
        }
    } catch (_: SecurityException) {
        false
    }

    private fun checkRequirements(app: Context, manager: NotificationManager): String? {
        return when {
            !BudgetStore(app).use { it.isCaptureEnabled() } -> "Enable capture before running the test."
            !hasAccess(app) -> "Grant Android notification access before running the test."
            !manager.areNotificationsEnabled() -> "Allow Tap to Budget notifications before running the test."
            else -> null
        }
    }

    fun onConnectionChanged(app: Context, isConnected: Boolean) {
        if (connected != isConnected) {
            connected = isConnected
            announce(app)
        }
        val tag = activeTag ?: return
        if (!isConnected && posted) {
            finish(app, "The notification listener disconnected during the test. Try again.")
            return
        }
        if (isConnected && !posted) {
            val manager = app.getSystemService(NotificationManager::class.java)
            if (manager == null) finish(app, "Android notifications are unavailable. Try again.")
            else postTest(app, manager, tag)
        }
    }

    private fun postTest(app: Context, manager: NotificationManager, tag: String) {
        try {
            val unmet = checkRequirements(app, manager)
            if (unmet != null) {
                finish(app, unmet)
                return
            }
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Capture test", NotificationManager.IMPORTANCE_LOW))
            if (manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) {
                finish(app, "Allow the Capture test notification channel in Android settings and try again.")
                return
            }
            manager.notify(tag, NOTIFICATION_ID, Notification.Builder(app, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Card purchase: $MERCHANT")
                .setContentText("75,00 kr")
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setLocalOnly(true)
                .setTimeoutAfter(TIMEOUT_MS)
                .build())
            posted = true
        } catch (_: RuntimeException) {
            finish(app, "Android could not post the test notification. Check notification settings and try again.")
        }
    }

    fun onNotificationPosted(app: Context, event: StatusBarNotification) {
        val tag = activeTag ?: return
        if (!posted || event.packageName != app.packageName || event.id != NOTIFICATION_ID || event.tag != tag) return
        if (event.notification.channelId != CHANNEL) return

        val outcome = try {
            if (!BudgetStore(app).use { it.isCaptureEnabled() }) {
                "Capture was turned off during the test. Enable it and try again."
            } else if (readPaymentText(event.notification, ::parsePurchaseNotification) == ParsedPurchase(MERCHANT, 7_500L)) {
                "Capture test passed. Android delivered TEST MARKET for 75 SEK."
            } else {
                "Android delivered the test notification, but its payment details could not be read. Try again."
            }
        } catch (_: RuntimeException) {
            "Android delivered the test notification, but its payment details could not be read. Try again."
        }
        finish(app, outcome)
    }

    private fun finish(app: Context, outcome: String) {
        val tag = activeTag ?: return
        activeTag = null
        posted = false
        try {
            app.getSystemService(NotificationManager::class.java)?.cancel(tag, NOTIFICATION_ID)
        } catch (_: RuntimeException) {
            // Android can still remove the notification at its timeout.
        }
        result = outcome
        running = false
        announce(app)
    }

    private fun announce(app: Context) {
        app.sendBroadcast(Intent(MainActivity.ACTION_BUDGET_CHANGED).setPackage(app.packageName))
    }
}
