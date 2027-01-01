package app.taptobudget

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.security.KeyStore
import java.time.Instant
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection

class SyncClient(context: Context) {
    private val app = context.applicationContext
    private val preferences = app.getSharedPreferences("local_settings", Context.MODE_PRIVATE)

    fun pair(origin: String, token: String) = synchronized(syncLock) {
        val address = parseOrigin(origin)
        val previous = preferences.getString("sync_origin", null)
        require(previous == null || previous == address.toString()) { "Enter the HTTPS address of the paired host." }
        require(token.length in 1..512 && token.all { it.code in 33..126 }) { "Enter the pairing token." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, pairingKey())
        val saved = preferences.edit().putString("sync_origin", address.toString())
            .putString("sync_token", encode(cipher.doFinal(token.toByteArray())))
            .putString("sync_token_iv", encode(cipher.iv))
            .putBoolean("sync_pairing_required", false)
            .remove("sync_retry_at").remove("sync_failures")
            .putString("sync_status", "Ready to sync")
            .commit()
        check(saved) { "Could not save pairing settings." }
        AutoSync(app).schedule()
    }

    fun sync(): String = synchronized(syncLock) { exchange { false } }

    internal fun syncAutomatically(cancelled: () -> Boolean): Boolean = synchronized(syncLock) {
        if (cancelled()) return false
        exchange(cancelled)
        !cancelled() && preferences.getLong("sync_retry_at", 0) > System.currentTimeMillis()
    }

    private fun exchange(cancelled: () -> Boolean): String {
        val origin = preferences.getString("sync_origin", null) ?: return "Enter the private HTTPS address and pairing token."
        if (preferences.getBoolean("sync_pairing_required", false)) return "Enter a new pairing token."
        val retryAt = preferences.getLong("sync_retry_at", 0)
        if (System.currentTimeMillis() < retryAt) return "Temporary failure. Retry after ${Instant.ofEpochMilli(retryAt)}."
        val token = try {
            readToken()
        } catch (_: Exception) {
            return requirePairing()
        }
        if (token == null) return requirePairing()
        return BudgetStore(app).use { store ->
            try {
                repeat(MAX_BATCHES) {
                    val batch = store.pendingSync()
                    if (cancelled()) return "Automatic sync stopped."
                    val response = request(parseOrigin(origin), token, batch)
                    val sent = batch.associate { it.purchase.id to it.revision }
                    val result = decode(response, sent)
                    store.finishSync(result.acknowledgements, result.confirmations, result.suggestions, result.seed)
                    if (batch.size < BATCH_SIZE || result.acknowledgements.size < batch.size) {
                        return success(result.acknowledgements.size < batch.size)
                    }
                }
                success(partial = true)
            } catch (error: SyncHttpError) {
                when {
                    error.status == 401 -> requirePairing()
                    error.status == 408 || error.status == 429 || error.status in 500..599 -> backOff()
                    else -> saveStatus("Private host returned HTTP ${error.status}. Purchases remain queued.")
                }
            } catch (_: IOException) {
                backOff()
            } catch (_: Exception) {
                saveStatus("Sync response could not be applied. Purchases remain queued.")
            }
        }
    }

    private fun request(origin: URI, token: String, batch: List<SyncEntry>): JSONObject {
        // Use the app's normal routing so the paired host remains reachable through its private VPN.
        val connection = origin.resolve("/v1/sync").toURL().openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 8_000
            connection.readTimeout = 12_000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Content-Type", "application/json")
            val items = JSONArray()
            for (entry in batch) {
                val item = entry.purchase
                items.put(JSONObject().apply {
                    put("id", item.id)
                    put("revision", entry.revision)
                    put("merchant", item.merchant ?: JSONObject.NULL)
                    put("amountMinor", item.amountMinor)
                    put("currency", "SEK")
                    put("occurredAt", item.occurredAt.toString())
                    put("category", item.category ?: JSONObject.NULL)
                    put("source", entry.source)
                    put("deleted", entry.deleted)
                    put("wasUnknown", entry.wasUnknown)
                })
            }
            val body = JSONObject().put("transactions", items).toString().toByteArray()
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            val status = connection.responseCode
            if (status != 200) throw SyncHttpError(status)
            return connection.inputStream.use { input ->
                val bytes = ByteArray(MAX_RESPONSE + 1)
                var length = 0
                while (length < bytes.size) {
                    val size = input.read(bytes, length, bytes.size - length)
                    if (size < 0) break
                    length += size
                }
                require(length <= MAX_RESPONSE)
                JSONObject(String(bytes, 0, length, Charsets.UTF_8))
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun decode(response: JSONObject, sent: Map<String, Long>): SyncResult {
        val acks = response.getJSONArray("acknowledged")
        val matched = mutableMapOf<String, Long>()
        for (index in 0 until acks.length()) {
            val ack = acks.getJSONObject(index)
            val id = ack.getString("id")
            val revision = when (val value = ack.get("revision")) {
                is Int -> value.toLong()
                is Long -> value
                else -> continue
            }
            if (sent[id] == revision) matched[id] = revision
        }
        val confirmed = response.getJSONArray("confirmedIds")
        val ids = (0 until confirmed.length()).map { confirmed.getString(it) }.toSet()
        val suggestions = response.getJSONArray("suggestions")
        val rules = (0 until suggestions.length()).mapNotNull { index ->
            val suggestion = suggestions.getJSONObject(index)
            val key = merchantKey(suggestion.getString("merchant")) ?: return@mapNotNull null
            val category = suggestion.getString("category")
            if (!categoryAllowed(category) || category == "fixed") return@mapNotNull null
            MerchantRule(key, category)
        }.groupBy { it.merchantKey }.values.mapNotNull { it.distinct().singleOrNull() }.toSet()
        val seed = response.optJSONObject("budget")?.let { plan ->
            val limits = plan.getJSONObject("limits")
            BudgetSeed(java.time.YearMonth.parse(plan.getString("month")), plan.getLong("allowanceMinor"),
                limits.keys().asSequence().associateWith { limits.getLong(it) })
        }
        return SyncResult(matched, ids, rules, seed)
    }

    private fun readToken(): String? {
        val encrypted = preferences.getString("sync_token", null) ?: return null
        val iv = preferences.getString("sync_token_iv", null) ?: return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, pairingKey(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        return String(cipher.doFinal(Base64.decode(encrypted, Base64.NO_WRAP)), Charsets.UTF_8)
    }

    private fun pairingKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = keyStore.getKey(TOKEN_KEY, null) as? SecretKey
        return key ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(TOKEN_KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
            generateKey()
        }
    }

    private fun requirePairing(): String {
        val message = "Enter a new pairing token."
        preferences.edit().putBoolean("sync_pairing_required", true).remove("sync_token").remove("sync_token_iv")
            .putString("sync_status", message).commit()
        AutoSync(app).cancelIfIneligible()
        return message
    }

    private fun success(partial: Boolean): String {
        val message = if (partial) "Some purchases are still queued." else "Sync completed."
        preferences.edit().remove("sync_failures").remove("sync_retry_at")
            .putString("sync_status", message).commit()
        return message
    }

    private fun backOff(): String {
        val failures = preferences.getInt("sync_failures", 0).coerceIn(0, 6)
        val delay = 10_000L shl failures
        val retryAt = System.currentTimeMillis() + delay
        val message = "Temporary failure. Try again in ${delay / 1000} seconds."
        preferences.edit().putInt("sync_failures", failures + 1).putLong("sync_retry_at", retryAt)
            .putString("sync_status", message).commit()
        return message
    }

    private fun saveStatus(message: String): String {
        preferences.edit().putString("sync_status", message).apply()
        return message
    }

    private data class SyncResult(
        val acknowledgements: Map<String, Long>,
        val confirmations: Set<String>,
        val suggestions: Set<MerchantRule>,
        val seed: BudgetSeed?,
    )

    private class SyncHttpError(val status: Int) : IOException()

    private companion object {
        val syncLock = Any()
        const val BATCH_SIZE = 100
        const val MAX_BATCHES = 5
        const val MAX_RESPONSE = 512 * 1024
        const val TOKEN_KEY = "tap-to-budget-sync-token"

        fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

        fun parseOrigin(value: String): URI {
            val address = try {
                URI(value.trim()).parseServerAuthority()
            } catch (_: Exception) {
                throw IllegalArgumentException("Enter a private HTTPS address.")
            }
            require(address.scheme.equals("https", ignoreCase = true) && address.host != null &&
                address.userInfo == null && address.rawPath in setOf("", "/") && address.query == null &&
                address.fragment == null && (address.port == -1 || address.port in 1..65535)) {
                "Enter a private HTTPS address without a path or credentials."
            }
            return URI("https", null, address.host.lowercase(java.util.Locale.ROOT), address.port, null, null, null)
        }
    }
}
