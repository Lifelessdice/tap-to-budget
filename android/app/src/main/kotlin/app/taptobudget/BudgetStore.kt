package app.taptobudget

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.Instant
import java.time.YearMonth
import java.util.UUID

private val categoryIds = setOf("groceries", "fun", "household", "miscellaneous", "buffer", "fixed")

internal fun categoryAllowed(category: String): Boolean = category in categoryIds

internal data class BudgetSeed(val month: YearMonth, val allowance: Long, val limits: Map<String, Long>)

internal data class SyncEntry(
    val purchase: Purchase,
    val revision: Long,
    val source: String,
    val deleted: Boolean,
    val wasUnknown: Boolean,
)

class BudgetStore internal constructor(context: Context, databaseName: String) :
    SQLiteOpenHelper(context.applicationContext, databaseName, null, 1) {
    constructor(context: Context) : this(context, "budget.db")

    private val preferences = context.getSharedPreferences("local_settings", Context.MODE_PRIVATE)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE monthly_budget (month TEXT PRIMARY KEY, allowance INTEGER NOT NULL)")
        db.execSQL("""
            CREATE TABLE categories (
                month TEXT NOT NULL, name TEXT NOT NULL, budget_limit INTEGER NOT NULL,
                fixed INTEGER NOT NULL, PRIMARY KEY(month, name)
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE purchases (
                id TEXT PRIMARY KEY, month TEXT NOT NULL, merchant TEXT, amount INTEGER,
                category TEXT, occurred_at INTEGER NOT NULL, source TEXT NOT NULL, original_id TEXT,
                revision INTEGER NOT NULL DEFAULT 1, acknowledged INTEGER NOT NULL DEFAULT 0,
                deleted INTEGER NOT NULL DEFAULT 0, was_unknown INTEGER NOT NULL, confirmed INTEGER NOT NULL DEFAULT 0
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX purchases_month ON purchases(month, deleted, occurred_at)")
        db.execSQL("CREATE INDEX purchases_original ON purchases(original_id)")
        db.execSQL("CREATE TABLE rules (merchant_key TEXT PRIMARY KEY, category TEXT NOT NULL)")
        db.execSQL("CREATE TABLE suggestions (merchant_key TEXT PRIMARY KEY, category TEXT NOT NULL)")
        db.execSQL("CREATE TABLE reviewed_suggestions (merchant_key TEXT, category TEXT, PRIMARY KEY(merchant_key, category))")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("Missing budget migration from $oldVersion to $newVersion")
    }

    fun isCaptureEnabled(): Boolean = preferences.getBoolean("capture_enabled", false)

    fun setCaptureEnabled(enabled: Boolean) = preferences.edit().putBoolean("capture_enabled", enabled).apply()

    fun sources(): Set<String> = preferences.getStringSet("capture_sources", emptySet()).orEmpty().toSet()

    fun setSource(packageName: String, allowed: Boolean) {
        require(Regex("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+").matches(packageName))
        synchronized(sourceLock) {
            val updated = if (allowed) sources() + packageName else sources() - packageName
            preferences.edit().putStringSet("capture_sources", updated).apply()
        }
    }

    fun snapshot(month: YearMonth): BudgetSnapshot = transaction { db ->
        val key = month.toString()
        db.copyPriorLimits(key)
        val allowance = db.rawQuery("SELECT allowance FROM monthly_budget WHERE month = ?", arrayOf(key)).use {
            if (it.moveToFirst()) it.getLong(0) else 0L
        }
        val categories = db.rawQuery(
            "SELECT name, budget_limit, fixed FROM categories WHERE month = ? ORDER BY name", arrayOf(key),
        ).rows {
            CategoryBalance(getString(0), getLong(1), 0, getInt(2) != 0)
        }
        val purchases = db.rawQuery(
            "SELECT * FROM purchases WHERE month = ? AND deleted = 0 ORDER BY occurred_at DESC, id", arrayOf(key),
        ).rows { purchase() }
        summarizeBudget(allowance, categories, purchases)
    }

    private fun SQLiteDatabase.copyPriorLimits(month: String) {
        val previous = rawQuery(
            "SELECT month FROM monthly_budget WHERE month <= ? ORDER BY month DESC LIMIT 1", arrayOf(month)
        ).use { if (it.moveToFirst()) it.getString(0) else null }
        if (previous == null || previous == month) return
        execSQL("INSERT OR IGNORE INTO monthly_budget SELECT ?, allowance FROM monthly_budget WHERE month = ?", arrayOf(month, previous))
        execSQL("INSERT OR IGNORE INTO categories (month, name, budget_limit, fixed) SELECT ?, name, budget_limit, fixed FROM categories WHERE month = ?", arrayOf(month, previous))
    }

    fun saveBudget(month: YearMonth, allowanceMinor: Long) {
        require(allowanceMinor in 0..MAX_MINOR)
        writableDatabase.insertWithOnConflict(
            "monthly_budget", null, values("month" to month.toString(), "allowance" to allowanceMinor),
            SQLiteDatabase.CONFLICT_REPLACE,
        ).checkInsert()
    }

    fun saveCategory(month: YearMonth, name: String, limitMinor: Long, fixed: Boolean) {
        require(categoryAllowed(name) && fixed == (name == "fixed") && limitMinor in 0..MAX_MINOR)
        writableDatabase.insertWithOnConflict(
            "categories", null, values("month" to month.toString(), "name" to name, "budget_limit" to limitMinor, "fixed" to fixed),
            SQLiteDatabase.CONFLICT_REPLACE,
        ).checkInsert()
    }

    fun recordManual(merchant: String?, amountMinor: Long, at: Instant): String =
        recordManual(merchant, amountMinor, at, null, false)

    fun recordManual(merchant: String?, amountMinor: Long, at: Instant, selectedCategory: String?, remember: Boolean): String {
        require(amountMinor in 1..MAX_MINOR)
        require(merchant == null || (merchant.length <= 120 && merchant.none(Char::isISOControl)))
        val id = UUID.randomUUID().toString()
        check(record(id, merchant?.trim()?.ifBlank { null }, amountMinor, at, "manual", selectedCategory, remember))
        return id
    }

    internal fun recordNotification(id: String, payment: ParsedPurchase, at: Instant, source: String): Boolean =
        record(id, payment.merchant, payment.amountMinor, at, source)

    private fun record(
        id: String, merchant: String?, amount: Long?, at: Instant, source: String,
        selectedCategory: String? = null, remember: Boolean = false,
    ): Boolean =
        transaction { db ->
            val month = currentMonth(at).toString()
            db.copyPriorLimits(month)
            val key = merchantKey(merchant)
            if (selectedCategory != null) {
                require(db.hasCategory(month, selectedCategory)) { "Set up this category for the month first." }
            }
            require(!remember || (key != null && selectedCategory != null && selectedCategory != "fixed")) {
                "A saved rule needs a specific merchant and a discretionary category."
            }
            val automaticCategory = key?.let {
                db.rawQuery("""
                    SELECT r.category FROM rules r JOIN categories c ON r.category = c.name
                    WHERE r.merchant_key = ? AND c.month = ?
                """.trimIndent(), arrayOf(key, month)).use { if (it.moveToFirst()) it.getString(0) else null }
            }
            val inserted = db.insertWithOnConflict(
                "purchases", null, values(
                    "id" to id, "month" to month, "merchant" to merchant, "amount" to amount,
                    "occurred_at" to at.toEpochMilli(), "source" to source,
                    "category" to (selectedCategory ?: automaticCategory),
                    "was_unknown" to (automaticCategory == null),
                ), SQLiteDatabase.CONFLICT_IGNORE,
            ) != -1L
            if (inserted && remember) db.saveRule(checkNotNull(key), checkNotNull(selectedCategory))
            inserted
        }

    fun setAmount(id: String, amountMinor: Long) = transaction { db ->
        require(amountMinor in 1..MAX_MINOR)
        val item = db.loadActive(id)
        require(item.amountMinor == null || item.amountMinor > 0) { "Enter amounts on purchases only." }
        require(amountMinor >= db.refunded(id)) { "Amount is below the recorded refunds." }
        if (item.amountMinor != amountMinor) {
            db.execSQL("UPDATE purchases SET amount = ?, revision = revision + 1, confirmed = 0 WHERE id = ?", arrayOf(amountMinor, id))
        }
    }

    fun correct(id: String, category: String?, remember: Boolean) = transaction { db ->
        val item = db.loadActive(id)
        require(item.amountMinor == null || item.amountMinor > 0) { "Change the category on the original purchase." }
        if (category != null) {
            require(db.hasCategory(currentMonth(item.occurredAt).toString(), category)) { "Set up this category for the month first." }
        }
        val key = if (remember) merchantKey(item.merchant) else null
        require(!remember || (key != null && category != null && category != "fixed")) {
            "A saved rule needs a specific merchant and a discretionary category."
        }
        if (item.category != category) {
            db.execSQL(
                "UPDATE purchases SET category = ?, revision = revision + 1 WHERE deleted = 0 AND (id = ? OR original_id = ?)",
                arrayOf(category, id, id),
            )
        }
        if (key != null) {
            db.saveRule(key, checkNotNull(category))
        }
    }

    private fun SQLiteDatabase.saveRule(key: String, category: String) {
        insertWithOnConflict(
            "rules", null, values("merchant_key" to key, "category" to category), SQLiteDatabase.CONFLICT_REPLACE,
        ).checkInsert()
        delete("suggestions", "merchant_key = ?", arrayOf(key))
    }

    fun deletePurchase(id: String) = transaction { db ->
        db.loadActive(id)
        require(db.refunded(id) == 0L) { "Remove the linked refunds first." }
        db.execSQL("UPDATE purchases SET deleted = 1, revision = revision + 1 WHERE id = ?", arrayOf(id))
    }

    fun recordRefund(originalId: String, amountMinor: Long, at: Instant): String = transaction { db ->
        val item = db.loadActive(originalId)
        val originalAmount = item.amountMinor ?: 0L
        require(amountMinor in 1..(originalAmount - db.refunded(originalId))) { "Refund exceeds the remaining purchase amount." }
        require(!at.isBefore(item.occurredAt)) { "Refund must follow the purchase." }
        val id = UUID.randomUUID().toString()
        db.insertOrThrow("purchases", null, values(
            "id" to id, "month" to currentMonth(at).toString(), "merchant" to item.merchant,
            "amount" to -amountMinor, "category" to item.category, "occurred_at" to at.toEpochMilli(),
            "source" to "manual", "original_id" to originalId, "was_unknown" to false,
        ))
        id
    }

    fun rules(): List<MerchantRule> = readableDatabase.rawQuery(
        "SELECT merchant_key, category FROM rules ORDER BY merchant_key", null,
    ).rows { MerchantRule(getString(0), getString(1)) }

    fun deleteRule(merchantKey: String) {
        writableDatabase.delete("rules", "merchant_key = ?", arrayOf(merchantKey))
    }

    fun updateRule(merchantKey: String, category: String) {
        require(categoryAllowed(category) && category != "fixed")
        check(writableDatabase.update(
            "rules", values("category" to category), "merchant_key = ?", arrayOf(merchantKey),
        ) == 1) { "Rule is unavailable." }
    }

    fun suggestions(): List<MerchantRule> = readableDatabase.rawQuery(
        "SELECT merchant_key, category FROM suggestions ORDER BY merchant_key", null,
    ).rows { MerchantRule(getString(0), getString(1)) }

    fun reviewSuggestion(merchantKey: String, accept: Boolean): Boolean = transaction { db ->
        val selection = arrayOf(merchantKey)
        val category = db.rawQuery("SELECT category FROM suggestions WHERE merchant_key = ?", selection).use {
            if (it.moveToFirst()) it.getString(0) else return@transaction false
        }
        if (accept && db.insertWithOnConflict(
                "rules", null, values("merchant_key" to merchantKey, "category" to category), SQLiteDatabase.CONFLICT_IGNORE,
            ) == -1L
        ) return@transaction false
        db.insertOrThrow("reviewed_suggestions", null, values("merchant_key" to merchantKey, "category" to category))
        db.delete("suggestions", "merchant_key = ?", selection)
        true
    }

    internal fun pendingSync(): List<SyncEntry> = readableDatabase.rawQuery("""
        SELECT * FROM purchases WHERE amount IS NOT NULL AND revision > acknowledged
        ORDER BY occurred_at, id LIMIT 100
    """.trimIndent(), null).rows {
        SyncEntry(purchase(), number("revision"), text("source")!!, number("deleted") != 0L, number("was_unknown") != 0L)
    }

    internal fun finishSync(
        acknowledgements: Map<String, Long>,
        confirmedIds: Set<String>,
        candidates: Set<MerchantRule>,
        seed: BudgetSeed? = null,
    ) = transaction { db ->
        if (seed != null) {
            require(seed.limits.keys == categoryIds && seed.allowance in 0..MAX_MINOR)
            require(seed.limits.values.all { it in 0..MAX_MINOR })
            require(seed.limits.filterKeys { it != "fixed" }.values.sum() == seed.allowance)
            val month = seed.month.toString()
            db.execSQL("INSERT OR IGNORE INTO monthly_budget (month, allowance) VALUES (?, ?)", arrayOf(month, seed.allowance))
            for ((name, limit) in seed.limits) {
                db.execSQL("INSERT OR IGNORE INTO categories (month, name, budget_limit, fixed) VALUES (?, ?, ?, ?)",
                    arrayOf(month, name, limit, if (name == "fixed") 1 else 0))
            }
        }
        for ((id, revision) in acknowledgements) {
            db.execSQL("UPDATE purchases SET acknowledged = ? WHERE id = ? AND revision = ?", arrayOf(revision, id, revision))
        }
        db.execSQL("UPDATE purchases SET confirmed = 0 WHERE confirmed = 1 AND revision = acknowledged")
        for (id in confirmedIds) {
            db.execSQL("UPDATE purchases SET confirmed = 1 WHERE id = ? AND revision = acknowledged AND deleted = 0", arrayOf(id))
        }
        for ((key, category) in candidates) {
            db.execSQL("""
                INSERT OR IGNORE INTO suggestions (merchant_key, category)
                SELECT ?, ? WHERE NOT EXISTS (SELECT 1 FROM rules WHERE merchant_key = ?)
                AND NOT EXISTS (SELECT 1 FROM reviewed_suggestions WHERE merchant_key = ? AND category = ?)
            """.trimIndent(), arrayOf(key, category, key, key, category))
        }
    }

    fun syncOrigin(): String? = preferences.getString("sync_origin", null)

    fun syncStatus(): String {
        val pending = readableDatabase.rawQuery(
            "SELECT count(*) FROM purchases WHERE revision > acknowledged AND amount IS NOT NULL", null,
        ).use { if (it.moveToFirst()) it.getLong(0) else 0L }
        return "$pending queued · " + preferences.getString("sync_status", "Sync has not run")
    }

    private fun <T> transaction(run: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val result = run(db)
            db.setTransactionSuccessful()
            return result
        } finally {
            db.endTransaction()
        }
    }

    private fun SQLiteDatabase.hasCategory(month: String, category: String): Boolean = rawQuery(
        "SELECT 1 FROM categories WHERE month = ? AND name = ? AND (fixed = 0 OR budget_limit > 0)",
        arrayOf(month, category),
    ).use { it.moveToFirst() }

    private fun SQLiteDatabase.loadActive(id: String): Purchase =
        rawQuery("SELECT * FROM purchases WHERE id = ? AND deleted = 0", arrayOf(id)).use {
            require(it.moveToFirst()) { "Purchase is unavailable." }
            it.purchase()
        }

    private fun SQLiteDatabase.refunded(id: String): Long = rawQuery(
        "SELECT COALESCE(SUM(-amount), 0) FROM purchases WHERE original_id = ? AND deleted = 0", arrayOf(id),
    ).use { it.moveToFirst(); it.getLong(0) }

    private fun Cursor.purchase() = Purchase(
        text("id")!!, text("merchant"), getColumnIndexOrThrow("amount").let { if (isNull(it)) null else getLong(it) },
        text("category"), Instant.ofEpochMilli(number("occurred_at")), number("revision") > number("acknowledged"),
        number("confirmed") != 0L,
    )

    private fun Cursor.number(name: String): Long = getLong(getColumnIndexOrThrow(name))

    private fun Cursor.text(name: String): String? = getString(getColumnIndexOrThrow(name))

    private fun <T> Cursor.rows(read: Cursor.() -> T): List<T> = use {
        buildList { while (moveToNext()) add(read()) }
    }

    private fun Long.checkInsert() = check(this != -1L) { "Could not save budget." }

    private fun values(vararg entries: Pair<String, Any?>) = ContentValues(entries.size).apply {
        for ((key, value) in entries) {
            when (value) {
                null -> putNull(key)
                is String -> put(key, value)
                is Long -> put(key, value)
                is Boolean -> put(key, value)
                else -> error("Unsupported database value")
            }
        }
    }

    private companion object {
        val sourceLock = Any()
    }
}
