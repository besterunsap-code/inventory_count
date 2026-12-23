package ir.pakchoob.inventory.util

import ir.pakchoob.inventory.data.MasterItemEntity
import ir.pakchoob.inventory.data.MaterialVariantKey
import ir.pakchoob.inventory.data.SecurityConfig
import ir.pakchoob.inventory.data.SessionStockEntity
import java.util.Locale

data class CountableItem(
    val uniqueKey: String,
    val companyCode: String,
    val sapMaterialCode: String,
    val sapNormalizedCode: String,
    val legacyCode: String,
    val description: String,
    val valuationType: String,
    val batchNo: String,
    val uom: String,
    val warehouseCode: String,
    val defaultBinLocation: String,
    val legacyConflict: Boolean,
    val locationMissing: Boolean,
    val inCurrentSession: Boolean,
    val expectedQtyBlind: Double? // NEVER displayed in UI; used ONLY for blind anomaly ratio check & export
) {
    fun variantKey(): MaterialVariantKey = MaterialVariantKey(sapMaterialCode, valuationType, batchNo).normalized()
}

enum class QtyCheckLevel {
    OK,
    WARN_ABNORMAL,
    ERROR_TOO_LARGE
}

data class QtyAnomalyResult(
    val level: QtyCheckLevel,
    val message: String = ""
)

object InventoryEngine {

    const val MAX_ALLOWED_QTY = 1_000_000_000.0
    const val HARD_WARN_QTY = 100_000.0

    fun normalizeForSearch(input: String): String {
        val digitsNormalized = XlsxHelper.normalizePersianDigits(input.trim())
        val sb = StringBuilder(digitsNormalized.length)
        for (ch in digitsNormalized) {
            when (ch) {
                'ي', 'ى' -> sb.append('ی')
                'ك' -> sb.append('ک')
                'ة' -> sb.append('ه')
                '\u200c' -> sb.append(' ')
                else -> sb.append(ch.lowercaseChar())
            }
        }
        return sb.toString()
    }

    fun compactCode(input: String): String {
        return normalizeForSearch(input).replace(Regex("[\\s\\-_./]"), "")
    }

    /**
     * Merges Master Items and Session Stocks so that ALL SAP Split Valuation (NEW, BROKEN, ...)
     * and Batch variants from Session Stock appear as distinct countable items during inventory count,
     * even if Master Items only listed the base SAP material code once!
     */
    fun buildCountableItems(
        masterItems: List<MasterItemEntity>,
        sessionStocks: List<SessionStockEntity>
    ): List<CountableItem> {
        val masterByVariant = masterItems.associateBy { it.variantKey() }
        val masterBySap = masterItems.groupBy { it.sapMaterialCode }
        val stockByVariant = sessionStocks.associateBy { it.variantKey() }

        // Track SAP codes that have explicit valuation/batch rows in sessionStocks
        val sapsWithSplitSessionVariants = sessionStocks
            .filter { it.valuationType.isNotBlank() || it.batchNo.isNotBlank() }
            .map { it.sapMaterialCode }
            .toSet()

        val result = linkedMapOf<MaterialVariantKey, CountableItem>()

        // 1. Add every Session Stock row first (preserving Valuation & Batch, inheriting description & legacyCode from Master!)
        for (st in sessionStocks) {
            val vk = st.variantKey()
            val exactMaster = masterByVariant[vk]
            val fallbackMaster = exactMaster ?: masterBySap[st.sapMaterialCode]?.firstOrNull()
            val sapNorm = fallbackMaster?.sapNormalizedCode?.ifBlank { AppPrefs.stripLeadingZeros(st.sapMaterialCode) }
                ?: AppPrefs.stripLeadingZeros(st.sapMaterialCode)
            val effectiveLegacy = st.legacyCode.ifBlank { fallbackMaster?.legacyCode.orEmpty() }
            val effectiveDesc = fallbackMaster?.description.orEmpty().ifBlank { "کالای سند انبارگردانی ($sapNorm)" }
            val effectiveUom = st.uom.ifBlank { fallbackMaster?.uom.orEmpty() }.ifBlank { "EA" }
            val effectiveWh = st.warehouseCode.ifBlank { fallbackMaster?.warehouseCode.orEmpty() }
            val effectiveBin = st.binLocation.ifBlank { fallbackMaster?.defaultBinLocation.orEmpty() }

            result[vk] = CountableItem(
                uniqueKey = "${st.companyCode}|${vk.sapMaterialCode}|${vk.valuationType}|${vk.batchNo}",
                companyCode = st.companyCode,
                sapMaterialCode = st.sapMaterialCode,
                sapNormalizedCode = sapNorm,
                legacyCode = effectiveLegacy,
                description = effectiveDesc,
                valuationType = vk.valuationType,
                batchNo = vk.batchNo,
                uom = effectiveUom,
                warehouseCode = effectiveWh,
                defaultBinLocation = effectiveBin,
                legacyConflict = fallbackMaster?.legacyConflict == true,
                locationMissing = st.locationMissing || (fallbackMaster?.locationMissing == true && st.binLocation.isBlank()),
                inCurrentSession = true,
                expectedQtyBlind = st.expectedQty
            )
        }

        // 2. Add remaining Master Items (skip blank-valuation base master if Session Stock already provided explicit split valuations for that SAP code)
        for (m in masterItems) {
            val vk = m.variantKey()
            if (vk in result) continue
            val isBlankBaseShadowedBySplitStock = m.valuationType.isBlank() &&
                m.batchNo.isBlank() &&
                m.sapMaterialCode in sapsWithSplitSessionVariants
            if (isBlankBaseShadowedBySplitStock) continue

            val st = stockByVariant[vk]
            result[vk] = CountableItem(
                uniqueKey = "${m.companyCode}|${vk.sapMaterialCode}|${vk.valuationType}|${vk.batchNo}",
                companyCode = m.companyCode,
                sapMaterialCode = m.sapMaterialCode,
                sapNormalizedCode = m.sapNormalizedCode.ifBlank { AppPrefs.stripLeadingZeros(m.sapMaterialCode) },
                legacyCode = m.legacyCode,
                description = m.description,
                valuationType = vk.valuationType,
                batchNo = vk.batchNo,
                uom = m.uom,
                warehouseCode = m.warehouseCode,
                defaultBinLocation = m.defaultBinLocation,
                legacyConflict = m.legacyConflict,
                locationMissing = m.locationMissing,
                inCurrentSession = st != null,
                expectedQtyBlind = st?.expectedQty
            )
        }

        return result.values.sortedWith(
            compareBy({ it.sapNormalizedCode }, { it.valuationType }, { it.batchNo })
        )
    }

    /**
     * Partial substring search across SAP code (with or without leading zeros),
     * Legacy code (with or without dashes/spaces), Valuation Type, Batch, Description, Warehouse & Bin.
     */
    fun searchCountableItems(
        items: List<CountableItem>,
        rawQuery: String
    ): List<CountableItem> {
        val normQuery = normalizeForSearch(rawQuery)
        if (normQuery.isBlank()) return items
        val compactQ = compactCode(normQuery)
        val strippedQ = AppPrefs.stripLeadingZeros(normQuery)
        val tokens = normQuery.split(Regex("\\s+")).filter { it.isNotBlank() }

        return items.filter { item ->
            val sapLower = normalizeForSearch(item.sapMaterialCode)
            val sapNormLower = normalizeForSearch(item.sapNormalizedCode)
            val sapCompact = compactCode(item.sapMaterialCode)
            val legacyLower = normalizeForSearch(item.legacyCode)
            val legacyCompact = compactCode(item.legacyCode)
            val descLower = normalizeForSearch(item.description)
            val valLower = normalizeForSearch(item.valuationType)
            val batchLower = normalizeForSearch(item.batchNo)
            val whLower = normalizeForSearch(item.warehouseCode)
            val binLower = normalizeForSearch(item.defaultBinLocation)

            val directPartialMatch = sapLower.contains(normQuery) ||
                sapNormLower.contains(normQuery) ||
                (strippedQ.isNotEmpty() && sapNormLower.contains(strippedQ)) ||
                (compactQ.isNotEmpty() && sapCompact.contains(compactQ)) ||
                legacyLower.contains(normQuery) ||
                (compactQ.isNotEmpty() && legacyCompact.contains(compactQ)) ||
                valLower.contains(normQuery) ||
                batchLower.contains(normQuery) ||
                binLower.contains(normQuery) ||
                whLower.contains(normQuery)

            val allTokensMatch = tokens.all { t ->
                val tc = compactCode(t)
                val ts = AppPrefs.stripLeadingZeros(t)
                sapLower.contains(t) || sapNormLower.contains(t) ||
                    (ts.isNotEmpty() && sapNormLower.contains(ts)) ||
                    (tc.isNotEmpty() && sapCompact.contains(tc)) ||
                    legacyLower.contains(t) ||
                    (tc.isNotEmpty() && legacyCompact.contains(tc)) ||
                    descLower.contains(t) || valLower.contains(t) ||
                    batchLower.contains(t) || whLower.contains(t) || binLower.contains(t)
            }
            directPartialMatch || allTokensMatch
        }.sortedWith(
            compareBy<CountableItem>(
                {
                    val sapN = normalizeForSearch(it.sapNormalizedCode)
                    val sapFull = normalizeForSearch(it.sapMaterialCode)
                    val leg = normalizeForSearch(it.legacyCode)
                    val legC = compactCode(it.legacyCode)
                    when {
                        sapN == strippedQ || sapFull == normQuery -> 0
                        leg == normQuery || (compactQ.isNotEmpty() && legC == compactQ) -> 1
                        sapN.startsWith(normQuery) || (strippedQ.isNotEmpty() && sapN.startsWith(strippedQ)) -> 2
                        leg.startsWith(normQuery) || (compactQ.isNotEmpty() && legC.startsWith(compactQ)) -> 3
                        sapFull.contains(normQuery) || sapN.contains(normQuery) -> 4
                        leg.contains(normQuery) || (compactQ.isNotEmpty() && legC.contains(compactQ)) -> 5
                        else -> 6
                    }
                },
                { it.sapNormalizedCode },
                { it.valuationType },
                { it.batchNo }
            )
        )
    }

    /**
     * Prevents the "0 -> 50 / 05" bug when typing quantity!
     * Allows empty input (placeholder 0), clean integers, and decimals like "0.5" or "12.25".
     */
    fun sanitizeQtyInput(previous: String, rawNew: String): String? {
        val clean = XlsxHelper.normalizePersianDigits(rawNew).replace(" ", "")
        if (clean.isEmpty()) return ""
        if (clean == ".") return "0."
        if (!clean.matches(Regex("^\\d*\\.?\\d*$"))) return null

        // If user had "0" and typed a digit (e.g. "05" or "50" where cursor was before 0? We handle "05" -> "5"!)
        if (clean.length > 1 && clean.startsWith("0") && clean[1] != '.') {
            val trimmed = clean.trimStart('0')
            return if (trimmed.isEmpty()) "0" else trimmed
        }
        // Cap length to avoid Double overflow
        if (clean.length > 15) return previous
        return clean
    }

    /**
     * Blind Abnormal Quantity Guard:
     * - Blocks astronomically invalid numbers (> 1,000,000,000)
     * - Warns when qty >= admin threshold (default 1000) OR qty >= 100,000
     * - Warns blindly when qty is >= 5x expectedQty AND diff >= 50 (WITHOUT ever revealing expectedQty!)
     */
    fun evaluateQuantityAnomaly(
        qty: Double,
        adminThreshold: Double,
        expectedQtyBlind: Double?
    ): QtyAnomalyResult {
        if (qty.isNaN() || qty.isInfinite() || qty < 0.0) {
            return QtyAnomalyResult(QtyCheckLevel.ERROR_TOO_LARGE, "عدد واردشده نامعتبر است.")
        }
        if (qty > MAX_ALLOWED_QTY) {
            return QtyAnomalyResult(
                QtyCheckLevel.ERROR_TOO_LARGE,
                "عدد واردشده بیش از حد مجاز است (حداکثر ۱ میلیارد). لطفاً عدد را اصلاح کنید."
            )
        }
        val effectiveThreshold = adminThreshold.coerceAtLeast(1.0)
        if (qty >= effectiveThreshold || qty >= HARD_WARN_QTY) {
            return QtyAnomalyResult(
                QtyCheckLevel.WARN_ABNORMAL,
                "عدد واردشده خیلی بزرگ به نظر می‌رسد (بیش از سقف هشدار ${formatQty(effectiveThreshold)}). آیا مطمئن هستید اشتباه تایپی رخ نداده؟"
            )
        }
        if (expectedQtyBlind != null && expectedQtyBlind > 0.0 && qty >= expectedQtyBlind * 5.0 && (qty - expectedQtyBlind) >= 50.0) {
            return QtyAnomalyResult(
                QtyCheckLevel.WARN_ABNORMAL,
                "تعداد واردشده نسبت به محدوده معمول این کالا غیرعادی به نظر می‌رسد. لطفاً یک بار دیگر شمارش را چک کنید."
            )
        }
        return QtyAnomalyResult(QtyCheckLevel.OK)
    }

    /**
     * Verifies the per-row deletion PIN (default: 125, supports Persian digits ۱۲۵).
     * Never cached — callers must ask for PIN before EVERY single deletion.
     */
    fun verifyDeleteRowPin(rawPin: String): Boolean {
        val norm = XlsxHelper.normalizePersianDigits(rawPin.trim())
        if (norm.isEmpty()) return false
        return AppPrefs.sha256(norm) == SecurityConfig.DELETE_ROW_PIN_SHA256
    }

    fun formatQty(value: Double): String {
        return if (value % 1.0 == 0.0 && value < 1e15) {
            value.toLong().toString()
        } else {
            String.format(Locale.US, "%.3f", value).trimEnd('0').trimEnd('.')
        }
    }
}
