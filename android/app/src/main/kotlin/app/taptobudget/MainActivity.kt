package app.taptobudget

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentName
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
        if (requestCode == REVIEW_PERMISSION_REQUEST) render()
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
        val root = column().apply {
            setBackgroundColor(canvasColor)
            setPadding(dp(16), dp(12), dp(16), 0)
        }
        root.label("Tap to Budget", 25, bold = true)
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
        when (screen) {
            Screen.BUDGET -> showBudget(content, store.snapshot(selectedMonth))
            Screen.PURCHASES -> showPurchases(content, store.snapshot(selectedMonth))
            Screen.SETTINGS -> showSettings(content)
        }
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(dp(16) + bars.left, dp(12) + bars.top, dp(16) + bars.right, bars.bottom)
                insets
            }
        }
        setContentView(root)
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

    private fun showSettings(content: LinearLayout) {
        content.label("Notification capture", 21, bold = true)
        content.card().apply {
            val granted = hasNotificationAccess()
            label(if (granted) "Android notification access granted" else "Android notification access is off", 16)
            label("Tap to Budget reads payment text only from sources you allow.", 15, color = muted)
            addView(button("Open Android notification access") {
                try {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                } catch (_: android.content.ActivityNotFoundException) {
                    Toast.makeText(this@MainActivity, "Open notification access in Android settings.", Toast.LENGTH_LONG).show()
                }
            })
            val capture = CheckBox(this@MainActivity).apply {
                text = "Capture purchases from allowed sources"
                isChecked = store.isCaptureEnabled()
                setOnCheckedChangeListener { _, enabled -> save { store.setCaptureEnabled(enabled) } }
            }
            addView(capture)
            val reviewEnabled = getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
            label(if (reviewEnabled) "Purchase review reminders are available" else "Purchase review reminders are off", 15, color = muted)
            if (!reviewEnabled && Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                addView(button("Enable review reminders") {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REVIEW_PERMISSION_REQUEST)
                })
            }
            addView(button("Manage review reminders in Android") {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            })
        }
        content.label("Allowed sources", 21, bold = true)
        val sources = store.sources().sorted()
        if (sources.isEmpty()) content.label("Add the app that posts your payment alerts.", 16, color = muted)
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

    private fun hasNotificationAccess(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
        return enabled.split(':').any { ComponentName.unflattenFromString(it)?.packageName == packageName }
    }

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
        private val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+")
        private val ZERO_AMOUNT = Regex("0+(?:[.,]0{1,2})?")
        private val syncInProgress = AtomicBoolean()
    }
}
