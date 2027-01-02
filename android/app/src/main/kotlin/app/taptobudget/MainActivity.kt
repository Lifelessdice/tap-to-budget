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
import android.content.res.Configuration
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
        "miscellaneous" to "Other",
        "buffer" to "Buffer",
        "fixed" to "Fixed bills",
    )
    private var selectedMonth = currentMonth()
    private var screen = Screen.BUDGET
    private var settingsReturn = Screen.BUDGET
    private var currentScroll: ScrollView? = null
    private var renderedScreen: Screen? = null
    private var renderedMonth: YearMonth? = null
    private val budgetChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = render()
    }
    private var purchaseQuery = ""
    private val night by lazy {
        resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    }
    private fun tone(day: Long, dark: Long) = (if (night) dark else day).toInt()
    private val canvasColor get() = tone(0xFFF5F7F3, 0xFF101311)
    private val surface get() = tone(0xFFFFFFFF, 0xFF191E1B)
    private val raised get() = tone(0xFFF0F4F0, 0xFF252E28)
    private val border get() = tone(0xFFE2E8E3, 0xFF35423A)
    private val ink get() = tone(0xFF0C2C22, 0xFFF2F5F0)
    private val muted get() = tone(0xFF41534E, 0xFFB7C5BB)
    private val expense get() = tone(0xFF872B26, 0xFFFFB4A2)
    private val accent get() = tone(0xFF125D31, 0xFFC6F36B)
    private val forest get() = tone(0xFF09462F, 0xFF163F30)
    private val lime get() = tone(0xFFB3F640, 0xFFC6F36B)
    private val onLime = 0xFF0C2C22.toInt()
    private val primaryFill get() = if (night) lime else forest
    private val onPrimary get() = if (night) onLime else Color.WHITE

    private enum class Screen { BUDGET, PURCHASES, SETTINGS }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (night) setTheme(android.R.style.Theme_Material_NoActionBar)
        super.onCreate(savedInstanceState)
        store = BudgetStore(this)
        AutoSync(this).schedule()
        savedInstanceState?.getString("month")?.let { selectedMonth = YearMonth.parse(it) }
        savedInstanceState?.getString("screen")?.let { screen = Screen.valueOf(it) }
        window.statusBarColor = canvasColor
        window.navigationBarColor = surface
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (night) 0 else
            android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        savedInstanceState?.getString("settingsReturn")?.let { settingsReturn = Screen.valueOf(it) }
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
        outState.putString("settingsReturn", settingsReturn.name)
        outState.putString("screen", screen.name)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        store.close()
        super.onDestroy()
    }

    private fun navigate(target: Screen) {
        if (target == Screen.SETTINGS && screen != target) settingsReturn = screen
        if (target == Screen.BUDGET) purchaseQuery = ""
        screen = target
        render()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        when (screen) {
            Screen.SETTINGS -> navigate(settingsReturn)
            Screen.PURCHASES -> navigate(Screen.BUDGET)
            Screen.BUDGET -> super.onBackPressed()
        }
    }

    private fun topBar() = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(15), dp(4), dp(10), 0)
        minimumHeight = dp(56)
        if (screen == Screen.SETTINGS) {
            addView(iconButton("back", "Back") { navigate(settingsReturn) })
            addView(text("Settings", 23, true), weighted())
            @Suppress("DEPRECATION")
            val version = packageManager.getPackageInfo(packageName, 0).versionName
            if (!version.isNullOrBlank()) {
                addView(text("v$version", 13, color = muted).apply { setPadding(0, 0, dp(9), 0) })
            }
        } else {
            addView(glyph("wallet", 37))
            addView(text("Tap to Budget", 21, true).apply { setPadding(dp(9), 0, 0, 0) }, weighted())
            addView(iconButton("settings", "Settings") { navigate(Screen.SETTINGS) })
        }
    }

    private fun bottomDock() = row().apply {
        gravity = Gravity.CENTER
        background = rounded(surface, 22).apply {
            cornerRadii = floatArrayOf(22f,22f,22f,22f,0f,0f,0f,0f).map { it * resources.displayMetrics.density }.toFloatArray()
        }
        elevation = dp(4).toFloat()
        setPadding(dp(6), dp(7), dp(6), dp(7))
        fun destination(title: String, icon: String, target: Screen): Button {
            val chosen = screen == target
            val tint = if (chosen) accent else muted
            return button(title) { navigate(target) }.apply {
                textSize = 14f
                setTypeface(typeface, if (chosen) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(tint)
                isSelected = chosen
                setPadding(0, dp(2), 0, dp(2))
                minHeight = dp(52)
                background = touch(Color.TRANSPARENT, 18)
                setCompoundDrawablesWithIntrinsicBounds(null, budgetIcon(icon, tint, dp(26)), null, null)
                compoundDrawablePadding = dp(3)
            }
        }
        addView(destination("Budget", "budget", Screen.BUDGET), weighted())
        addView(iconButton("plus", "Add purchase", 32, onLime) { addPurchase() }.apply {
            background = touch(lime, 30)
        }, LinearLayout.LayoutParams(dp(56), dp(56)))
        addView(destination("Purchases", "purchases", Screen.PURCHASES), weighted())
    }

    private fun render() {
        if (isFinishing || isDestroyed) return
        val previousY = if (renderedScreen == screen && renderedMonth == selectedMonth) {
            currentScroll?.scrollY ?: 0
        } else 0
        val root = column().apply { setBackgroundColor(canvasColor) }
        root.addView(topBar())
        val scroll = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        val content = column().apply { setPadding(dp(15), dp(3), dp(15), dp(24)) }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        if (screen != Screen.SETTINGS) root.addView(bottomDock())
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
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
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
        content.addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(21), 0, dp(21), dp(4))
            addView(iconButton("prev", "Previous month") { selectedMonth = selectedMonth.minusMonths(1); render() })
            addView(text(selectedMonth.format(monthFormat), 22, true).apply {
                gravity = Gravity.CENTER
                contentDescription = "${selectedMonth.format(monthFormat)}. Return to this month"
                setOnClickListener { selectedMonth = currentMonth(); render() }
            }, weighted())
            addView(iconButton("next", "Next month") { selectedMonth = selectedMonth.plusMonths(1); render() })
        })
    }

    private fun showBudget(content: LinearLayout, snapshot: BudgetSnapshot) {
        showMonth(content)
        val allowance = snapshot.allowanceMinor
        val remaining = snapshot.remainingMinor
        val pace = spendingPace(selectedMonth, remaining)
        val light = 0xFFE2F3E9.toInt()
        content.addView(column().apply {
            background = rounded(forest, 21)
            setPadding(dp(20), dp(4), dp(16), dp(16))
            addView(row().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(text(if (remaining < 0) "Over budget" else "Left to spend", 18, color = Color.WHITE), weighted())
                addView(iconButton("edit", "Edit monthly allowance", 21, Color.WHITE) {
                    editAmount("Monthly allowance", allowance) { save { store.saveBudget(selectedMonth, it) } }
                })
            })
            addView(text(kr(remaining), 39, true, if (remaining < 0) 0xFFFFC7AB.toInt() else Color.WHITE).apply {
                letterSpacing = -0.035f
                setAutoSizeTextTypeUniformWithConfiguration(19, 39, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                maxLines = 1
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)))
            addView(meter(remaining, allowance, hero = true))
            addView(text("of " + kr(allowance), 15, color = light).apply { setPadding(0, dp(7), 0, dp(10)) })
            if (pace.days > 0) {
                addView(line().apply { setBackgroundColor(0x6686B49C) })
                addView(row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(11), 0, 0)
                    fun metric(label: String, amount: Long) = column().apply {
                        addView(text(label, 14, color = light))
                        addView(text(kr(amount), 20, true, Color.WHITE).apply {
                            setPadding(0, dp(2), 0, 0)
                            setAutoSizeTextTypeUniformWithConfiguration(12, 20, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                            maxLines = 1
                        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(28)))
                    }
                    addView(metric("Per day", pace.dailyMinor), weighted())
                    addView(line().apply { setBackgroundColor(0x6686B49C) }, LinearLayout.LayoutParams(dp(1), dp(36)))
                    val label = if (pace.days == 1) "Today" else "Next ${minOf(7, pace.days)} days"
                    addView(metric(label, pace.nextWeekMinor), weighted().apply { marginStart = dp(18) })
                })
            }
        })
        val pending = snapshot.purchases.count { it.category == null || it.amountMinor == null }
        if (pending > 0) {
            val count = if (pending == 1) "1 purchase" else "$pending purchases"
            val summary = if (snapshot.awaitingMinor > 0) "$count to review · ${kr(snapshot.awaitingMinor)}" else "$count to review"
            content.addView(actionRow(summary, "purchases") { navigate(Screen.PURCHASES) }.apply {
                background = touch(tone(0xFFFFEACA, 0xFF50391D), 16)
                layoutParams = (layoutParams as LinearLayout.LayoutParams).apply { topMargin = dp(12); bottomMargin = 0 }
            })
        }
        content.section("Categories")
        val balances = snapshot.categories.associateBy { it.name }
        content.card().apply {
            categories.entries.forEachIndexed { index, (id, title) ->
                if (index > 0) addView(line())
                val category = balances[id]
                val limit = category?.limitMinor ?: 0L
                val left = category?.remainingMinor ?: 0L
                addView(row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(69)
                    setPadding(0, dp(7), 0, dp(7))
                    background = touch(Color.TRANSPARENT, 8)
                    addView(badge(id), LinearLayout.LayoutParams(dp(42), dp(42)))
                    addView(column().apply {
                        addView(row().apply {
                            gravity = Gravity.CENTER_VERTICAL
                            addView(text(title, 17, true), weighted())
                            addView(text(kr(left), 16, true, balanceColor(left)).apply {
                                gravity = Gravity.END
                                maxWidth = dp(137)
                            })
                        })
                        addView(text("of " + kr(limit), 14, color = muted))
                        addView(meter(left, limit))
                    }, weighted().apply { marginStart = dp(12) })
                    contentDescription = "$title, ${kr(left)} left of ${kr(limit)}. Edit limit"
                    setOnClickListener {
                        editAmount("$title limit", limit) { save { store.saveCategory(selectedMonth, id, it, id == "fixed") } }
                    }
                })
            }
        }
    }

    private fun showPurchases(content: LinearLayout, snapshot: BudgetSnapshot) {
        showMonth(content)
        if (selectedMonth != renderedMonth) purchaseQuery = ""
        val results = column()
        val activeCategories = snapshot.categories.map { it.name }.toSet()
        fun filterPurchases() {
            results.removeAllViews()
            val term = purchaseQuery.trim()
            val purchases = if (term.isEmpty()) snapshot.purchases else snapshot.purchases.filter {
                (it.merchant ?: "Unknown merchant").contains(term, ignoreCase = true) ||
                    (categories[it.category] ?: "Uncategorised").contains(term, ignoreCase = true)
            }
            if (term.isNotEmpty() && purchases.isEmpty()) {
                results.label("No matching purchases.", 16, color = muted)
            } else {
                purchaseGroups(results, purchases, activeCategories)
            }
        }
        if (snapshot.purchases.isNotEmpty()) {
            content.field("Search merchant or category").apply {
                textSize = 16f
                setTextColor(ink)
                setHintTextColor(muted)
                minHeight = dp(48)
                background = rounded(surface, 14)
                setPadding(dp(14), dp(9), dp(14), dp(9))
                setCompoundDrawablesWithIntrinsicBounds(budgetIcon("search", muted, dp(21)), null, null, null)
                compoundDrawablePadding = dp(10)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH or
                    android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                setText(purchaseQuery)
                setSelection(length())
                onChange {
                    purchaseQuery = it
                    filterPurchases()
                }
            }
        } else purchaseQuery = ""
        content.addView(results)
        filterPurchases()
    }

    private fun purchaseGroups(content: LinearLayout, purchases: List<Purchase>, activeCategories: Set<String>) {
        val (pending, reviewed) = purchases.partition { it.amountMinor == null || it.category == null }
        content.section("Needs review")
        if (pending.isEmpty()) {
            content.label("No purchases need review this month.", 16, color = muted)
        } else {
            content.card().apply {
                pending.forEachIndexed { index, purchase ->
                    if (index != 0) addView(line())
                    purchaseCard(this, purchase, activeCategories)
                }
            }
        }
        if (reviewed.isNotEmpty()) {
            content.section("Categorised")
            content.card().apply {
                reviewed.forEachIndexed { index, purchase ->
                    if (index != 0) addView(line())
                    purchaseCard(this, purchase, activeCategories)
                }
            }
        }
    }

    private fun purchaseCard(content: LinearLayout, purchase: Purchase, activeCategories: Set<String>) {
        val merchant = purchase.merchant ?: "Unknown merchant"
        val amount = purchase.amountMinor
        val category = purchase.category?.let { categories[it] ?: it } ?: "Uncategorised"
        val date = java.time.format.DateTimeFormatter.ofPattern("MMM d, uuuu", Locale.ENGLISH)
            .format(purchase.occurredAt.atZone(stockholm))
        val subtitle = if (purchase.category == null) date else "$date · $category"
        val amountSummary = amount?.let(::kr) ?: "Amount needed"
        val rowBackground = android.util.TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, rowBackground, true)
        content.addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPadding(0, dp(8), 0, dp(8))
            if (rowBackground.resourceId != 0) setBackgroundResource(rowBackground.resourceId)
            addView(badge(purchase.category ?: "merchant"), LinearLayout.LayoutParams(dp(42), dp(42)))
            addView(column().apply {
                addView(text(merchant, 16, bold = true))
                addView(text(subtitle, 13, color = muted))
            }, weighted().apply { marginStart = dp(12) })
            addView(text(amountSummary, 15, bold = amount != null, color = if (amount == null) muted else ink).apply {
                gravity = Gravity.END
                maxWidth = dp(124)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8)
            })
            addView(glyph("next", 18), LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginStart = dp(5) })
            contentDescription = "$merchant, $date, $category, $amountSummary"
            isFocusable = true
            setOnClickListener {
                val details = form()
                val dialog = purchaseDialog(merchant, details)
                val amountLabel = when {
                    amount == null -> "Amount needs review"
                    amount < 0 -> "Refund ${kr(-amount)}"
                    else -> kr(amount)
                }
                details.label(amountLabel, 26, bold = true, color = accent)
                details.label("${dateFormat.format(purchase.occurredAt)}  ·  $category", 15, color = muted)
                if (purchase.dirty && amount != null) details.label("Waiting to sync", 15, color = muted)
                if (purchase.confirmed) details.label("Matched to a statement", 15, color = muted)

                fun detailAction(title: String, icon: String, action: () -> Unit) {
                    details.addView(actionRow(title, icon) {
                        dialog.dismiss()
                        action()
                    }.apply { if (icon == "delete") setTextColor(expense) })
                }

                if (amount == null || amount > 0) {
                    if (activeCategories.isEmpty()) {
                        detailAction("Set up monthly categories", "budget") {
                            screen = Screen.BUDGET
                            render()
                        }
                    } else {
                        detailAction("Edit category", purchase.category ?: "budget") { editCategory(purchase, activeCategories) }
                    }
                    detailAction(if (amount == null) "Enter amount" else "Edit amount", "edit") {
                        editAmount("Purchase amount", amount, allowZero = false) { updated ->
                            save(syncPurchase = true) { store.setAmount(purchase.id, updated) }
                        }
                    }
                } else if (purchase.category == null) {
                    details.label("Choose a category on the original purchase.", 15, color = muted)
                }
                if (amount != null && amount > 0) {
                    detailAction("Record refund", "back") {
                        editAmount("Refund amount", null, allowZero = false) { refund ->
                            save(syncPurchase = true) { store.recordRefund(purchase.id, refund, Instant.now()) }
                        }
                    }
                }
                detailAction("Delete purchase", "delete") { confirmDeletion(purchase) }
                details.addView(button("Close") { dialog.dismiss() })
                dialog.show()
            }
        })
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

    private fun purchaseDialog(title: String, fields: LinearLayout): AlertDialog {
        fields.setPadding(dp(20), dp(18), dp(20), dp(12))
        fields.label(title, 22, bold = true)
        val scroll = ScrollView(this).apply { addView(fields) }
        return AlertDialog.Builder(this).setView(scroll).create().apply {
            window?.setBackgroundDrawable(rounded(surface, 24))
            setOnShowListener {
                window?.setLayout(minOf(dp(440), resources.displayMetrics.widthPixels - dp(32)), ViewGroup.LayoutParams.WRAP_CONTENT)
            }
        }
    }

    private fun addPurchase() {
        val fields = form()
        val dialog = purchaseDialog("Add purchase", fields)
        fields.label("Today · SEK", 14, color = muted)
        val amount = fields.field("Amount in SEK", monetary = true).apply {
            textSize = 26f
            setTextColor(ink)
            typeface = Typeface.DEFAULT_BOLD
        }
        val merchant = fields.field("Merchant (optional)")
        val active = store.snapshot(currentMonth()).categories.map { it.name }.toSet()
        val options = listOf<String?>(null) + categories.keys.filter { it in active }
        val labels = options.map { categories[it] ?: "Automatic" }.toTypedArray()
        var category: String? = null
        val remember = CheckBox(this).apply {
            text = "Remember this merchant"
            setTextColor(ink)
            minHeight = dp(48)
        }
        fun refreshRule() {
            val allowed = category != null && category != "fixed" && merchantKey(merchant.text.toString()) != null
            remember.visibility = if (allowed) android.view.View.VISIBLE else android.view.View.GONE
            remember.isChecked = false
        }
        refreshRule()
        merchant.onChange { refreshRule() }
        if (active.isNotEmpty()) {
            fields.label("Category", 14, color = muted)
            lateinit var picker: Button
            picker = actionRow("Automatic", "budget") {
                AlertDialog.Builder(this).setTitle("Purchase category")
                    .setSingleChoiceItems(labels, options.indexOf(category)) { chooser, index ->
                        category = options[index]
                        picker.text = labels[index]
                        picker.setCompoundDrawablesWithIntrinsicBounds(
                            budgetIcon(category ?: "budget", ink, dp(22)), null, budgetIcon("next", ink, dp(18)), null,
                        )
                        refreshRule()
                        chooser.dismiss()
                    }.setNegativeButton("Cancel", null).show()
            }
            fields.addView(picker)
            fields.addView(remember)
        } else {
            fields.label("Set category limits in Budget to categorise purchases.", 14, color = muted)
        }
        fields.addView(button("Save purchase", primary = true) {
            val minor = readAmount(amount, allowZero = false) ?: return@button
            val name = merchant.text.toString().trim().ifEmpty { null }
            if (name != null && name.length > 120) {
                merchant.error = "Use up to 120 characters"
                return@button
            }
            val now = Instant.now()
            val saved = save(syncPurchase = true) {
                store.recordManual(name, minor, now, category, remember.isChecked)
                selectedMonth = currentMonth(now)
                purchaseQuery = ""
            }
            if (saved) dialog.dismiss()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12)
        })
        fields.addView(button("Cancel") { dialog.dismiss() })
        dialog.show()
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
        val status = detectionStatus()
        val reviewEnabled = getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
        val testAvailable = granted && enabled
        val openAccess = { openAndroidSettings(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }

        content.section("Payment detection")
        content.card().apply {
            addView(row().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(glyph("signal", 24, if (status == "Listening") accent else muted))
                addView(android.widget.Switch(this@MainActivity).apply {
                    text = when {
                        !enabled -> "Capture purchases from allowed sources"
                        status == "Listening" -> "Listening for purchases"
                        else -> status
                    }
                    contentDescription = "Capture purchases from allowed sources"
                    textSize = 16f
                    setTextColor(ink)
                    minHeight = dp(52)
                    switchPadding = dp(8)
                    thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                    trackTintList = android.content.res.ColorStateList.valueOf(if (enabled) accent else muted)
                    isChecked = enabled
                    setOnClickListener {
                        val checked = isChecked
                        if (!save { store.setCaptureEnabled(checked) }) isChecked = enabled
                    }
                }, weighted().apply { marginStart = dp(12) })
            })
            label(if (granted) "Android notification access granted" else "Android notification access is off", 14, color = muted)
            if (!granted) {
                addView(actionRow("Open Android notification access", "settings", action = openAccess))
            }
            addView(line())
            addView(actionRow(if (CaptureCheck.running) "Checking…" else "Test notification capture", "bell", primary = true) {
                startCaptureCheck()
            }.apply {
                isEnabled = testAvailable && !CaptureCheck.running
                alpha = if (isEnabled || CaptureCheck.running) 1f else 0.5f
            })
            addView(actionRow("Preview sample purchase", "eye") { previewSample() })
            label("Both checks leave your budget untouched.", 14, color = muted)
            if (!testAvailable) {
                label("To test, grant notification access and enable capture above.", 14, color = muted)
            } else {
                if (!reviewEnabled) {
                    label("Allow this app to post notifications for the test and review reminders.", 14, color = muted)
                    addView(actionRow("Open notification settings", "settings") { appNotificationSettings() })
                }
                CaptureCheck.result?.let { label(it, 16, bold = true) }
            }
        }

        content.section("Allowed sources")
        val sources = store.sources().sorted()
        content.card().apply {
            if (sources.isEmpty()) label("Add the app that posts your payment alerts.", 15, color = muted)
            if ("com.android.chrome" in sources) {
                label("Chrome is still allowed. Remove it after browser testing to avoid reading unrelated alerts.", 15, color = expense)
            }
            for (source in sources) {
                val name = if (source == WALLET_PACKAGE) "Google Wallet" else source
                val icon = try {
                    packageManager.getApplicationIcon(source)
                } catch (_: PackageManager.NameNotFoundException) {
                    null
                }
                addView(row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    val sourceIcon = if (icon == null) glyph("wallet", 24) else android.widget.ImageView(this@MainActivity).apply {
                        setImageDrawable(icon)
                    }
                    addView(sourceIcon, LinearLayout.LayoutParams(dp(28), dp(28)))
                    addView(text(name, 16, bold = true), weighted().apply { marginStart = dp(12) })
                    addView(button("Remove") { save { store.setSource(source, false) } }.apply {
                        contentDescription = "Remove source $name"
                        setTextColor(accent)
                    })
                })
                addView(line())
            }
            if (WALLET_PACKAGE !in sources) {
                addView(actionRow("Allow Google Wallet", "wallet") { save { store.setSource(WALLET_PACKAGE, true) } })
            }
            addView(actionRow("Choose installed app", "plus") { chooseSource(sources.toSet()) })
        }

        showSync(content)

        content.section("Notification settings")
        content.card().apply {
            label(if (reviewEnabled) "Review reminders are available" else "Review reminders are off", 15, color = muted)
            if (!reviewEnabled && Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                addView(actionRow("Enable review reminders", "bell") {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REVIEW_PERMISSION_REQUEST)
                })
            }
            addView(actionRow("Manage notifications in Android", "settings") { appNotificationSettings() })
            if (granted) addView(actionRow("Open Android notification access", "settings", action = openAccess))
        }

        content.section("Advanced sources")
        content.card().apply {
            if (WALLET_PACKAGE in sources) label("Google Wallet · $WALLET_PACKAGE", 14, color = muted)
            addView(actionRow("Add source by Android package name", "plus") { addSource() })
        }

        showRules(content)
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
        val origin = store.syncOrigin()
        val syncing = syncInProgress.get()
        content.section("Private sync")
        content.card().apply {
            addView(row().apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                addView(glyph("cloud", 24))
                addView(text(if (origin == null) "Pair with your private laptop server." else "Paired", 16),
                    weighted().apply { marginStart = dp(12) })
                if (origin != null) addView(glyph("check", 22, accent))
            })
            if (origin != null) {
                addView(line())
                val autoSync = AutoSync(this@MainActivity)
                val enabled = autoSync.enabled()
                addView(row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(glyph("sync", 24))
                    addView(android.widget.Switch(this@MainActivity).apply {
                        text = "Automatic sync"
                        contentDescription = "Sync automatically when connected"
                        textSize = 16f
                        setTextColor(ink)
                        minHeight = dp(48)
                        switchPadding = dp(8)
                        thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                        trackTintList = android.content.res.ColorStateList(
                            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                            intArrayOf(accent, muted),
                        )
                        isChecked = enabled
                        setOnCheckedChangeListener { _, checked -> autoSync.setEnabled(checked) }
                    }, weighted().apply { marginStart = dp(12) })
                })
                addView(line())
                label(origin, 14, color = muted)
                label(if (syncing) "Syncing…" else store.syncStatus(), 14, color = muted)
                addView(actionRow("Sync now", "sync", primary = true) { sync() }.apply { isEnabled = !syncing })
            }
            addView(actionRow(if (origin == null) "Pair laptop" else "Update pairing", "cloud") { pair() }
                .apply { isEnabled = !syncing })
        }
        val suggestions = store.suggestions()
        if (suggestions.isEmpty()) return
        content.section("Suggested merchant rules")
        for (suggestion in suggestions) {
            content.card().apply {
                label(suggestion.merchantKey, 17, bold = true)
                label(categories[suggestion.category] ?: suggestion.category, 16)
                addView(actionRow("Accept suggestion", "check") { reviewSuggestion(suggestion, true) })
                addView(actionRow("Dismiss suggestion", "delete") { reviewSuggestion(suggestion, false) })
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

    private fun EditText.onChange(action: (String) -> Unit) {
        addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) = action(s.toString())
        })
    }

    private fun LinearLayout.field(hint: String, monetary: Boolean = false): EditText {
        val field = EditText(this@MainActivity).apply {
            this.hint = hint
            setSingleLine()
            if (monetary) {
                // A locale-specific digit filter can silently turn a pasted 75,50 into 7550.
                // Keep the decimal keypad, then validate the complete original string on save.
                setRawInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
            }
        }
        addView(field)
        return field
    }

    private fun kr(amount: Long) = money(amount).removeSuffix(" SEK") + " kr"

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun touch(color: Int, radius: Int) = android.graphics.drawable.RippleDrawable(
        android.content.res.ColorStateList.valueOf(tone(0x260B663F, 0x26D2FFB6)), rounded(color, radius), rounded(Color.WHITE, radius)
    )

    private fun glyph(name: String, size: Int = 22, color: Int = ink) = android.widget.ImageView(this).apply {
        setImageDrawable(budgetIcon(name, color, dp(size)))
        importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun badge(name: String) = glyph(name, 21, onLime).apply {
        val tint = when (name) {
            "groceries" -> 0xFFDDF6BF
            "fun" -> 0xFFE9DDFC
            "household" -> 0xFFDDECFD
            "merchant" -> 0xFFFCE2DA
            "buffer" -> 0xFFFCEBC5
            "fixed" -> 0xFFD4EEE6
            else -> 0xFFE7ECE7
        }
        setPadding(dp(11), dp(11), dp(11), dp(11))
        background = rounded(tint.toInt(), 24)
    }

    private fun line() = android.view.View(this).apply {
        setBackgroundColor(border)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxOf(1, dp(1)))
    }

    private fun text(value: String, size: Int, bold: Boolean = false, color: Int = ink) = TextView(this).apply {
        text = value
        fontFeatureSettings = "tnum"
        textSize = size.toFloat()
        setTextColor(color)
        includeFontPadding = false
        if (bold) {
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            letterSpacing = -0.018f
        }
    }

    private fun LinearLayout.label(value: String, size: Int, bold: Boolean = false, color: Int = ink) {
        addView(text(value, size, bold, color).apply { setPadding(0, dp(4), 0, dp(4)) })
    }

    private fun LinearLayout.section(title: String) {
        addView(text(title, 21, true).apply { setPadding(dp(3), dp(16), 0, dp(10)) })
    }

    private fun LinearLayout.card(): LinearLayout {
        val card = column().apply {
            background = rounded(surface, 19)
            setPadding(dp(14), dp(6), dp(14), dp(6))
        }
        addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return card
    }

    private fun button(title: String, primary: Boolean = false, action: () -> Unit) = Button(this).apply {
        text = title
        isAllCaps = false
        textSize = 16f
        includeFontPadding = false
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        minWidth = 0
        minimumWidth = 0
        minHeight = dp(48)
        minimumHeight = dp(48)
        setPadding(dp(11), dp(9), dp(11), dp(9))
        backgroundTintList = null
        stateListAnimator = null
        background = touch(if (primary) primaryFill else Color.TRANSPARENT, 13)
        setTextColor(if (primary) onPrimary else accent)
        setOnClickListener { action() }
    }

    private fun iconButton(icon: String, label: String, size: Int = 24, tint: Int = ink, action: () -> Unit) =
        button("", action = action).apply {
            contentDescription = label
            val inset = dp((48 - size) / 2)
            setPadding(inset, 0, inset, 0)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            setCompoundDrawablesWithIntrinsicBounds(budgetIcon(icon, tint, dp(size)), null, null, null)
            gravity = Gravity.CENTER
        }

    private fun actionRow(title: String, icon: String, primary: Boolean = false, action: () -> Unit) =
        button(title, primary, action).apply {
            val tint = if (primary) onPrimary else ink
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            compoundDrawablePadding = dp(11)
            setCompoundDrawablesWithIntrinsicBounds(
                budgetIcon(icon, tint, dp(22)), null, budgetIcon("next", tint, dp(18)), null,
            )
            setTextColor(tint)
            background = touch(if (primary) primaryFill else raised, 13)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(5)
                bottomMargin = dp(5)
            }
        }

    private fun meter(remaining: Long, total: Long, hero: Boolean = false) = android.view.View(this).apply {
        val ratio = if (total > 0) remaining.toDouble() / total else 0.0
        val fill = if (remaining < 0) 0xFFF49E87.toInt() else if (hero) lime else 0xFF96D941.toInt()
        val track = if (hero) 0xFF487563.toInt() else border
        val bar = android.graphics.drawable.ClipDrawable(rounded(fill, 9), Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL)
        background = android.graphics.drawable.LayerDrawable(arrayOf(rounded(track, 9), bar))
        bar.level = if (remaining < 0) 10000 else (ratio.coerceIn(0.0, 1.0) * 10000).toInt()
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(if (hero) 11 else 7)).apply {
            topMargin = dp(if (hero) 8 else 5)
        }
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
