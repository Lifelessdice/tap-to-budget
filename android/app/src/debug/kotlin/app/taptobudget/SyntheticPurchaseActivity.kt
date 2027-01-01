package app.taptobudget

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import java.util.UUID

class SyntheticPurchaseActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = BudgetStore(this)
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply {
                text = "Synthetic test alerts create local purchase entries when capture is enabled."
            })
            addView(CheckBox(context).apply {
                text = "Allow synthetic alerts from $packageName"
                isChecked = packageName in store.sources()
                setOnCheckedChangeListener { _, checked -> store.setSource(packageName, checked) }
            })
            addView(Button(context).apply {
                text = "Post synthetic 75 SEK purchase"
                setOnClickListener { postPurchase() }
            })
        })
    }

    private fun postPurchase() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            return
        }
        val channel = "synthetic-purchases"
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(NotificationChannel(channel, "Synthetic purchases", NotificationManager.IMPORTANCE_DEFAULT))
        manager.notify(UUID.randomUUID().toString(), 9000, Notification.Builder(this, channel)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Kortköp: MARKET 042")
            .setContentText("75,00 kr")
            .build())
    }
}
