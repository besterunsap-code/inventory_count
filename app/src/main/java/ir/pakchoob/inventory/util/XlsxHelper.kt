package ir.pakchoob.inventory.util

import ir.pakchoob.inventory.data.AllowedLocationEntity
import ir.pakchoob.inventory.data.CountLogEntity
import ir.pakchoob.inventory.data.InventoryDao
import ir.pakchoob.inventory.data.ItemConditions
import ir.pakchoob.inventory.data.MasterItemEntity
import ir.pakchoob.inventory.data.MaterialVariantKey
import ir.pakchoob.inventory.data.SessionStockEntity
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.math.BigDecimal
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class MasterImportSummary(
    val totalRowsRead: Int,
    val importedItems: List<MasterItemEntity>,
    val importedLocations: List<AllowedLocationEntity>,
    val detectedCompanies: Set<String>,
    val legacyConflictCount: Int,
    val missingLocationCount: Int,
    val warningMessage: String = ""
)

data class SessionStockImportSummary(
    val totalRowsRead: Int,
    val importedStocks: List<SessionStockEntity>,
    val alsoExtractedMasters: List<MasterItemEntity>,
    val detectedCompanies: Set<String>,
    val detectedSessions: Set<Pair<String, String>>,
    val missingInMasterCount: Int,
    val missingLocationCount: Int,
    val warningMessage: String = ""
)

data class LocationImportSummary(
    val totalRowsRead: Int,
    val importedLocations: List<AllowedLocationEntity>,
    val detectedCompanies: Set<String>,
    val warningMessage: String = ""
)

data class MergedDeviceLog(
    val companyCode: String,
    val sessionNo: String,
    val sessionDate: String,
    val deviceMac: String,
    val deviceUid: String,
    val operatorUsername: String,
    val operatorName: String,
    val sapMaterialCode: String,
    val legacyCode: String,
    val description: String,
    val valuationType: String,
    val batchNo: String,
    val uom: String,
    val originalWarehouse: String,
    val originalLocation: String,
    val updatedWarehouse: String,
    val updatedLocation: String,
    val locationChanged: Boolean,
    val countedQty: Double?,
    val countRoundNo: Int,
    val isManualItem: Boolean,
    val conditionStatus: String,
    val note: String,
    val matchSource: String,
    val legacyConflictFlag: Boolean,
    val countedAt: String
) {
    fun variantKey(): MaterialVariantKey = MaterialVariantKey(sapMaterialCode, valuationType, batchNo).normalized()
    fun dedupSignature(): String = listOf(
        companyCode.uppercase(Locale.US),
        sessionNo,
        sapMaterialCode,
        valuationType.uppercase(Locale.US),
        batchNo.uppercase(Locale.US),
        deviceUid.uppercase(Locale.US),
        countedAt,
        countedQty?.toString() ?: "NULL",
        updatedLocation.uppercase(Locale.US)
    ).joinToString("|")
}

data class MultiDeviceMergeResult(
    val filesProcessed: Int,
    val includedLocalLogs: Int,
    val externalRowsImported: Int,
    val duplicateRowsSkipped: Int,
    val mismatchedSessionSkipped: Int,
    val distinctDevices: Set<String>,
    val mergedLogs: List<MergedDeviceLog>
)

object XlsxHelper {

    private fun readZipEntries(input: InputStream): Map<String, ByteArray> {
        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    entries[entry.name.replace("\\", "/")] = zis.readBytes()
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return entries
    }

    private fun findEntry(entries: Map<String, ByteArray>, path: String): ByteArray? {
        val clean = path.trimStart('/')
        return entries[clean] ?: entries.entries.firstOrNull { it.key.equals(clean, ignoreCase = true) }?.value
    }

    fun isLocationAllowed(
        companyCode: String,
        warehouseCode: String,
        binLocation: String,
        allowedList: List<AllowedLocationEntity>
    ): Boolean {
        val bin = binLocation.trim()
        if (bin.isBlank()) return false
        val wh = warehouseCode.trim()
        val compAllowed = allowedList.filter { it.companyCode.equals(companyCode, ignoreCase = true) && it.isActive }
        return if (wh.isNotBlank()) {
            compAllowed.any {
                it.warehouseCode.equals(wh, ignoreCase = true) &&
                    it.locationCode.equals(bin, ignoreCase = true)
            }
        } else {
            compAllowed.any { it.locationCode.equals(bin, ignoreCase = true) }
        }
    }

    suspend fun refreshFlagsForCompany(dao: InventoryDao, companyCode: String) {
        val allowed = dao.getLocationsOnce(companyCode)
        val items = dao.getMasterItemsOnce(companyCode)
        if (items.isNotEmpty()) {
            val conflictLegacies = items
                .filter { it.legacyCode.isNotBlank() }
                .groupBy { it.legacyCode.uppercase(Locale.US) }
                .filterValues { group -> group.map { it.sapMaterialCode }.distinct().size > 1 }
                .keys

            val updated = items.map { item ->
                val conflict = item.legacyCode.isNotBlank() &&
                    item.legacyCode.uppercase(Locale.US) in conflictLegacies
                val missingLoc = item.defaultBinLocation.isNotBlank() &&
                    !isLocationAllowed(companyCode, item.warehouseCode, item.defaultBinLocation, allowed)
                item.copy(legacyConflict = conflict, locationMissing = missingLoc)
            }
            dao.upsertMasterItems(updated)
        }
    }

    // 1) Import Master Items (with optional valuation_type & batch_no)
    fun parseMasterWorkbook(
        input: InputStream,
        defaultCompanyCode: String,
        existingAllowedLocations: List<AllowedLocationEntity>
    ): MasterImportSummary {
        val entries = readZipEntries(input)
        if (entries.isEmpty()) {
            return MasterImportSummary(0, emptyList(), emptyList(), emptySet(), 0, 0, "فایل اکسل خالی یا نامعتبر است (فرمت باید .xlsx باشد).")
        }

        val sharedStrings = findEntry(entries, "xl/sharedStrings.xml")?.let { parseSharedStrings(it) } ?: emptyList()
        val sheetPaths = resolveSheetPaths(entries)

        val masterSheet = sheetPaths.entries.firstOrNull {
            it.key.equals("Master_Items", ignoreCase = true) ||
                it.key.contains("master", ignoreCase = true) ||
                it.key.contains("item", ignoreCase = true) ||
                it.key.contains("کالا")
        } ?: sheetPaths.entries.firstOrNull()

        val locSheet = sheetPaths.entries.firstOrNull {
            it.key.equals("Allowed_Locations", ignoreCase = true) ||
                it.key.contains("location", ignoreCase = true) ||
                it.key.contains("bin", ignoreCase = true) ||
                it.key.contains("محل")
        }

        val companies = mutableSetOf<String>()
        val extraLocations = mutableListOf<AllowedLocationEntity>()

        if (locSheet != null) {
            findEntry(entries, locSheet.value)?.let { xml ->
                val rows = parseSheetRows(xml, sharedStrings)
                if (rows.size >= 2) {
                    val hm = buildHeaderMap(rows[0])
                    val iComp = findCol(hm, listOf("company_code", "company", "شرکت", "کد شرکت"))
                    val iWh = findCol(hm, listOf("warehouse_code", "warehouse", "wh", "کد انبار", "انبار", "zone", "سالن"))
                    val iLoc = findCol(hm, listOf("location_code", "bin", "location", "محل قرارگیری", "محل قرار گیری", "کد محل"))
                    for (r in 1 until rows.size) {
                        val row = rows[r]
                        val loc = cleanCode(row.getOrNull(iLoc), 40)
                        if (loc.isBlank()) continue
                        val comp = cleanCode(row.getOrNull(iComp), 20).ifBlank { defaultCompanyCode }.uppercase(Locale.US)
                        val wh = cleanCode(row.getOrNull(iWh), 20).ifBlank { "WH01" }.uppercase(Locale.US)
                        companies.add(comp)
                        extraLocations.add(AllowedLocationEntity(companyCode = comp, warehouseCode = wh, locationCode = loc, isActive = true))
                    }
                }
            }
        }

        val combinedAllowed = existingAllowedLocations + extraLocations
        val rawItems = mutableListOf<MasterItemEntity>()
        var totalRowsRead = 0

        if (masterSheet != null) {
            findEntry(entries, masterSheet.value)?.let { xml ->
                val rows = parseSheetRows(xml, sharedStrings)
                if (rows.size >= 2) {
                    val hm = buildHeaderMap(rows[0])
                    val iComp = findCol(hm, listOf("company_code", "company", "شرکت", "کد شرکت"))
                    val iSap = findCol(hm, listOf("sap_material_code", "sap_code", "material", "sap", "کد کالا sap", "کد کالا", "کد sap"))
                    val iLegacy = findCol(hm, listOf("legacy_code", "old_code", "legacy", "کد قدیم"))
                    val iDesc = findCol(hm, listOf("description", "desc", "material_desc", "شرح کالا", "شرح"))
                    val iVal = findCol(hm, listOf("valuation_type", "valuation type", "val. type", "val type", "val_type", "valtype", "valuation", "split_valuation", "bwtar", "نوع ارزیابی", "وضعیت ارزیابی", "ارزیابی", "ولیویشن", "ولویشن"))
                    val iBatch = findCol(hm, listOf("batch_no", "batch", "lot", "charg", "شماره بچ", "بچ"))
                    val iUom = findCol(hm, listOf("uom", "unit", "واحد اندازه گیری", "واحد اندازه‌گیری", "واحد"))
                    val iWh = findCol(hm, listOf("warehouse_code", "warehouse", "wh", "کد انبار", "انبار"))
                    val iBin = findCol(hm, listOf("default_bin_location", "bin_location", "location_code", "bin", "location", "محل قرارگیری", "محل قرار گیری", "قفسه"))

                    if (iSap < 0) {
                        return MasterImportSummary(
                            0, emptyList(), extraLocations, companies, 0, 0,
                            "ستون کد کالا SAP (sap_material_code) در ردیف اول فایل پیدا نشد."
                        )
                    }

                    for (r in 1 until rows.size) {
                        val row = rows[r]
                        if (row.all { it.isBlank() }) continue
                        totalRowsRead++
                        val sap = cleanCode(row.getOrNull(iSap), 40)
                        if (sap.isBlank()) continue
                        val comp = cleanCode(row.getOrNull(iComp), 20).ifBlank { defaultCompanyCode }.uppercase(Locale.US)
                        val legacy = cleanCode(row.getOrNull(iLegacy), 40)
                        val desc = row.getOrNull(iDesc)?.trim().orEmpty().take(100)
                        val valType = cleanCode(row.getOrNull(iVal), 30).uppercase(Locale.US)
                        val batch = cleanCode(row.getOrNull(iBatch), 30).uppercase(Locale.US)
                        val uom = row.getOrNull(iUom)?.trim().orEmpty().ifBlank { "EA" }.take(20)
                        val wh = cleanCode(row.getOrNull(iWh), 20).uppercase(Locale.US)
                        val bin = cleanCode(row.getOrNull(iBin), 40)
                        val locMissing = bin.isNotBlank() && !isLocationAllowed(comp, wh, bin, combinedAllowed)

                        companies.add(comp)
                        rawItems.add(
                            MasterItemEntity(
                                companyCode = comp,
                                sapMaterialCode = sap,
                                sapNormalizedCode = AppPrefs.stripLeadingZeros(sap),
                                legacyCode = legacy,
                                description = desc,
                                valuationType = valType,
                                batchNo = batch,
                                uom = uom,
                                warehouseCode = wh,
                                defaultBinLocation = bin,
                                legacyConflict = false,
                                locationMissing = locMissing
                            )
                        )
                    }
                }
            }
        }

        val conflictKeys = rawItems
            .filter { it.legacyCode.isNotBlank() }
            .groupBy { it.companyCode to it.legacyCode.uppercase(Locale.US) }
            .filterValues { grp -> grp.map { it.sapMaterialCode }.distinct().size > 1 }
            .keys

        val finalItems = rawItems.map { item ->
            val hasConflict = item.legacyCode.isNotBlank() &&
                (item.companyCode to item.legacyCode.uppercase(Locale.US)) in conflictKeys
            item.copy(legacyConflict = hasConflict)
        }

        return MasterImportSummary(
            totalRowsRead = totalRowsRead,
            importedItems = finalItems,
            importedLocations = extraLocations,
            detectedCompanies = companies,
            legacyConflictCount = finalItems.count { it.legacyConflict },
            missingLocationCount = finalItems.count { it.locationMissing },
            warningMessage = if (finalItems.isEmpty()) "هیچ ردیف کالای معتبری در فایل یافت نشد." else ""
        )
    }

    // 2) Import Session Stock (Blind SAP Stock per Session + Valuation/Batch)
    fun parseSessionStockWorkbook(
        input: InputStream,
        defaultCompanyCode: String,
        defaultSessionNo: String,
        existingMasters: List<MasterItemEntity>,
        existingAllowedLocations: List<AllowedLocationEntity>
    ): SessionStockImportSummary {
        val entries = readZipEntries(input)
        if (entries.isEmpty()) {
            return SessionStockImportSummary(0, emptyList(), emptyList(), emptySet(), emptySet(), 0, 0, "فایل اکسل خالی یا نامعتبر است (.xlsx).")
        }

        val sharedStrings = findEntry(entries, "xl/sharedStrings.xml")?.let { parseSharedStrings(it) } ?: emptyList()
        val sheetPaths = resolveSheetPaths(entries)

        val targetSheet = sheetPaths.entries.firstOrNull {
            it.key.contains("session", ignoreCase = true) ||
                it.key.contains("stock", ignoreCase = true) ||
                it.key.contains("count", ignoreCase = true) ||
                it.key.contains("سند") ||
                it.key.contains("موجودی")
        } ?: sheetPaths.entries.firstOrNull()

        val companies = mutableSetOf<String>()
        val sessions = mutableSetOf<Pair<String, String>>()
        val stocks = mutableListOf<SessionStockEntity>()
        val extraMasters = mutableListOf<MasterItemEntity>()
        var totalRowsRead = 0

        val existingMasterKeys = existingMasters.map { it.companyCode.uppercase(Locale.US) to it.variantKey() }.toSet()

        if (targetSheet != null) {
            findEntry(entries, targetSheet.value)?.let { xml ->
                val rows = parseSheetRows(xml, sharedStrings)
                if (rows.size >= 2) {
                    val hm = buildHeaderMap(rows[0])
                    val iComp = findCol(hm, listOf("company_code", "company", "شرکت", "کد شرکت"))
                    val iSess = findCol(hm, listOf("session_no", "inventory_no", "doc_no", "round", "شماره انبارگردانی", "کد انبارگردانی", "کد انبار گردانی", "شماره سند"))
                    val iSap = findCol(hm, listOf("sap_material_code", "sap_code", "material", "sap", "کد کالا sap", "کد کالا", "کد sap"))
                    val iVal = findCol(hm, listOf("valuation_type", "valuation type", "val. type", "val type", "val_type", "valtype", "valuation", "split_valuation", "bwtar", "نوع ارزیابی", "وضعیت ارزیابی", "ارزیابی", "ولیویشن", "ولویشن"))
                    val iBatch = findCol(hm, listOf("batch_no", "batch", "lot", "charg", "شماره بچ", "بچ"))
                    val iQty = findCol(hm, listOf("expected_qty", "sap_qty", "system_qty", "book_qty", "qty", "stock", "تعداد موجود در sap", "موجودی سیستم", "موجودی", "تعداد"))
                    val iUom = findCol(hm, listOf("uom", "unit", "واحد اندازه گیری", "واحد اندازه‌گیری", "واحد"))
                    val iWh = findCol(hm, listOf("warehouse_code", "warehouse", "wh", "کد انبار", "انبار"))
                    val iBin = findCol(hm, listOf("default_bin_location", "bin_location", "location_code", "bin", "location", "محل قرارگیری", "محل قرار گیری", "قفسه"))
                    val iLegacy = findCol(hm, listOf("legacy_code", "old_code", "legacy", "کد قدیم"))
                    val iDesc = findCol(hm, listOf("description", "desc", "material_desc", "شرح کالا", "شرح"))

                    if (iSap < 0) {
                        return SessionStockImportSummary(
                            0, emptyList(), emptyList(), emptySet(), emptySet(), 0, 0,
                            "ستون کد کالا SAP (sap_material_code) در فایل پیدا نشد."
                        )
                    }

                    for (r in 1 until rows.size) {
                        val row = rows[r]
                        if (row.all { it.isBlank() }) continue
                        totalRowsRead++
                        val sap = cleanCode(row.getOrNull(iSap), 40)
                        if (sap.isBlank()) continue
                        val comp = cleanCode(row.getOrNull(iComp), 20).ifBlank { defaultCompanyCode }.uppercase(Locale.US)
                        val sess = cleanCode(row.getOrNull(iSess), 40).ifBlank { defaultSessionNo }
                        val valType = cleanCode(row.getOrNull(iVal), 30).uppercase(Locale.US)
                        val batch = cleanCode(row.getOrNull(iBatch), 30).uppercase(Locale.US)
                        val qty = parseDoubleSafe(row.getOrNull(iQty))
                        val uom = row.getOrNull(iUom)?.trim().orEmpty().ifBlank { "EA" }.take(20)
                        val wh = cleanCode(row.getOrNull(iWh), 20).uppercase(Locale.US)
                        val bin = cleanCode(row.getOrNull(iBin), 40)
                        val locMissing = bin.isNotBlank() && !isLocationAllowed(comp, wh, bin, existingAllowedLocations)

                        companies.add(comp)
                        sessions.add(comp to sess)
                        val legacyVal = cleanCode(row.getOrNull(iLegacy), 40)
                        stocks.add(
                            SessionStockEntity(
                                companyCode = comp,
                                sessionNo = sess,
                                sapMaterialCode = sap,
                                legacyCode = legacyVal,
                                valuationType = valType,
                                batchNo = batch,
                                expectedQty = qty,
                                uom = uom,
                                warehouseCode = wh,
                                binLocation = bin,
                                locationMissing = locMissing
                            )
                        )

                        if (iDesc >= 0 || iLegacy >= 0) {
                            val desc = row.getOrNull(iDesc)?.trim().orEmpty().take(100)
                            val legacy = cleanCode(row.getOrNull(iLegacy), 40)
                            if (desc.isNotBlank() || legacy.isNotBlank()) {
                                extraMasters.add(
                                    MasterItemEntity(
                                        companyCode = comp,
                                        sapMaterialCode = sap,
                                        sapNormalizedCode = AppPrefs.stripLeadingZeros(sap),
                                        legacyCode = legacy,
                                        description = desc,
                                        valuationType = valType,
                                        batchNo = batch,
                                        uom = uom,
                                        warehouseCode = wh,
                                        defaultBinLocation = bin,
                                        legacyConflict = false,
                                        locationMissing = locMissing
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        val combinedKeys = existingMasterKeys + extraMasters.map { it.companyCode.uppercase(Locale.US) to it.variantKey() }
        val missingInMaster = stocks.count { (it.companyCode.uppercase(Locale.US) to it.variantKey()) !in combinedKeys }

        return SessionStockImportSummary(
            totalRowsRead = totalRowsRead,
            importedStocks = stocks,
            alsoExtractedMasters = extraMasters,
            detectedCompanies = companies,
            detectedSessions = sessions,
            missingInMasterCount = missingInMaster,
            missingLocationCount = stocks.count { it.locationMissing },
            warningMessage = if (stocks.isEmpty()) "هیچ ردیف معتبری برای سند انبارگردانی پیدا نشد." else ""
        )
    }

    // 3) Import Allowed Locations
    fun parseLocationsWorkbook(input: InputStream, defaultCompanyCode: String): LocationImportSummary {
        val entries = readZipEntries(input)
        if (entries.isEmpty()) {
            return LocationImportSummary(0, emptyList(), emptySet(), "فایل اکسل خالی یا نامعتبر است (.xlsx).")
        }
        val sharedStrings = findEntry(entries, "xl/sharedStrings.xml")?.let { parseSharedStrings(it) } ?: emptyList()
        val sheetPaths = resolveSheetPaths(entries)
        val locSheet = sheetPaths.entries.firstOrNull {
            it.key.contains("location", ignoreCase = true) || it.key.contains("محل")
        } ?: sheetPaths.entries.firstOrNull()

        val locations = mutableListOf<AllowedLocationEntity>()
        val companies = mutableSetOf<String>()
        var totalRowsRead = 0

        if (locSheet != null) {
            findEntry(entries, locSheet.value)?.let { xml ->
                val rows = parseSheetRows(xml, sharedStrings)
                if (rows.size >= 2) {
                    val hm = buildHeaderMap(rows[0])
                    val iComp = findCol(hm, listOf("company_code", "company", "شرکت", "کد شرکت"))
                    val iWh = findCol(hm, listOf("warehouse_code", "warehouse", "wh", "کد انبار", "انبار", "zone"))
                    val iLoc = findCol(hm, listOf("location_code", "bin", "location", "محل قرارگیری", "محل قرار گیری", "کد محل"))

                    for (r in 1 until rows.size) {
                        val row = rows[r]
                        if (row.all { it.isBlank() }) continue
                        totalRowsRead++
                        val loc = cleanCode(row.getOrNull(if (iLoc >= 0) iLoc else 1), 40)
                        if (loc.isBlank()) continue
                        val comp = cleanCode(row.getOrNull(iComp), 20).ifBlank { defaultCompanyCode }.uppercase(Locale.US)
                        val wh = cleanCode(row.getOrNull(if (iWh >= 0) iWh else 0), 20).ifBlank { "WH01" }.uppercase(Locale.US)
                        companies.add(comp)
                        locations.add(AllowedLocationEntity(companyCode = comp, warehouseCode = wh, locationCode = loc, isActive = true))
                    }
                }
            }
        }
        return LocationImportSummary(
            totalRowsRead = totalRowsRead,
            importedLocations = locations,
            detectedCompanies = companies,
            warningMessage = if (locations.isEmpty()) "هیچ محل قرارگیری معتبری در فایل یافت نشد." else ""
        )
    }

    // 4) Parse Exported Device Files for Multi-Device Merge
    fun mergeMultipleDeviceWorkbooks(
        streams: List<InputStream>,
        expectedCompanyCode: String,
        expectedSessionNo: String,
        localLogs: List<CountLogEntity>
    ): MultiDeviceMergeResult {
        val seenSignatures = mutableSetOf<String>()
        val merged = mutableListOf<MergedDeviceLog>()
        var localIncluded = 0
        var externalImported = 0
        var dupSkipped = 0
        var mismatchSkipped = 0

        // Include current phone's logs first
        for (log in localLogs) {
            val m = MergedDeviceLog(
                companyCode = log.companyCode,
                sessionNo = log.sessionNo,
                sessionDate = log.sessionDate,
                deviceMac = log.deviceMac,
                deviceUid = log.deviceUid,
                operatorUsername = log.operatorUsername,
                operatorName = log.operatorName,
                sapMaterialCode = log.sapMaterialCode,
                legacyCode = log.legacyCode,
                description = log.description,
                valuationType = log.valuationType,
                batchNo = log.batchNo,
                uom = log.uom,
                originalWarehouse = log.originalWarehouse,
                originalLocation = log.originalLocation,
                updatedWarehouse = log.updatedWarehouse,
                updatedLocation = log.updatedLocation,
                locationChanged = log.locationChanged,
                countedQty = log.countedQty,
                countRoundNo = log.countRoundNo,
                isManualItem = log.isManualItem,
                conditionStatus = log.conditionStatus,
                note = log.note,
                matchSource = log.matchSource,
                legacyConflictFlag = log.legacyConflictFlag,
                countedAt = log.countedAt
            )
            if (seenSignatures.add(m.dedupSignature())) {
                merged.add(m)
                localIncluded++
            }
        }

        // Parse each selected external Excel workbook
        var filesOk = 0
        for (input in streams) {
            val entries = readZipEntries(input)
            if (entries.isEmpty()) continue
            filesOk++
            val sharedStrings = findEntry(entries, "xl/sharedStrings.xml")?.let { parseSharedStrings(it) } ?: emptyList()
            val sheetPaths = resolveSheetPaths(entries)

            val logSheet = sheetPaths.entries.firstOrNull {
                it.key.equals("All_Devices_Logs", ignoreCase = true) ||
                    it.key.equals("Reconciliation", ignoreCase = true)
            } ?: sheetPaths.entries.firstOrNull() ?: continue

            val xml = findEntry(entries, logSheet.value) ?: continue
            val rows = parseSheetRows(xml, sharedStrings)
            if (rows.size < 2) continue

            val hm = buildHeaderMap(rows[0])
            val iComp = findCol(hm, listOf("company_code"))
            val iSess = findCol(hm, listOf("session_no"))
            val iDate = findCol(hm, listOf("session_date"))
            val iMac = findCol(hm, listOf("device_mac"))
            val iUid = findCol(hm, listOf("device_uid"))
            val iUser = findCol(hm, listOf("operator_username"))
            val iName = findCol(hm, listOf("operator_name"))
            val iSap = findCol(hm, listOf("sap_material_code"))
            val iLegacy = findCol(hm, listOf("legacy_code"))
            val iDesc = findCol(hm, listOf("description"))
            val iVal = findCol(hm, listOf("valuation_type"))
            val iBatch = findCol(hm, listOf("batch_no"))
            val iUom = findCol(hm, listOf("uom"))
            val iOrigWh = findCol(hm, listOf("warehouse_code", "original_wh"))
            val iOrigBin = findCol(hm, listOf("default_bin", "original_bin"))
            val iUpdWh = findCol(hm, listOf("updated_warehouse", "updated_wh"))
            val iUpdBin = findCol(hm, listOf("updated_bin"))
            val iLocChg = findCol(hm, listOf("location_changed"))
            val iQty = findCol(hm, listOf("counted_qty"))
            val iRound = findCol(hm, listOf("count_round_no"))
            val iManual = findCol(hm, listOf("is_manual_item"))
            val iCond = findCol(hm, listOf("item_condition"))
            val iNote = findCol(hm, listOf("note"))
            val iStatus = findCol(hm, listOf("audit_status"))
            val iConflict = findCol(hm, listOf("legacy_conflict_flag"))
            val iMatch = findCol(hm, listOf("match_source"))
            val iTime = findCol(hm, listOf("counted_at"))

            if (iSap < 0) continue

            for (r in 1 until rows.size) {
                val row = rows[r]
                val sap = cleanCode(row.getOrNull(iSap), 40)
                if (sap.isBlank()) continue

                // Skip UNCOUNTED placeholder rows from single-device exports!
                val statusText = row.getOrNull(iStatus)?.trim().orEmpty()
                val countedAt = row.getOrNull(iTime)?.trim().orEmpty()
                val qtyRaw = row.getOrNull(iQty)?.trim().orEmpty()
                val locChanged = row.getOrNull(iLocChg)?.trim().equals("true", ignoreCase = true)
                if (statusText.startsWith("UNCOUNTED", ignoreCase = true) && countedAt.isBlank() && qtyRaw.isBlank()) {
                    continue
                }
                if (countedAt.isBlank() && qtyRaw.isBlank() && !locChanged) continue

                val comp = cleanCode(row.getOrNull(iComp), 20).ifBlank { expectedCompanyCode }.uppercase(Locale.US)
                val sess = cleanCode(row.getOrNull(iSess), 40).ifBlank { expectedSessionNo }
                if (!comp.equals(expectedCompanyCode, ignoreCase = true) || !sess.equals(expectedSessionNo, ignoreCase = true)) {
                    mismatchSkipped++
                    continue
                }

                val parsedQty = if (qtyRaw.isBlank()) null else parseDoubleSafe(qtyRaw)
                val roundNo = row.getOrNull(iRound)?.trim()?.toIntOrNull() ?: 1
                val isManual = row.getOrNull(iManual)?.trim().equals("true", ignoreCase = true) ||
                    statusText.contains("MANUAL", ignoreCase = true)
                val condRaw = row.getOrNull(iCond)?.trim().orEmpty()
                val condCode = when {
                    condRaw.contains("SCRAP", ignoreCase = true) || condRaw.contains("ضایعات") -> ItemConditions.SCRAP
                    condRaw.contains("DAMAGED", ignoreCase = true) || condRaw.contains("آسیب") -> ItemConditions.DAMAGED
                    else -> ItemConditions.GOOD
                }

                val log = MergedDeviceLog(
                    companyCode = comp,
                    sessionNo = sess,
                    sessionDate = row.getOrNull(iDate)?.trim().orEmpty(),
                    deviceMac = row.getOrNull(iMac)?.trim().orEmpty().ifBlank { "EXT-DEVICE" },
                    deviceUid = row.getOrNull(iUid)?.trim().orEmpty().ifBlank { "EXT" },
                    operatorUsername = row.getOrNull(iUser)?.trim().orEmpty(),
                    operatorName = row.getOrNull(iName)?.trim().orEmpty(),
                    sapMaterialCode = sap,
                    legacyCode = cleanCode(row.getOrNull(iLegacy), 40),
                    description = row.getOrNull(iDesc)?.trim().orEmpty(),
                    valuationType = cleanCode(row.getOrNull(iVal), 30).uppercase(Locale.US),
                    batchNo = cleanCode(row.getOrNull(iBatch), 30).uppercase(Locale.US),
                    uom = row.getOrNull(iUom)?.trim().orEmpty(),
                    originalWarehouse = cleanCode(row.getOrNull(iOrigWh), 20),
                    originalLocation = cleanCode(row.getOrNull(iOrigBin), 40),
                    updatedWarehouse = cleanCode(row.getOrNull(iUpdWh), 20),
                    updatedLocation = cleanCode(row.getOrNull(iUpdBin), 40),
                    locationChanged = locChanged,
                    countedQty = parsedQty,
                    countRoundNo = roundNo,
                    isManualItem = isManual,
                    conditionStatus = condCode,
                    note = row.getOrNull(iNote)?.trim().orEmpty(),
                    matchSource = row.getOrNull(iMatch)?.trim().orEmpty(),
                    legacyConflictFlag = row.getOrNull(iConflict)?.trim().equals("true", ignoreCase = true),
                    countedAt = countedAt
                )

                if (seenSignatures.add(log.dedupSignature())) {
                    merged.add(log)
                    externalImported++
                } else {
                    dupSkipped++
                }
            }
        }

        val devices = merged.map { "${it.deviceMac} (${it.deviceUid.takeLast(6)})" }.toSet()
        return MultiDeviceMergeResult(
            filesProcessed = filesOk,
            includedLocalLogs = localIncluded,
            externalRowsImported = externalImported,
            duplicateRowsSkipped = dupSkipped,
            mismatchedSessionSkipped = mismatchSkipped,
            distinctDevices = devices,
            mergedLogs = merged
        )
    }

    // Export Consolidated 3-Sheet Multi-Device Workbook (Consolidated + All_Devices_Logs + Summary)
    fun exportMergedWorkbook(
        output: OutputStream,
        companyCode: String,
        sessionNo: String,
        sessionDate: String,
        masterItems: List<MasterItemEntity>,
        sessionStocks: List<SessionStockEntity>,
        mergeResult: MultiDeviceMergeResult
    ) {
        val masterMap = masterItems.associateBy { it.variantKey() }
        val masterBySap = masterItems.groupBy { it.sapMaterialCode }
        val stockMap = sessionStocks.associateBy { it.variantKey() }
        val logsByKey = mergeResult.mergedLogs.groupBy { it.variantKey() }

        val allKeys = linkedSetOf<MaterialVariantKey>()
        if (sessionStocks.isNotEmpty()) {
            sessionStocks.forEach { allKeys.add(it.variantKey()) }
        } else {
            masterItems.forEach { allKeys.add(it.variantKey()) }
        }
        mergeResult.mergedLogs.forEach { allKeys.add(it.variantKey()) }

        // Sheet 1: Consolidated (Grouped by SAP + Valuation + Batch)
        val consHeaders = listOf(
            "company_code", "session_no", "sap_material_code", "legacy_code", "description",
            "valuation_type", "batch_no", "uom", "warehouse_code", "bin_location",
            "total_counted_qty", "expected_qty_sap", "variance",
            "count_entries", "devices_involved", "operators", "audit_status"
        )
        val consRows = mutableListOf<Pair<Int, List<CellVal>>>()
        consRows.add(1 to consHeaders.map { CellVal.Str(it) })

        var consOk = 0
        var consRecounted = 0
        var consUncounted = 0
        var consManual = 0
        var consConflict = 0

        for (key in allKeys) {
            val master = masterMap[key] ?: masterBySap[key.sapMaterialCode]?.firstOrNull()
            val stock = stockMap[key]
            val logs = logsByKey[key].orEmpty()
            val expectedQty = stock?.expectedQty
            val isManual = logs.any { it.isManualItem } || (master == null && stock == null)
            val hasConflict = (master?.legacyConflict == true) || logs.any { it.legacyConflictFlag }

            val legacy = master?.legacyCode?.ifBlank { logs.firstOrNull()?.legacyCode.orEmpty() } ?: logs.firstOrNull()?.legacyCode.orEmpty()
            val desc = master?.description?.ifBlank { logs.firstOrNull()?.description.orEmpty() } ?: logs.firstOrNull()?.description.orEmpty()
            val uom = stock?.uom?.ifBlank { master?.uom.orEmpty() } ?: master?.uom?.ifBlank { logs.firstOrNull()?.uom.orEmpty() } ?: logs.firstOrNull()?.uom.orEmpty()
            val wh = logs.lastOrNull()?.updatedWarehouse?.ifBlank { stock?.warehouseCode ?: master?.warehouseCode ?: "" }
                ?: stock?.warehouseCode?.ifBlank { master?.warehouseCode.orEmpty() } ?: master?.warehouseCode.orEmpty()
            val bin = logs.lastOrNull()?.updatedLocation?.ifBlank { stock?.binLocation ?: master?.defaultBinLocation ?: "" }
                ?: stock?.binLocation?.ifBlank { master?.defaultBinLocation.orEmpty() } ?: master?.defaultBinLocation.orEmpty()

            if (logs.isEmpty()) {
                consUncounted++
                if (hasConflict) consConflict++
                val style = if (hasConflict) 5 else 4
                consRows.add(
                    style to listOf(
                        CellVal.Str(companyCode), CellVal.Str(sessionNo), CellVal.Str(key.sapMaterialCode),
                        CellVal.Str(legacy), CellVal.Str(desc), CellVal.Str(key.valuationType),
                        CellVal.Str(key.batchNo), CellVal.Str(uom), CellVal.Str(wh), CellVal.Str(bin),
                        CellVal.Str(""),
                        if (expectedQty != null) CellVal.Num(expectedQty) else CellVal.Str(""),
                        CellVal.Str(""),
                        CellVal.Num(0.0), CellVal.Str(""), CellVal.Str(""),
                        CellVal.Str(if (hasConflict) "UNCOUNTED | LEGACY_CONFLICT" else "UNCOUNTED")
                    )
                )
            } else {
                val qtyValues = logs.mapNotNull { it.countedQty }
                val totalQty: Double? = if (qtyValues.isNotEmpty()) qtyValues.sum() else null
                val variance: Double? = if (totalQty != null && expectedQty != null) totalQty - expectedQty else null
                val isRecounted = logs.size > 1
                val devicesStr = logs.map { it.deviceMac }.distinct().joinToString(", ")
                val opsStr = logs.map { it.operatorName.ifBlank { it.operatorUsername } }.distinct().joinToString(", ")

                when {
                    isManual -> consManual++
                    isRecounted -> consRecounted++
                    else -> consOk++
                }
                if (hasConflict) consConflict++

                val style = when {
                    isManual -> 6
                    hasConflict -> 5
                    isRecounted -> 3
                    else -> 2
                }
                val status = buildList {
                    if (isManual) add("MANUAL_UNLISTED")
                    else if (isRecounted) add("RECOUNTED")
                    else add("OK")
                    if (hasConflict) add("LEGACY_CONFLICT")
                }.joinToString(" | ")

                consRows.add(
                    style to listOf(
                        CellVal.Str(companyCode), CellVal.Str(sessionNo), CellVal.Str(key.sapMaterialCode),
                        CellVal.Str(legacy), CellVal.Str(desc), CellVal.Str(key.valuationType),
                        CellVal.Str(key.batchNo), CellVal.Str(uom), CellVal.Str(wh), CellVal.Str(bin),
                        if (totalQty != null) CellVal.Num(totalQty) else CellVal.Str(""),
                        if (expectedQty != null) CellVal.Num(expectedQty) else CellVal.Str(""),
                        if (variance != null) CellVal.Num(variance) else CellVal.Str(""),
                        CellVal.Num(logs.size.toDouble()), CellVal.Str(devicesStr), CellVal.Str(opsStr),
                        CellVal.Str(status)
                    )
                )
            }
        }

        // Sheet 2: All_Devices_Logs
        val detHeaders = listOf(
            "company_code", "session_no", "session_date", "device_mac", "device_uid",
            "operator_username", "operator_name",
            "sap_material_code", "legacy_code", "description", "valuation_type", "batch_no", "uom",
            "warehouse_code", "default_bin", "updated_warehouse", "updated_bin", "location_changed",
            "counted_qty", "count_round_no", "is_manual_item", "item_condition", "note",
            "match_source", "legacy_conflict_flag", "counted_at"
        )
        val detRows = mutableListOf<Pair<Int, List<CellVal>>>()
        detRows.add(1 to detHeaders.map { CellVal.Str(it) })
        for (log in mergeResult.mergedLogs) {
            val isRecounted = (logsByKey[log.variantKey()]?.size ?: 0) > 1
            val style = when {
                log.isManualItem -> 6
                log.legacyConflictFlag -> 5
                isRecounted -> 3
                else -> 2
            }
            detRows.add(
                style to listOf(
                    CellVal.Str(log.companyCode), CellVal.Str(log.sessionNo), CellVal.Str(log.sessionDate),
                    CellVal.Str(log.deviceMac), CellVal.Str(log.deviceUid),
                    CellVal.Str(log.operatorUsername), CellVal.Str(log.operatorName),
                    CellVal.Str(log.sapMaterialCode), CellVal.Str(log.legacyCode), CellVal.Str(log.description),
                    CellVal.Str(log.valuationType), CellVal.Str(log.batchNo), CellVal.Str(log.uom),
                    CellVal.Str(log.originalWarehouse), CellVal.Str(log.originalLocation),
                    CellVal.Str(log.updatedWarehouse), CellVal.Str(log.updatedLocation),
                    CellVal.Str(if (log.locationChanged) "TRUE" else "FALSE"),
                    if (log.countedQty != null) CellVal.Num(log.countedQty) else CellVal.Str(""),
                    CellVal.Num(log.countRoundNo.toDouble()),
                    CellVal.Str(if (log.isManualItem) "TRUE" else "FALSE"),
                    CellVal.Str(ItemConditions.exportLabel(log.conditionStatus)),
                    CellVal.Str(log.note), CellVal.Str(log.matchSource),
                    CellVal.Str(if (log.legacyConflictFlag) "TRUE" else "FALSE"),
                    CellVal.Str(log.countedAt)
                )
            )
        }

        // Sheet 3: Summary + Per-Device Breakdown
        val sumRows = mutableListOf<Pair<Int, List<CellVal>>>()
        sumRows.add(1 to listOf(CellVal.Str("شرح شاخص تجمیعی"), CellVal.Str("مقدار")))
        sumRows.add(0 to listOf(CellVal.Str("شرکت / شماره سند"), CellVal.Str("$companyCode / $sessionNo ($sessionDate)")))
        sumRows.add(0 to listOf(CellVal.Str("زمان ادغام نهایی"), CellVal.Str(JalaliDateUtil.nowShamsiTimestamp())))
        sumRows.add(0 to listOf(CellVal.Str("تعداد فایل‌های اکسل ادغام‌شده"), CellVal.Num(mergeResult.filesProcessed.toDouble())))
        sumRows.add(0 to listOf(CellVal.Str("تعداد دستگاه‌های مشارکت‌کننده"), CellVal.Num(mergeResult.distinctDevices.size.toDouble())))
        sumRows.add(0 to listOf(CellVal.Str("کل ردیف‌های یکتا پس از حذف تکراری"), CellVal.Num(mergeResult.mergedLogs.size.toDouble())))
        sumRows.add(0 to listOf(CellVal.Str("ردیف‌های کپی تکراری حذف‌شده"), CellVal.Num(mergeResult.duplicateRowsSkipped.toDouble())))
        sumRows.add(2 to listOf(CellVal.Str("اقلام شمارش‌شده عادی (سبز)"), CellVal.Num(consOk.toDouble())))
        sumRows.add(3 to listOf(CellVal.Str("اقلام شمارش مجدد / چنددستگاهی (نارنجی)"), CellVal.Num(consRecounted.toDouble())))
        sumRows.add(4 to listOf(CellVal.Str("اقلام جاافتاده کل انبار (آبی)"), CellVal.Num(consUncounted.toDouble())))
        sumRows.add(6 to listOf(CellVal.Str("اقلام دستی خارج از لیست (بنفش)"), CellVal.Num(consManual.toDouble())))
        sumRows.add(5 to listOf(CellVal.Str("اقلام دارای تداخل کد قدیم (قرمز)"), CellVal.Num(consConflict.toDouble())))
        sumRows.add(0 to listOf(CellVal.Str(""), CellVal.Str("")))
        sumRows.add(1 to listOf(CellVal.Str("عملکرد به تفکیک دستگاه / کاربر"), CellVal.Str("تعداد ثبت")))
        mergeResult.mergedLogs
            .groupBy { "${it.deviceMac} — ${it.operatorName.ifBlank { it.operatorUsername }}" }
            .forEach { (label, list) ->
                sumRows.add(0 to listOf(CellVal.Str(label), CellVal.Num(list.size.toDouble())))
            }

        writeSimpleXlsx(output, listOf("Consolidated" to consRows, "All_Devices_Logs" to detRows, "Summary" to sumRows))
    }

    // Single-Device Export Reconciliation XLSX (2 Sheets: Reconciliation + Summary)
    // Styles: 1=Header(#1B4332), 2=OK(Green), 3=RECOUNTED(Orange), 4=UNCOUNTED(Blue), 5=CONFLICT(Red), 6=MANUAL(Purple)
    fun exportReconciliationWorkbook(
        output: OutputStream,
        companyCode: String,
        sessionNo: String,
        sessionDate: String,
        deviceMac: String,
        deviceUid: String,
        masterItems: List<MasterItemEntity>,
        sessionStocks: List<SessionStockEntity>,
        logs: List<CountLogEntity>
    ) {
        val headers = listOf(
            "company_code", "session_no", "session_date", "device_mac", "device_uid",
            "operator_username", "operator_name",
            "sap_material_code", "legacy_code", "description", "valuation_type", "batch_no", "uom",
            "warehouse_code", "default_bin", "updated_warehouse", "updated_bin", "location_changed",
            "counted_qty", "expected_qty_sap", "variance",
            "count_round_no", "is_manual_item", "item_condition", "note",
            "audit_status", "legacy_conflict_flag", "location_missing_flag", "match_source", "counted_at"
        )

        val masterMap = masterItems.associateBy { it.variantKey() }
        val masterBySap = masterItems.groupBy { it.sapMaterialCode }
        val stockMap = sessionStocks.associateBy { it.variantKey() }
        val logsByKey = logs.groupBy { it.variantKey() }

        val keyList = linkedSetOf<MaterialVariantKey>()
        if (sessionStocks.isNotEmpty()) {
            sessionStocks.forEach { keyList.add(it.variantKey()) }
        } else {
            masterItems.forEach { keyList.add(it.variantKey()) }
        }
        logs.forEach { keyList.add(it.variantKey()) }

        val rows = mutableListOf<Pair<Int, List<CellVal>>>()
        rows.add(1 to headers.map { CellVal.Str(it) })

        var countOk = 0
        var countRecounted = 0
        var countUncounted = 0
        var countManual = 0
        var countConflict = 0
        var countDamaged = 0
        var countScrap = 0
        var countLocChanged = 0

        for (key in keyList) {
            val master = masterMap[key] ?: masterBySap[key.sapMaterialCode]?.firstOrNull()
            val stock = stockMap[key]
            val itemLogs = logsByKey[key].orEmpty()

            val legacy = stock?.legacyCode?.ifBlank { master?.legacyCode.orEmpty() } ?: master?.legacyCode.orEmpty()
            val desc = master?.description.orEmpty()
            val uom = stock?.uom?.ifBlank { master?.uom.orEmpty() } ?: master?.uom.orEmpty()
            val defWh = stock?.warehouseCode?.ifBlank { master?.warehouseCode.orEmpty() } ?: master?.warehouseCode.orEmpty()
            val defBin = stock?.binLocation?.ifBlank { master?.defaultBinLocation.orEmpty() } ?: master?.defaultBinLocation.orEmpty()
            val expectedQty = stock?.expectedQty
            val hasConflict = master?.legacyConflict == true
            val locMissing = (master?.locationMissing == true) || (stock?.locationMissing == true)

            if (itemLogs.isEmpty()) {
                countUncounted++
                if (hasConflict) countConflict++
                val style = if (hasConflict) 5 else 4
                val statusText = if (hasConflict) "UNCOUNTED | LEGACY_CONFLICT" else "UNCOUNTED"
                rows.add(
                    style to listOf(
                        CellVal.Str(companyCode), CellVal.Str(sessionNo), CellVal.Str(sessionDate),
                        CellVal.Str(deviceMac), CellVal.Str(deviceUid),
                        CellVal.Str(""), CellVal.Str(""),
                        CellVal.Str(key.sapMaterialCode), CellVal.Str(legacy), CellVal.Str(desc),
                        CellVal.Str(key.valuationType), CellVal.Str(key.batchNo), CellVal.Str(uom),
                        CellVal.Str(defWh), CellVal.Str(defBin), CellVal.Str(""), CellVal.Str(""),
                        CellVal.Str("FALSE"), CellVal.Str(""),
                        if (expectedQty != null) CellVal.Num(expectedQty) else CellVal.Str(""),
                        CellVal.Str(""), CellVal.Str(""), CellVal.Str("FALSE"),
                        CellVal.Str(""), CellVal.Str(""), CellVal.Str(statusText),
                        CellVal.Str(if (hasConflict) "TRUE" else "FALSE"),
                        CellVal.Str(if (locMissing) "TRUE" else "FALSE"),
                        CellVal.Str(""), CellVal.Str("")
                    )
                )
            } else {
                val isRecounted = itemLogs.size > 1
                val anyManual = itemLogs.any { it.isManualItem }
                when {
                    anyManual -> countManual++
                    isRecounted -> countRecounted++
                    else -> countOk++
                }
                for (log in itemLogs) {
                    val rowConflict = hasConflict || log.legacyConflictFlag
                    if (rowConflict) countConflict++
                    if (log.locationChanged) countLocChanged++
                    if (log.conditionStatus == ItemConditions.DAMAGED) countDamaged++
                    if (log.conditionStatus == ItemConditions.SCRAP) countScrap++

                    val style = when {
                        log.isManualItem -> 6
                        rowConflict -> 5
                        isRecounted -> 3
                        else -> 2
                    }
                    val statusText = buildList {
                        if (log.isManualItem) add("MANUAL_UNLISTED")
                        else if (isRecounted) add("RECOUNTED")
                        else add("OK")
                        if (rowConflict) add("LEGACY_CONFLICT")
                    }.joinToString(" | ")

                    val countedCell = if (log.countedQty != null) CellVal.Num(log.countedQty) else CellVal.Str("")
                    val expectedCell = if (expectedQty != null) CellVal.Num(expectedQty) else CellVal.Str("")
                    val varianceCell = if (log.countedQty != null && expectedQty != null) {
                        CellVal.Num(log.countedQty - expectedQty)
                    } else {
                        CellVal.Str("")
                    }

                    rows.add(
                        style to listOf(
                            CellVal.Str(log.companyCode), CellVal.Str(log.sessionNo), CellVal.Str(log.sessionDate),
                            CellVal.Str(log.deviceMac), CellVal.Str(log.deviceUid),
                            CellVal.Str(log.operatorUsername), CellVal.Str(log.operatorName),
                            CellVal.Str(log.sapMaterialCode), CellVal.Str(log.legacyCode.ifBlank { legacy }),
                            CellVal.Str(log.description.ifBlank { desc }),
                            CellVal.Str(log.valuationType), CellVal.Str(log.batchNo),
                            CellVal.Str(log.uom.ifBlank { uom }),
                            CellVal.Str(log.originalWarehouse.ifBlank { defWh }),
                            CellVal.Str(log.originalLocation.ifBlank { defBin }),
                            CellVal.Str(log.updatedWarehouse), CellVal.Str(log.updatedLocation),
                            CellVal.Str(if (log.locationChanged) "TRUE" else "FALSE"),
                            countedCell, expectedCell, varianceCell,
                            CellVal.Num(log.countRoundNo.toDouble()),
                            CellVal.Str(if (log.isManualItem) "TRUE" else "FALSE"),
                            CellVal.Str(ItemConditions.exportLabel(log.conditionStatus)),
                            CellVal.Str(log.note), CellVal.Str(statusText),
                            CellVal.Str(if (rowConflict) "TRUE" else "FALSE"),
                            CellVal.Str(if (locMissing || log.locationMissingFlag) "TRUE" else "FALSE"),
                            CellVal.Str(log.matchSource), CellVal.Str(log.countedAt)
                        )
                    )
                }
            }
        }

        val summaryRows = listOf(
            1 to listOf(CellVal.Str("شرح شاخص"), CellVal.Str("مقدار")),
            0 to listOf(CellVal.Str("کد شرکت"), CellVal.Str(companyCode)),
            0 to listOf(CellVal.Str("شماره سند انبارگردانی"), CellVal.Str(sessionNo)),
            0 to listOf(CellVal.Str("تاریخ سند"), CellVal.Str(sessionDate)),
            0 to listOf(CellVal.Str("شناسه دستگاه (MAC)"), CellVal.Str(deviceMac)),
            0 to listOf(CellVal.Str("شناسه یکتای اندروید (UID)"), CellVal.Str(deviceUid)),
            0 to listOf(CellVal.Str("زمان تهیه گزارش"), CellVal.Str(JalaliDateUtil.nowShamsiTimestamp())),
            2 to listOf(CellVal.Str("اقلام شمارش‌شده عادی (سبز)"), CellVal.Num(countOk.toDouble())),
            3 to listOf(CellVal.Str("اقلام شمارش مجدد (نارنجی)"), CellVal.Num(countRecounted.toDouble())),
            4 to listOf(CellVal.Str("اقلام شمارش‌نشده / جاافتاده (آبی)"), CellVal.Num(countUncounted.toDouble())),
            6 to listOf(CellVal.Str("اقلام دستی خارج از لیست (بنفش)"), CellVal.Num(countManual.toDouble())),
            5 to listOf(CellVal.Str("ردیف‌های دارای تداخل کد قدیم (قرمز)"), CellVal.Num(countConflict.toDouble())),
            0 to listOf(CellVal.Str("تعداد کل ردیف‌های ثبت‌شده"), CellVal.Num(logs.size.toDouble())),
            0 to listOf(CellVal.Str("موارد اصلاح محل قرارگیری"), CellVal.Num(countLocChanged.toDouble())),
            0 to listOf(CellVal.Str("موارد آسیب‌دیده (DAMAGED)"), CellVal.Num(countDamaged.toDouble())),
            0 to listOf(CellVal.Str("موارد ضایعات (SCRAP)"), CellVal.Num(countScrap.toDouble()))
        )

        writeSimpleXlsx(output, listOf("Reconciliation" to rows, "Summary" to summaryRows))
    }

    fun exportCompanyBackupWorkbook(
        output: OutputStream,
        companyCode: String,
        allLogs: List<CountLogEntity>
    ) {
        val headers = listOf(
            "company_code", "session_no", "session_date", "device_mac", "device_uid",
            "operator_username", "operator_name", "sap_material_code", "legacy_code",
            "description", "valuation_type", "batch_no", "uom",
            "original_wh", "original_bin", "updated_wh", "updated_bin", "location_changed",
            "counted_qty", "count_round_no", "is_manual_item", "item_condition", "note", "counted_at"
        )
        val rows = mutableListOf<Pair<Int, List<CellVal>>>()
        rows.add(1 to headers.map { CellVal.Str(it) })
        for (log in allLogs) {
            rows.add(
                0 to listOf(
                    CellVal.Str(log.companyCode), CellVal.Str(log.sessionNo), CellVal.Str(log.sessionDate),
                    CellVal.Str(log.deviceMac), CellVal.Str(log.deviceUid),
                    CellVal.Str(log.operatorUsername), CellVal.Str(log.operatorName),
                    CellVal.Str(log.sapMaterialCode), CellVal.Str(log.legacyCode), CellVal.Str(log.description),
                    CellVal.Str(log.valuationType), CellVal.Str(log.batchNo), CellVal.Str(log.uom),
                    CellVal.Str(log.originalWarehouse), CellVal.Str(log.originalLocation),
                    CellVal.Str(log.updatedWarehouse), CellVal.Str(log.updatedLocation),
                    CellVal.Str(if (log.locationChanged) "TRUE" else "FALSE"),
                    if (log.countedQty != null) CellVal.Num(log.countedQty) else CellVal.Str(""),
                    CellVal.Num(log.countRoundNo.toDouble()),
                    CellVal.Str(if (log.isManualItem) "TRUE" else "FALSE"),
                    CellVal.Str(ItemConditions.exportLabel(log.conditionStatus)),
                    CellVal.Str(log.note), CellVal.Str(log.countedAt)
                )
            )
        }
        writeSimpleXlsx(output, listOf("Full_Backup_${companyCode}" to rows))
    }

    fun exportMasterTemplate(output: OutputStream, companyCode: String) {
        val rows = listOf(
            1 to listOf("company_code", "sap_material_code", "legacy_code", "description", "valuation_type", "batch_no", "uom", "warehouse_code", "default_bin_location").map { CellVal.Str(it) },
            0 to listOf(CellVal.Str(companyCode), CellVal.Str("0000000000000100"), CellVal.Str("OLD-100"), CellVal.Str("ورق MDF 16 میل سفید صابونی پاک چوب"), CellVal.Str("NEW"), CellVal.Str("B-1405-01"), CellVal.Str("SHEET"), CellVal.Str("WH01"), CellVal.Str("A-01-01")),
            0 to listOf(CellVal.Str(companyCode), CellVal.Str("0000000000000100"), CellVal.Str("OLD-100"), CellVal.Str("ورق MDF 16 میل سفید صابونی پاک چوب"), CellVal.Str("BROKEN"), CellVal.Str("B-1405-02"), CellVal.Str("SHEET"), CellVal.Str("WH01"), CellVal.Str("A-01-02")),
            0 to listOf(CellVal.Str(companyCode), CellVal.Str("0000000010001200"), CellVal.Str("OLD-4410"), CellVal.Str("چسب گرانول لبه چسبان 25 کیلویی"), CellVal.Str(""), CellVal.Str("LOT-902"), CellVal.Str("KG"), CellVal.Str("WH02"), CellVal.Str("B-02-01"))
        )
        writeSimpleXlsx(output, listOf("Master_Items" to rows))
    }

    fun exportSessionStockTemplate(output: OutputStream, companyCode: String, sessionNo: String) {
        val rows = listOf(
            1 to listOf("company_code", "session_no", "sap_material_code", "legacy_code", "valuation_type", "batch_no", "expected_qty", "uom", "warehouse_code", "default_bin_location").map { CellVal.Str(it) },
            0 to listOf(CellVal.Str(companyCode), CellVal.Str(sessionNo), CellVal.Str("0000000000000100"), CellVal.Str("OLD-100"), CellVal.Str("NEW"), CellVal.Str("B-1405-01"), CellVal.Num(10.0), CellVal.Str("SHEET"), CellVal.Str("WH01"), CellVal.Str("A-01-01")),
            0 to listOf(CellVal.Str(companyCode), CellVal.Str(sessionNo), CellVal.Str("0000000000000100"), CellVal.Str("OLD-100"), CellVal.Str("BROKEN"), CellVal.Str("B-1405-02"), CellVal.Num(150.0), CellVal.Str("SHEET"), CellVal.Str("WH01"), CellVal.Str("A-01-02")),
            0 to listOf(CellVal.Str(companyCode), CellVal.Str(sessionNo), CellVal.Str("0000000010001200"), CellVal.Str("OLD-4410"), CellVal.Str(""), CellVal.Str("LOT-902"), CellVal.Num(250.25), CellVal.Str("KG"), CellVal.Str("WH02"), CellVal.Str("B-02-01"))
        )
        writeSimpleXlsx(output, listOf("Session_Stock" to rows))
    }

    fun exportLocationsTemplate(output: OutputStream, companyCode: String) {
        val rows = listOf(
            1 to listOf("company_code", "warehouse_code", "location_code").map { CellVal.Str(it) },
            0 to listOf(CellVal.Str(companyCode), CellVal.Str("WH01"), CellVal.Str("A-01-01")),
            0 to listOf(CellVal.Str(companyCode), CellVal.Str("WH01"), CellVal.Str("A-01-02")),
            0 to listOf(CellVal.Str(companyCode), CellVal.Str("WH01"), CellVal.Str("A-01-03")),
            0 to listOf(CellVal.Str(companyCode), CellVal.Str("WH02"), CellVal.Str("B-02-01")),
            0 to listOf(CellVal.Str(companyCode), CellVal.Str("WH02"), CellVal.Str("B-02-02"))
        )
        writeSimpleXlsx(output, listOf("Allowed_Locations" to rows))
    }

    private sealed class CellVal {
        data class Str(val value: String) : CellVal()
        data class Num(val value: Double) : CellVal()
    }

    private fun writeSimpleXlsx(output: OutputStream, sheets: List<Pair<String, List<Pair<Int, List<CellVal>>>>>) {
        ZipOutputStream(output).use { zos ->
            fun putText(name: String, text: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(text.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }

            val sheetOverrides = sheets.indices.joinToString("\n") { i ->
                """  <Override PartName="/xl/worksheets/sheet${i + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>"""
            }
            putText(
                "[Content_Types].xml",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
$sheetOverrides
</Types>"""
            )

            putText(
                "_rels/.rels",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""
            )

            val sheetEntriesXml = sheets.mapIndexed { idx, (name, _) ->
                """    <sheet name="${escapeXml(name.take(31))}" sheetId="${idx + 1}" r:id="rId${idx + 1}"/>"""
            }.joinToString("\n")
            putText(
                "xl/workbook.xml",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
$sheetEntriesXml
  </sheets>
</workbook>"""
            )

            val wbRelsXml = sheets.indices.joinToString("\n") { idx ->
                """  <Relationship Id="rId${idx + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet${idx + 1}.xml"/>"""
            }
            val styleRelId = sheets.size + 1
            putText(
                "xl/_rels/workbook.xml.rels",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
$wbRelsXml
  <Relationship Id="rId$styleRelId" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>"""
            )

            // Styles: 0=default, 1=Header(#1B4332), 2=OK(Green), 3=RECOUNTED(Orange), 4=UNCOUNTED(Blue), 5=CONFLICT(Red), 6=MANUAL(Purple)
            putText(
                "xl/styles.xml",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="2">
    <font><sz val="11"/><name val="Calibri"/></font>
    <font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>
  </fonts>
  <fills count="8">
    <fill><patternFill patternType="none"/></fill>
    <fill><patternFill patternType="gray125"/></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FF1B4332"/><bgColor indexed="64"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFDCFCE7"/><bgColor indexed="64"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFFFEDD5"/><bgColor indexed="64"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFDBEAFE"/><bgColor indexed="64"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFFEE2E2"/><bgColor indexed="64"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFEDE9FE"/><bgColor indexed="64"/></patternFill></fill>
  </fills>
  <borders count="2">
    <border><left/><right/><top/><bottom/><diagonal/></border>
    <border>
      <left style="thin"><color rgb="FFCBD5E1"/></left>
      <right style="thin"><color rgb="FFCBD5E1"/></right>
      <top style="thin"><color rgb="FFCBD5E1"/></top>
      <bottom style="thin"><color rgb="FFCBD5E1"/></bottom>
      <diagonal/>
    </border>
  </borders>
  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
  <cellXfs count="7">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1"/>
    <xf numFmtId="0" fontId="1" fillId="2" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
    <xf numFmtId="0" fontId="0" fillId="3" borderId="1" xfId="0" applyFill="1" applyBorder="1"/>
    <xf numFmtId="0" fontId="0" fillId="4" borderId="1" xfId="0" applyFill="1" applyBorder="1"/>
    <xf numFmtId="0" fontId="0" fillId="5" borderId="1" xfId="0" applyFill="1" applyBorder="1"/>
    <xf numFmtId="0" fontId="0" fillId="6" borderId="1" xfId="0" applyFill="1" applyBorder="1"/>
    <xf numFmtId="0" fontId="0" fillId="7" borderId="1" xfId="0" applyFill="1" applyBorder="1"/>
  </cellXfs>
  <cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>
</styleSheet>"""
            )

            sheets.forEachIndexed { idx, (_, sheetRows) ->
                val sb = StringBuilder()
                sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
                sb.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
                sb.append("""<sheetViews><sheetView rightToLeft="1" workbookViewId="0"/></sheetViews>""")
                val maxCols = sheetRows.maxOfOrNull { it.second.size } ?: 1
                sb.append("<cols>")
                for (c in 1..maxCols) {
                    val width = when {
                        maxCols == 2 && c == 1 -> 38
                        c == 5 || c == 10 || c == 25 -> 30
                        else -> 18
                    }
                    sb.append("""<col min="$c" max="$c" width="$width" customWidth="1"/>""")
                }
                sb.append("</cols><sheetData>")
                sheetRows.forEachIndexed { rIdx, (styleId, cells) ->
                    val rowNum = rIdx + 1
                    sb.append("""<row r="$rowNum">""")
                    cells.forEachIndexed { cIdx, cellVal ->
                        val ref = "${colIndexToLetter(cIdx)}$rowNum"
                        when (cellVal) {
                            is CellVal.Str -> {
                                sb.append("""<c r="$ref" s="$styleId" t="inlineStr"><is><t>${escapeXml(cellVal.value)}</t></is></c>""")
                            }
                            is CellVal.Num -> {
                                val numStr = if (cellVal.value % 1.0 == 0.0) {
                                    cellVal.value.toLong().toString()
                                } else {
                                    String.format(Locale.US, "%.3f", cellVal.value).trimEnd('0').trimEnd('.')
                                }
                                sb.append("""<c r="$ref" s="$styleId"><v>$numStr</v></c>""")
                            }
                        }
                    }
                    sb.append("</row>")
                }
                sb.append("</sheetData></worksheet>")
                putText("xl/worksheets/sheet${idx + 1}.xml", sb.toString())
            }
        }
    }

    private fun parseSharedStrings(xmlBytes: ByteArray): List<String> {
        val list = mutableListOf<String>()
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
        var inSi = false
        val current = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "si" -> { inSi = true; current.clear() }
                        "t" -> if (inSi) current.append(parser.nextText())
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "si") { inSi = false; list.add(current.toString()) }
                }
            }
            event = parser.next()
        }
        return list
    }

    private fun resolveSheetPaths(entries: Map<String, ByteArray>): Map<String, String> {
        val relMap = mutableMapOf<String, String>()
        findEntry(entries, "xl/_rels/workbook.xml.rels")?.let { bytes ->
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setInput(ByteArrayInputStream(bytes), "UTF-8")
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name == "Relationship") {
                    val id = parser.getAttributeValue(null, "Id")
                    val target = parser.getAttributeValue(null, "Target")
                    if (id != null && target != null) {
                        val cleaned = target.replace("\\", "/").removePrefix("../")
                        val normalized = when {
                            cleaned.startsWith("/") -> cleaned.drop(1)
                            cleaned.startsWith("xl/", ignoreCase = true) -> cleaned
                            else -> "xl/$cleaned"
                        }
                        relMap[id] = normalized
                    }
                }
                event = parser.next()
            }
        }

        val sheets = linkedMapOf<String, String>()
        findEntry(entries, "xl/workbook.xml")?.let { bytes ->
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setInput(ByteArrayInputStream(bytes), "UTF-8")
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name == "sheet") {
                    val name = parser.getAttributeValue(null, "name") ?: "Sheet"
                    var relId: String? = null
                    for (i in 0 until parser.attributeCount) {
                        val attr = parser.getAttributeName(i)
                        if ((attr == "r:id" || attr.endsWith(":id") || attr == "id") && attr != "sheetId") {
                            relId = parser.getAttributeValue(i)
                        }
                    }
                    val path = relId?.let { relMap[it] }
                    if (path != null) sheets[name] = path
                }
                event = parser.next()
            }
        }
        if (sheets.isEmpty()) {
            entries.keys.filter { it.startsWith("xl/worksheets/sheet", ignoreCase = true) && it.endsWith(".xml", ignoreCase = true) }
                .sorted()
                .forEachIndexed { idx, path -> sheets["Sheet${idx + 1}"] = path }
        }
        return sheets
    }

    private fun parseSheetRows(xmlBytes: ByteArray, sharedStrings: List<String>): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

        var currentRow: MutableList<String>? = null
        var currentColIdx = 0
        var currentCellType: String? = null
        val cellBuf = StringBuilder()

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "row" -> currentRow = mutableListOf()
                        "c" -> {
                            val ref = parser.getAttributeValue(null, "r")
                            currentColIdx = if (ref != null) cellRefToColIndex(ref) else (currentRow?.size ?: 0)
                            currentCellType = parser.getAttributeValue(null, "t")
                            cellBuf.clear()
                        }
                        "v" -> {
                            val raw = parser.nextText()
                            if (currentCellType == "s") {
                                cellBuf.append(raw.toIntOrNull()?.let { sharedStrings.getOrNull(it) } ?: "")
                            } else {
                                cellBuf.append(raw)
                            }
                        }
                        "t" -> {
                            if (currentCellType == "inlineStr") cellBuf.append(parser.nextText())
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        "c" -> {
                            val row = currentRow
                            if (row != null) {
                                while (row.size <= currentColIdx) row.add("")
                                row[currentColIdx] = cellBuf.toString()
                            }
                        }
                        "row" -> {
                            val row = currentRow
                            if (row != null && row.any { it.isNotBlank() }) rows.add(row)
                            currentRow = null
                        }
                    }
                }
            }
            event = parser.next()
        }
        return rows
    }

    private fun buildHeaderMap(headerRow: List<String>): Map<String, Int> {
        val map = mutableMapOf<String, Int>()
        headerRow.forEachIndexed { index, raw ->
            val norm = raw.removePrefix("\uFEFF").trim().lowercase(Locale.US).replace("\u200c", " ")
            if (norm.isNotBlank()) map[norm] = index
        }
        return map
    }

    private fun findCol(headerMap: Map<String, Int>, candidates: List<String>): Int {
        for (c in candidates) {
            val key = c.trim().lowercase(Locale.US).replace("\u200c", " ")
            headerMap[key]?.let { return it }
        }
        for (c in candidates) {
            val key = c.trim().lowercase(Locale.US).replace("\u200c", " ")
            headerMap.entries.firstOrNull { it.key.contains(key) }?.let { return it.value }
        }
        return -1
    }

    private fun cleanCode(raw: String?, maxLen: Int): String {
        val trimmed = normalizePersianDigits(raw?.trim().orEmpty())
        if (trimmed.isEmpty()) return ""
        val unSci = if (trimmed.contains("E", ignoreCase = true) && trimmed.matches(Regex("^[0-9]+(\\.[0-9]+)?[eE][+-]?[0-9]+$"))) {
            try { BigDecimal(trimmed).stripTrailingZeros().toPlainString() } catch (_: Exception) { trimmed }
        } else if (trimmed.endsWith(".0") && trimmed.dropLast(2).all { it.isDigit() }) {
            trimmed.dropLast(2)
        } else {
            trimmed
        }
        return unSci.take(maxLen)
    }

    private fun parseDoubleSafe(raw: String?): Double {
        if (raw.isNullOrBlank()) return 0.0
        val normalized = normalizePersianDigits(raw.trim()).replace(",", "")
        return normalized.toDoubleOrNull() ?: 0.0
    }

    fun normalizePersianDigits(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                in '۰'..'۹' -> sb.append(('0'.code + (ch.code - '۰'.code)).toChar())
                in '٠'..'٩' -> sb.append(('0'.code + (ch.code - '٠'.code)).toChar())
                '٫', '،' -> sb.append('.')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun cellRefToColIndex(ref: String): Int {
        var col = 0
        for (ch in ref) {
            if (ch in 'A'..'Z') col = col * 26 + (ch.code - 'A'.code + 1)
            else if (ch in 'a'..'z') col = col * 26 + (ch.code - 'a'.code + 1)
            else break
        }
        return (col - 1).coerceAtLeast(0)
    }

    private fun colIndexToLetter(index: Int): String {
        var n = index + 1
        val sb = StringBuilder()
        while (n > 0) {
            val rem = (n - 1) % 26
            sb.append(('A'.code + rem).toChar())
            n = (n - 1) / 26
        }
        return sb.reverse().toString()
    }

    private fun escapeXml(text: String): String {
        return text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }
}
