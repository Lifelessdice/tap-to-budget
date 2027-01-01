package app.taptobudget

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : Activity() {
    private lateinit var store: BudgetStore
    private val stockholm = ZoneId.of("Europe/Stockholm")
    private val monthFormat = DateTimeFormatter.ofPattern("MMMM uuuu", Locale.ENGLISH)
    private val dateFormat = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH).withZone(stockholm)
    private val numberFormat = NumberFormat.getNumberInstance(Locale.forLanguageTag("sv-SE")).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }
    private val categories = linkedMapOf(
        "groceries" to "Groceries",
        "fun" to "Fun",
        "household" to "Household",
        "miscellaneous" to "Miscellaneous",
        "buffer" to "Buffer",
        "fixed" to "Fixed bills",
    )
    private var selectedMonth = currentMonth()
    private var screen = Screen.BUDGET
    private var currentScroll: ScrollView? = null
    private var renderedScreen: Screen? = null
    private var renderedMonth: YearMonth? = null
    private val budgetChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = render()
    }
    private val ink = Color.rgb(19, 42, 38)
    private val muted = Color.rgb(65, 83, 78)
    private val expense = Color.rgb(135, 43, 38)
    private val accent = Color.rgb(0, 91, 76)
    private val canvasColor = Color.rgb(244, 248, 243)

    private enum class Screen { BUDGET, PURCHASES, SETTINGS }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = BudgetStore(this)
        AutoSync(this).schedule()
        savedInstanceState?.getString("month")?.let { selectedMonth = YearMonth.parse(it) }
        savedInstanceState?.getString("screen")?.let { screen = Screen.valueOf(it) }
        window.statusBarColor = accent
        window.navigationBarColor = ink
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
        render()
    }

    private fun handleIntent(intent: Intent) {
        if (intent.action == ACTION_REVIEW) {
            selectedMonth = currentMonth()
            screen = Screen.PURCHASES
        }
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(ACTION_BUDGET_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(budgetChanged, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(budgetChanged, filter)
        }
    }

    override fun onStop() {
        unregisterReceiver(budgetChanged)
        super.onStop()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == TEST_PERMISSION_REQUEST) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                startCaptureCheck()
            } else {
                Toast.makeText(this, "Test skipped. The sample preview works without notifications.", Toast.LENGTH_LONG).show()
            }
        }
        if (requestCode == REVIEW_PERMISSION_REQUEST || requestCode == TEST_PERMISSION_REQUEST) render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("month", selectedMonth.toString())
        outState.putString("screen", screen.name)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        store.close()
        super.onDestroy()
    }

    private fun render() {
        if (isFinishing || isDestroyed) return
        val previousY = if (renderedScreen == screen && renderedMonth == selectedMonth) {
            currentScroll?.scrollY ?: 0
        } else 0
        val root = column().apply {
            setBackgroundColor(canvasColor)
            setPadding(dp(16), dp(12), dp(16), 0)
        }
        val heading = row().apply { gravity = Gravity.CENTER_VERTICAL }
        heading.addView(text("Tap to Budget", 25, bold = true), weighted())
        if (screen == Screen.SETTINGS) {
            @Suppress("DEPRECATION")
            val version = packageManager.getPackageInfo(packageName, 0).versionName
            heading.label("v$version", 13, color = muted)
        }
        root.addView(heading)
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val content = column().apply { setPadding(0, dp(8), 0, dp(16)) }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val navigation = row()
        val tabs = listOf(Screen.BUDGET to "Budget", Screen.PURCHASES to "Purchases", Screen.SETTINGS to "Settings")
        for ((tab, title) in tabs) {
            navigation.addView(button(title, primary = screen == tab) {
                screen = tab
                render()
            }, weighted())
        }
        root.addView(navigation)
        try {
            when (screen) {
                Screen.BUDGET -> showBudget(content, store.snapshot(selectedMonth))
                Screen.PURCHASES -> showPurchases(content, store.snapshot(selectedMonth))
                Screen.SETTINGS -> showSettings(content)
            }
        } catch (_: android.database.sqlite.SQLiteException) {
            content.removeAllViews()
            content.card().apply {
                label("Could not open the local budget", 19, bold = true)
                label("Check free storage and try again. Keep the app installed to preserve unsynced purchases.", 16)
                addView(button("Try again", primary = true) { render() })
            }
        }
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(dp(16) + bars.left, dp(12) + bars.top, dp(16) + bars.right, bars.bottom)
                insets
            }
        }
        setContentView(root)
        renderedScreen = screen
        renderedMonth = selectedMonth
        currentScroll = scroll
        if (previousY > 0) scroll.post { scroll.scrollTo(0, previousY) }
    }

    private fun showMonth(content: LinearLayout) {
        val picker = row().apply { gravity = Gravity.CENTER_VERTICAL }
        picker.addView(button("‹") {
            selectedMonth = selectedMonth.minusMonths(1)
            render()
        }.apply {
            contentDescription = "Previous month"
        })
        val monthLabel = text(selectedMonth.format(monthFormat), 19, bold = true).apply { gravity = Gravity.CENTER }
        picker.addView(monthLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        picker.addView(button("›") {
            selectedMonth = selectedMonth.plusMonths(1)
            render()
        }.apply {
            contentDescription = "Next month"
        })
        content.addView(picker)
    }

    private fun showBudget(content: LinearLayout, snapshot: BudgetSnapshot) {
        showMonth(content)
        content.card().apply {
            label(if (snapshot.remainingMinor < 0) "Over budget" else "Monthly spending allowance remaining", 15, color = muted)
            label(money(snapshot.remainingMinor), 35, bold = true, color = balanceColor(snapshot.remainingMinor))
            label("Allowance after fixed bills ${money(snapshot.allowanceMinor)}", 16)
            val pace = spendingPace(selectedMonth, snapshot.remainingMinor)
            if (pace.days > 0) {
                label("${money(pace.dailyMinor)} per day", 16)
                label("${money(pace.nextWeekMinor)} for the next ${minOf(7, pace.days)} days", 16)
            }
            label("Awaiting a category ${money(snapshot.awaitingMinor)}", 16)
            val pending = snapshot.purchases.count { it.category == null || it.amountMinor == null }
            if (pending > 0) {
                addView(button("Review $pending ${if (pending == 1) "purchase" else "purchases"}", primary = true) {
                    screen = Screen.PURCHASES
                    render()
                })
            }
            addView(button("Edit monthly allowance") {
                editAmount("Monthly allowance", snapshot.allowanceMinor) { save { store.saveBudget(selectedMonth, it) } }
            })
        }
        content.addView(button("Payment detection · " + detectionStatus()) {
            screen = Screen.SETTINGS
            render()
        })
        content.label("Categories", 21, bold = true)
        val balances = snapshot.categories.associateBy { it.name }
        for ((id, title) in categories) {
            val category = balances[id]
            val limit = category?.limitMinor ?: 0
            content.card().apply {
                label(title, 19, bold = true)
                if (category != null) {
                    label("${money(category.remainingMinor)} remaining", 17, color = balanceColor(category.remainingMinor))
                    label("${money(category.spentMinor)} spent of ${money(limit)}", 15, color = muted)
                } else {
                    label("${money(0)} allocated", 15, color = muted)
                }
                addView(button("Edit $title limit") {
                    editAmount("$title limit", limit) { save { store.saveCategory(selectedMonth, id, it, id == "fixed") } }
                })
            }
        }
    }

    private fun showPurchases(content: LinearLayout, snapshot: BudgetSnapshot) {
        showMonth(content)
        content.addView(button("Add purchase", primary = true) { addPurchase() })
        val (pending, reviewed) = snapshot.purchases.partition { it.amountMinor == null || it.category == null }
        content.label("Needs review", 21, bold = true)
        if (pending.isEmpty()) content.label("No purchases need review this month.", 16, color = muted)
        val activeCategories = snapshot.categories.map { it.name }.toSet()
        pending.forEach { purchaseCard(content, it, activeCategories) }
        if (reviewed.isNotEmpty()) {
            content.label("Categorised", 21, bold = true)
            reviewed.forEach { purchaseCard(content, it, activeCategories) }
        }
    }

    private fun purchaseCard(content: LinearLayout, purchase: Purchase, activeCategories: Set<String>) {
        content.card().apply {
            label(purchase.merchant ?: "Unknown merchant", 19, bold = true)
            val amount = purchase.amountMinor
            val amountLabel = when {
                amount == null -> "Amount needs review"
                amount < 0 -> "Refund ${money(-amount)}"
                else -> money(amount)
            }
            label(amountLabel, 17)
            val category = purchase.category?.let { categories[it] ?: it } ?: "Uncategorised"
            label("${dateFormat.format(purchase.occurredAt)}  ·  $category", 15, color = muted)
            if (purchase.dirty && amount != null) label("Waiting to sync", 15, color = muted)
            if (purchase.confirmed) label("Matched to a statement", 15, color = muted)
            if (amount == null || amount > 0) {
                if (activeCategories.isEmpty()) {
                    addView(button("Set up monthly categories") {
                        screen = Screen.BUDGET
                        render()
                    })
                } else {
                    addView(button("Edit category") { editCategory(purchase, activeCategories) })
                }
                addView(button(if (amount == null) "Enter amount" else "Edit amount") {
                    editAmount("Purchase amount", amount, allowZero = false) { updated ->
                        save(syncPurchase = true) { store.setAmount(purchase.id, updated) }
                    }
                })
            } else if (purchase.category == null) {
                label("Choose a category on the original purchase.", 15, color = muted)
            }
            if (amount != null && amount > 0) {
                addView(button("Record refund") {
                    editAmount("Refund amount", null, allowZero = false) { refund ->
                        save(syncPurchase = true) { store.recordRefund(purchase.id, refund, Instant.now()) }
                    }
                })
            }
            addView(button("Delete purchase") { confirmDeletion(purchase) })
        }
    }

    private fun confirmDeletion(purchase: Purchase) {
        AlertDialog.Builder(this).setTitle("Delete this purchase?")
            .setMessage("The amount will be removed from your phone budget. The deletion will be sent at the next sync.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ -> save(syncPurchase = true) { store.deletePurchase(purchase.id) } }
            .show()
    }

    private fun editCategory(purchase: Purchase, activeCategories: Set<String>) {
        val options = listOf<String?>(null) + categories.keys.filter { it in activeCategories }
        chooseCategory(options, purchase.category, canRemember = merchantKey(purchase.merchant) != null) { category, remember ->
            save(syncPurchase = true) { store.correct(purchase.id, category, remember) }
        }
    }

    private fun chooseCategory(
        options: List<String?>,
        existing: String?,
        canRemember: Boolean,
        onSave: (String?, Boolean) -> Unit,
    ) {
        var choice = options.indexOf(existing).coerceAtLeast(0)
        val remember = CheckBox(this).apply { text = "Remember this merchant for future purchases" }
        fun updateRemember() {
            remember.isEnabled = options[choice] != null && options[choice] != "fixed"
        }
        updateRemember()
        val builder = AlertDialog.Builder(this)
            .setTitle("Purchase category")
            .setSingleChoiceItems(options.map { it?.let(categories::get) ?: "Uncategorised" }.toTypedArray(), choice) { _, index ->
                choice = index
                updateRemember()
            }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ -> onSave(options[choice], canRemember && remember.isEnabled && remember.isChecked) }
        if (canRemember) builder.setView(form().apply { addView(remember) })
        builder.show()
    }

    private fun addPurchase() {
        val fields = form()
        val merchant = fields.field("Merchant (optional)")
        val amount = fields.field("Amount in SEK", monetary = true)
        showForm("Add purchase for today", fields) {
            val minor = readAmount(amount, allowZero = false) ?: return@showForm false
            save(syncPurchase = true) {
                store.recordManual(merchant.text.toString().trim().ifEmpty { null }, minor, Instant.now())
                selectedMonth = currentMonth()
            }
        }
    }

    private fun detectionStatus() = when {
        !hasNotificationAccess() -> "Access off"
        !store.isCaptureEnabled() -> "Off"
        !CaptureCheck.connected -> "Listener disconnected"
        store.sources().isEmpty() -> "Choose a source"
        else -> "Listening"
    }

    private fun openAndroidSettings(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(this, "Open notification settings in Android Settings.", Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            Toast.makeText(this, "Android has restricted this setting.", Toast.LENGTH_LONG).show()
        }
    }

    private fun appNotificationSettings() = openAndroidSettings(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
    )

    private fun startCaptureCheck() {
        if (CaptureCheck.running || !hasNotificationAccess() || !store.isCaptureEnabled()) return
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), TEST_PERMISSION_REQUEST)
        } else if (getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() != true) {
            appNotificationSettings()
        } else {
            CaptureCheck.start(applicationContext)
            render()
        }
    }

    // The preview deliberately uses no BudgetStore, sync client or notification permission.
    private fun previewSample() {
        val parsed = parseWalletNotification("TEST MARKET", "75,00 kr")
        if (parsed?.amountMinor != 7_500L) {
            Toast.makeText(this, "Could not read the sample payment.", Toast.LENGTH_LONG).show()
            return
        }
        val sample = Purchase("preview", parsed.merchant, parsed.amountMinor, null, Instant.now(), dirty = false)
        val limits = listOf(CategoryBalance("groceries", 40_000L, 0L, fixed = false))
        fun message(category: String?): String {
            val demo = summarizeBudget(100_000L, limits, listOf(sample.copy(category = category)))
            return listOf(
                "Sample budget of 1,000 SEK",
                "TEST MARKET  ·  75 SEK",
                "",
                "Remaining   ${money(demo.remainingMinor)}",
                "Groceries   ${money(demo.categories.single().remainingMinor)}",
                "Uncategorised   ${money(demo.awaitingMinor)}",
                "",
                if (category == null) "Try assigning this purchase to groceries." else "Assigned once. The total stays the same.",
                "Nothing is saved or synced.",
            ).joinToString("\n")
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Sample purchase")
            .setMessage(message(null))
            .setNegativeButton("Close", null)
            .setPositiveButton("Assign groceries", null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            dialog.setMessage(message("groceries"))
            it.isEnabled = false
        }
    }

    private fun showSettings(content: LinearLayout) {
        val granted = hasNotificationAccess()
        val enabled = store.isCaptureEnabled()
        val reviewEnabled = getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
        content.label("Payment detection", 21, bold = true)
        content.card().apply {
            label(detectionStatus(), 18, bold = true, color = accent)
            label(if (granted) "Android notification access granted" else "Android notification access is off", 15)
            if (!granted) addView(button("Open Android notification access", primary = true) {
                openAndroidSettings(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            })
            addView(CheckBox(this@MainActivity).apply {
                text = "Capture purchases from allowed sources"
                isChecked = enabled
                setOnCheckedChangeListener { _, checked -> save { store.setCaptureEnabled(checked) } }
            })
            label("Send a test alert to this phone. No purchase is saved or synced. Chrome is unnecessary.", 15, color = muted)
            if (!granted || !enabled) {
                label("To test, grant notification access and enable capture above.", 15, color = muted)
            } else {
                if (!reviewEnabled) {
                    label("Allow this app to post notifications for the test and review reminders.", 15, color = muted)
                    addView(button("Open notification settings") { appNotificationSettings() })
                }
                addView(button(if (CaptureCheck.running) "Checking…" else "Test notification capture", primary = true) {
                    startCaptureCheck()
                }.apply { isEnabled = !CaptureCheck.running })
                CaptureCheck.result?.let { label(it, 16, bold = true) }
            }
            addView(button("Preview sample purchase") { previewSample() })
        }
        content.label("Allowed sources", 21, bold = true)
        val sources = store.sources().sorted()
        if (sources.isEmpty()) content.label("Add the app that posts your payment alerts.", 16, color = muted)
        if ("com.android.chrome" in sources) {
            content.label("Chrome is still allowed. Remove it after browser testing to avoid reading unrelated alerts.", 15, color = expense)
        }
        for (source in sources) {
            content.card().apply {
                label(if (source == WALLET_PACKAGE) "Google Wallet" else source, 17, bold = true)
                if (source == WALLET_PACKAGE) label(source, 15, color = muted)
                addView(button("Remove source") { save { store.setSource(source, false) } })
            }
        }
        if (WALLET_PACKAGE !in sources) {
            content.addView(button("Allow Google Wallet") { save { store.setSource(WALLET_PACKAGE, true) } })
        }
        content.addView(button("Choose installed app") { chooseSource(sources.toSet()) })
        content.addView(button("Add source by Android package name") { addSource() })
        content.card().apply {
            label("Notification settings", 18, bold = true)
            label(if (reviewEnabled) "Review reminders are available" else "Review reminders are off", 15, color = muted)
            if (!reviewEnabled && Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                addView(button("Enable review reminders") {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REVIEW_PERMISSION_REQUEST)
                })
            }
            addView(button("Manage notifications in Android") { appNotificationSettings() })
            if (granted) addView(button("Open Android notification access") {
                openAndroidSettings(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            })
        }
        showRules(content)
        showSync(content)
    }

    private fun chooseSource(allowed: Set<String>) {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val apps = packageManager.queryIntentActivities(launcher, PackageManager.MATCH_ALL)
            .filter { it.activityInfo.packageName != packageName && it.activityInfo.packageName !in allowed }
            .distinctBy { it.activityInfo.packageName }
            .sortedBy { it.loadLabel(packageManager).toString().lowercase(Locale.ROOT) }
        if (apps.isEmpty()) {
            Toast.makeText(this, "No additional launchable apps were found.", Toast.LENGTH_LONG).show()
            return
        }
        val labels = apps.map { "${it.loadLabel(packageManager)}\n${it.activityInfo.packageName}" }.toTypedArray()
        var selected = -1
        val dialog = AlertDialog.Builder(this).setTitle("Choose a payment alert source")
            .setSingleChoiceItems(labels, selected) { current, index ->
                selected = index
                (current as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
            }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Allow") { _, _ ->
                val source = apps[selected].activityInfo.packageName
                save { store.setSource(source, true) }
            }
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
    }

    private fun addSource() {
        val fields = form()
        val packageName = fields.field("Android package name")
        showForm("Allow notification source", fields) {
            val source = packageName.text.toString().trim()
            if (!PACKAGE_NAME.matches(source) || source == this.packageName) {
                packageName.error = "Enter a valid package name for a payment app"
                return@showForm false
            }
            save { store.setSource(source, true) }
        }
    }

    private fun showRules(content: LinearLayout) {
        content.label("Merchant rules", 21, bold = true)
        val rules = store.rules()
        if (rules.isEmpty()) content.label("Save a rule while choosing a purchase category.", 16, color = muted)
        for (rule in rules) {
            content.card().apply {
                label(rule.merchantKey, 17, bold = true)
                label(categories[rule.category] ?: rule.category, 16)
                addView(button("Edit rule") { editRule(rule) })
                addView(button("Remove rule") { save { store.deleteRule(rule.merchantKey) } })
            }
        }
    }

    private fun editRule(rule: MerchantRule) {
        val ids = categories.keys.filter { it != "fixed" }
        var selected = ids.indexOf(rule.category)
        AlertDialog.Builder(this).setTitle("Category for future purchases")
            .setSingleChoiceItems(ids.map(categories::getValue).toTypedArray(), selected) { _, index -> selected = index }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                ids.getOrNull(selected)?.let { category -> save { store.updateRule(rule.merchantKey, category) } }
            }
            .show()
    }

    private fun showSync(content: LinearLayout) {
        content.label("Private sync", 21, bold = true)
        content.card().apply {
            val origin = store.syncOrigin()
            label(if (origin == null) "Pair with your private laptop server." else "Paired with $origin", 16)
            val syncing = syncInProgress.get()
            if (origin != null) label(if (syncing) "Syncing…" else store.syncStatus(), 15, color = muted)
            addView(button(if (origin == null) "Pair laptop" else "Update pairing") { pair() }.apply { isEnabled = !syncing })
            if (origin != null) {
                val autoSync = AutoSync(this@MainActivity)
                addView(CheckBox(this@MainActivity).apply {
                    text = "Sync automatically when connected"
                    isChecked = autoSync.enabled()
                    setOnCheckedChangeListener { _, enabled -> autoSync.setEnabled(enabled) }
                })
                addView(button("Sync now", primary = true) { sync() }.apply { isEnabled = !syncing })
            }
        }
        val suggestions = store.suggestions()
        if (suggestions.isEmpty()) return
        content.label("Suggested merchant rules", 21, bold = true)
        for (suggestion in suggestions) {
            content.card().apply {
                label(suggestion.merchantKey, 17, bold = true)
                label(categories[suggestion.category] ?: suggestion.category, 16)
                addView(button("Accept suggestion") { reviewSuggestion(suggestion, true) })
                addView(button("Dismiss suggestion") { reviewSuggestion(suggestion, false) })
            }
        }
    }

    private fun reviewSuggestion(suggestion: MerchantRule, accept: Boolean) {
        save {
            val applied = store.reviewSuggestion(suggestion.merchantKey, accept)
            if (accept && !applied) {
                Toast.makeText(this, "Your existing merchant rule takes priority.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun pair() {
        val fields = form()
        val pairedOrigin = store.syncOrigin()
        val origin = fields.field("Private HTTPS server address").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(pairedOrigin.orEmpty())
            isEnabled = pairedOrigin == null
        }
        val token = fields.field("Pairing token").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val dialog = AlertDialog.Builder(this).setTitle("Pair laptop").setView(fields)
            .setNegativeButton("Cancel", null).setPositiveButton("Save", null).show()
        val saveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        saveButton.setOnClickListener {
            if (!syncInProgress.compareAndSet(false, true)) return@setOnClickListener
            val address = origin.text.toString().trim()
            val pairingToken = token.text.toString().trim()
            saveButton.isEnabled = false
            Thread({
                val paired = try {
                    SyncClient(applicationContext).pair(address, pairingToken)
                    true
                } catch (_: Exception) {
                    false
                } finally {
                    syncInProgress.set(false)
                }
                sendBroadcast(Intent(ACTION_BUDGET_CHANGED).setPackage(packageName))
                runOnUiThread {
                    if (!dialog.isShowing || isDestroyed || isFinishing) return@runOnUiThread
                    if (paired) {
                        dialog.dismiss()
                    } else {
                        token.error = "Check the HTTPS address and pairing token."
                        saveButton.isEnabled = true
                    }
                }
            }, "private-pairing").start()
        }
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    private fun sync() {
        if (!syncInProgress.compareAndSet(false, true)) return
        render()
        Thread({
            val status = try {
                SyncClient(applicationContext).sync()
            } catch (_: Exception) {
                "Sync failed. Pending changes are saved on this phone."
            } finally {
                syncInProgress.set(false)
            }
            sendBroadcast(Intent(ACTION_BUDGET_CHANGED).setPackage(packageName))
            runOnUiThread {
                if (!isDestroyed && !isFinishing) Toast.makeText(this, status, Toast.LENGTH_LONG).show()
            }
        }, "private-sync").start()
    }

    private fun hasNotificationAccess() = CaptureCheck.hasAccess(this)

    private fun editAmount(title: String, initial: Long?, allowZero: Boolean = true, onSave: (Long) -> Boolean) {
        val fields = form()
        val amount = fields.field("Amount in SEK", monetary = true).apply {
            if (initial != null) setText(BigDecimal.valueOf(initial, 2).toPlainString().replace('.', ','))
        }
        showForm(title, fields) {
            val minor = readAmount(amount, allowZero) ?: return@showForm false
            onSave(minor)
        }
    }

    private fun readAmount(field: EditText, allowZero: Boolean): Long? {
        val entered = field.text.toString().trim()
        val value = if (allowZero && ZERO_AMOUNT.matches(entered)) 0L else parseSekAmount("$entered SEK")
        if (value == null || value < 0 || (!allowZero && value == 0L)) {
            field.error = if (allowZero) "Enter zero or a positive SEK amount" else "Enter a positive SEK amount"
            return null
        }
        return value
    }

    private fun showForm(title: String, fields: LinearLayout, onSave: () -> Boolean): AlertDialog {
        val dialog = AlertDialog.Builder(this).setTitle(title).setView(fields)
            .setNegativeButton("Cancel", null).setPositiveButton("Save", null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { if (onSave()) dialog.dismiss() }
        return dialog
    }

    private fun save(syncPurchase: Boolean = false, action: () -> Unit): Boolean {
        try {
            action()
        } catch (_: IllegalArgumentException) {
            Toast.makeText(this, "This change could not be saved. Check the values and try again.", Toast.LENGTH_LONG).show()
            return false
        } catch (_: android.database.sqlite.SQLiteException) {
            Toast.makeText(this, "The phone could not save this change. Try again.", Toast.LENGTH_LONG).show()
            return false
        }
        if (syncPurchase) AutoSync(this).schedule()
        render()
        return true
    }

    private fun money(minor: Long) = "${numberFormat.format(BigDecimal.valueOf(minor, 2))} SEK"

    private fun balanceColor(minor: Long) = if (minor < 0) expense else ink

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun weighted() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

    private fun form() = column().apply { setPadding(dp(20), dp(8), dp(20), 0) }

    private fun LinearLayout.field(hint: String, monetary: Boolean = false): EditText {
        val field = EditText(this@MainActivity).apply {
            this.hint = hint
            setSingleLine()
            if (monetary) {
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            }
        }
        addView(field)
        return field
    }

    private fun text(value: String, size: Int, bold: Boolean = false, color: Int = ink) = TextView(this).apply {
        this.text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun LinearLayout.label(value: String, size: Int, bold: Boolean = false, color: Int = ink) {
        addView(text(value, size, bold, color).apply { setPadding(0, dp(4), 0, dp(4)) })
    }

    private fun LinearLayout.card(): LinearLayout {
        val card = column().apply {
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(12).toFloat()
            }
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
            bottomMargin = dp(8)
        })
        return card
    }

    private fun button(title: String, primary: Boolean = false, action: () -> Unit) = Button(this).apply {
        text = title
        isAllCaps = false
        if (primary) {
            backgroundTintList = android.content.res.ColorStateList.valueOf(accent)
            setTextColor(Color.WHITE)
        }
        setOnClickListener { action() }
    }

    companion object {
        const val ACTION_REVIEW = "app.taptobudget.REVIEW"
        const val ACTION_BUDGET_CHANGED = "app.taptobudget.BUDGET_CHANGED"
        private const val WALLET_PACKAGE = "com.google.android.apps.walletnfcrel"
        private const val REVIEW_PERMISSION_REQUEST = 1
        private const val TEST_PERMISSION_REQUEST = 2
        private val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+")
        private val ZERO_AMOUNT = Regex("0+(?:[.,]0{1,2})?")
        private val syncInProgress = AtomicBoolean()
    }
}
