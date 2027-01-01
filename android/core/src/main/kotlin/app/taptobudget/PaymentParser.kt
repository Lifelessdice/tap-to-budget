package app.taptobudget

private val digits = Regex("[0-9]+")
private val currencyPrefix = Regex("^SEK[ \\u00a0\\u202f]+", RegexOption.IGNORE_CASE)
private val currencySuffix = Regex("[ \\u00a0\\u202f]*(?:SEK|kr)$", RegexOption.IGNORE_CASE)
private val groupedInteger = Regex("[0-9]{1,3}([ ,.])[0-9]{3}(?:\\1[0-9]{3})*")

/** For a field already known to be in SEK. A single grouping mark followed by three digits is ambiguous. */
fun parseSekAmount(text: String): Long? {
    val normalized = text.trim().replace('\u00a0', ' ').replace('\u202f', ' ')
    val amount = normalized.replace(currencyPrefix, "").replace(currencySuffix, "")
    if (amount.isEmpty() || amount.length > 24) return null
    val mark = maxOf(amount.lastIndexOf(','), amount.lastIndexOf('.'))
    val hasDecimal = mark >= 0 && amount.length - mark - 1 in 1..2
    val whole = if (hasDecimal) amount.substring(0, mark) else amount
    val fraction = if (hasDecimal) amount.substring(mark + 1) else ""
    if (hasDecimal && !digits.matches(fraction)) return null
    if (!digits.matches(whole)) {
        val grouping = groupedInteger.matchEntire(whole) ?: return null
        val separator = grouping.groupValues[1]
        if (hasDecimal && separator.single() == amount[mark]) return null
        if (!hasDecimal && separator != " " && whole.count { it == separator.single() } == 1) return null
    }
    val units = whole.filter(Char::isDigit).toLongOrNull() ?: return null
    if (units > MAX_MINOR / 100) return null
    return (units * 100 + fraction.padEnd(2, '0').toInt()).takeIf { it <= MAX_MINOR }
}

data class ParsedPurchase(val merchant: String?, val amountMinor: Long?)

private val purchaseTitle = Regex(
    "^(?:kortköp|kortbetalning|betalat|köp genomfört|card purchase|card payment|payment made|paid)(?:[ :–-]+(.*))?$",
    RegexOption.IGNORE_CASE,
)
private val refundWords = Regex(
    "(?<![\\p{L}\\p{N}])(?:refund(?:ed)?|reversal|return|återbetalning|återköp|återbetalat|makulerat)(?![\\p{L}\\p{N}])",
    RegexOption.IGNORE_CASE,
)
private val currencyAmount = Regex(
    "(?<![\\p{L}\\p{N}.,+−-])(?:SEK[ \\u00a0\\u202f]+[0-9][0-9., \\u00a0\\u202f]*[0-9]|" +
        "SEK[ \\u00a0\\u202f]+[0-9]|[0-9](?:[0-9., \\u00a0\\u202f]*[0-9])?[ \\u00a0\\u202f]*(?:kr|SEK))(?![\\p{L}\\p{N}.,])",
    RegexOption.IGNORE_CASE,
)
private val merchantLead = Regex("^(?:hos|at|to|till)\\s+", RegexOption.IGNORE_CASE)
private val merchantEnd = Regex("\\s+(?:med\\s+kort|using\\s+card|with\\s+card|kort\\s+som)\\b.*$", RegexOption.IGNORE_CASE)
private val amountLabel = Regex("^(?:belopp|amount|total)\\s*:\\s*", RegexOption.IGNORE_CASE)

/** Only consider recognisable payment titles. Unsupported or ambiguous amounts stay pending. */
fun parsePurchaseNotification(title: String, body: String): ParsedPurchase? {
    if (title.length > 240 || body.length > 2_000 || refundWords.containsMatchIn("$title\n$body")) return null
    val titleMatch = purchaseTitle.matchEntire(title.trim()) ?: return null
    val titleDetail = titleMatch.groupValues[1]
    val amountMatches = currencyAmount.findAll("$titleDetail\n$body").toList()
    val amountField = (listOf(titleDetail) + body.lines()).any { line ->
        currencyAmount.matches(line.trim().replace(amountLabel, ""))
    }
    val amount = if (amountField) amountMatches.singleOrNull()?.value?.let(::parseSekAmount)?.takeIf { it > 0 } else null
    val detailLines = listOf(titleDetail) + body.lines().filter { merchantLead.containsMatchIn(it.trim()) }
    val merchantCandidates = detailLines.mapNotNull(::readMerchant).distinctBy(::merchantKey)
    return ParsedPurchase(merchantCandidates.singleOrNull(), amount)
}

private val unsafeMerchant = Regex(
    """(?i)(?:\d{4}|@|://|[•*]{2}|(?:^|[^\p{L}])(?:kod|code|otp|pin|password|lösenord|verifiering|bankid|konto|account|saldo|balance|kort|card|offers?|erbjudande|cashback|rewards?|rabatt|save|discount|available|verification|bonus|points|poäng|gift|presentkort|refund|declined|nekad|failed|misslyckades)(?:$|[^\p{L}]))""",
)

/** The two bare field layouts are accepted only from an explicitly selected Wallet package. */
fun parseWalletNotification(title: String, body: String): ParsedPurchase? {
    if (title.length > 160 || body.length > 2000 || refundWords.containsMatchIn("$title\n$body")) return null
    parsePurchaseNotification(title, body)?.let { return it }
    val fields = listOf(title.trim(), body.trim())
    if (fields.any { it.isEmpty() || it.any(Char::isISOControl) }) return null
    val amountIndex = fields.indices.singleOrNull { currencyAmount.matches(fields[it]) } ?: return null
    val amount = parseSekAmount(fields[amountIndex])?.takeIf { it > 0 } ?: return null
    val name = fields[1 - amountIndex]
    if (name.length > 64 || currencyAmount.containsMatchIn(name) || unsafeMerchant.containsMatchIn(name)) return null
    if (!Regex("""[\p{L}\p{M}0-9 &'’.-]+""").matches(name)) return null
    return ParsedPurchase(readMerchant(name) ?: return null, amount)
}

private fun readMerchant(part: String): String? {
    val name = currencyAmount.replace(part, "").trim(' ', '\t', ':', '-', '–')
        .replace(merchantLead, "").replace(merchantEnd, "").trim(' ', '\t', ':', '-', '–')
    return name.takeIf { it.none(Char::isISOControl) && !unsafeMerchant.containsMatchIn(it) && merchantKey(it) != null }
}
