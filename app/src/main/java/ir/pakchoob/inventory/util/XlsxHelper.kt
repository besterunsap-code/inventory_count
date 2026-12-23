package ir.pakchoob.inventory.util

import ir.pakchoob.inventory.data.AllowedLocationEntity
import ir.pakchoob.inventory.data.CountLogEntity
import ir.pakchoob.inventory.data.InventoryDao
import ir.pakchoob.inventory.data.ItemConditions
import ir.pakchoob.inventory.data.MasterItemEntity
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

    // 1) Import Master Items (NO quantity required)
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

    // 2) Import Session Stock (Blind SAP Stock per Session)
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

        val existingMasterSet = existingMasters.map { it.companyCode.uppercase(Locale.US) to it.sapMaterialCode }.toSet()

        if (targetSheet != null) {
            findEntry(entries, targetSheet.value)?.let { xml ->
                val rows = parseSheetRows(xml, sharedStrings)
                if (rows.size >= 2) {
                    val hm = buildHeaderMap(rows[0])
                    val iComp = findCol(hm, listOf("company_code", "company", "شرکت", "کد شرکت"))
                    val iSess = findCol(hm, listOf("session_no", "inventory_no", "doc_no", "round", "شماره انبارگردانی", "کد انبارگردانی", "کد انبار گردانی", "شماره سند"))
                    val iSap = findCol(hm, listOf("sap_material_code", "sap_code", "material", "sap", "کد کالا sap", "کد کالا", "کد sap"))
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
                        val qty = parseDoubleSafe(row.getOrNull(iQty))
                        val uom = row.getOrNull(iUom)?.trim().orEmpty().ifBlank { "EA" }.take(20)
                        val wh = cleanCode(row.getOrNull(iWh), 20).uppercase(Locale.US)
                        val bin = cleanCode(row.getOrNull(iBin), 40)
                        val locMissing = bin.isNotBlank() && !isLocationAllowed(comp, wh, bin, existingAllowedLocations)

                        companies.add(comp)
                        sessions.add(comp to sess)
                        stocks.add(
                            SessionStockEntity(
                                companyCode = comp,
                                sessionNo = sess,
                                sapMaterialCode = sap,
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

        val combinedMasters = existingMasterSet + extraMasters.map { it.companyCode.uppercase(Locale.US) to it.sapMaterialCode }
        val missingInMaster = stocks.count { (it.companyCode.uppercase(Locale.US) to it.sapMaterialCode) !in combinedMasters }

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

    // Export Reconciliation XLSX (2 Sheets: Reconciliation + Summary)
    // Includes item_condition, note, full SAP leading zeros, and exact color highlights!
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
            "sap_material_code", "legacy_code", "description", "uom",
            "warehouse_code", "default_bin", "updated_warehouse", "updated_bin", "location_changed",
            "counted_qty", "expected_qty_sap", "variance",
            "item_condition", "note",
            "audit_status", "legacy_conflict_flag", "location_missing_flag", "match_source", "counted_at"
        )

        val masterMap = masterItems.associateBy { it.sapMaterialCode }
        val stockMap = sessionStocks.associateBy { it.sapMaterialCode }
        val logsBySap = logs.groupBy { it.sapMaterialCode }

        val sapList: List<String> = if (sessionStocks.isNotEmpty()) {
            (sessionStocks.map { it.sapMaterialCode } + logs.map { it.sapMaterialCode }).distinct()
        } else {
            (masterItems.map { it.sapMaterialCode } + logs.map { it.sapMaterialCode }).distinct()
        }

        val rows = mutableListOf<Pair<Int, List<CellVal>>>()
        rows.add(1 to headers.map { CellVal.Str(it) })

        var countOk = 0
        var countRecounted = 0
        var countUncounted = 0
        var countConflict = 0
        var countDamaged = 0
        var countScrap = 0
        var countLocChanged = 0

        for (sap in sapList) {
            val master = masterMap[sap]
            val stock = stockMap[sap]
            val itemLogs = logsBySap[sap].orEmpty()

            val legacy = master?.legacyCode.orEmpty()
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
                        CellVal.Str(companyCode),
                        CellVal.Str(sessionNo),
                        CellVal.Str(sessionDate),
                        CellVal.Str(deviceMac),
                        CellVal.Str(deviceUid),
                        CellVal.Str(""),
                        CellVal.Str(""),
                        CellVal.Str(sap),
                        CellVal.Str(legacy),
                        CellVal.Str(desc),
                        CellVal.Str(uom),
                        CellVal.Str(defWh),
                        CellVal.Str(defBin),
                        CellVal.Str(""),
                        CellVal.Str(""),
                        CellVal.Str("FALSE"),
                        CellVal.Str(""),
                        if (expectedQty != null) CellVal.Num(expectedQty) else CellVal.Str(""),
                        CellVal.Str(""),
                        CellVal.Str(""),
                        CellVal.Str(""),
                        CellVal.Str(statusText),
                        CellVal.Str(if (hasConflict) "TRUE" else "FALSE"),
                        CellVal.Str(if (locMissing) "TRUE" else "FALSE"),
                        CellVal.Str(""),
                        CellVal.Str("")
                    )
                )
            } else {
                val isRecounted = itemLogs.size > 1
                if (isRecounted) countRecounted++ else countOk++
                for (log in itemLogs) {
                    val rowConflict = hasConflict || log.legacyConflictFlag
                    if (rowConflict) countConflict++
                    if (log.locationChanged) countLocChanged++
                    if (log.conditionStatus == ItemConditions.DAMAGED) countDamaged++
                    if (log.conditionStatus == ItemConditions.SCRAP) countScrap++

                    val style = when {
                        rowConflict -> 5
                        isRecounted -> 3
                        else -> 2
                    }
                    val statusText = when {
                        rowConflict && isRecounted -> "RECOUNTED | LEGACY_CONFLICT"
                        rowConflict -> "OK | LEGACY_CONFLICT"
                        isRecounted -> "RECOUNTED"
                        else -> "OK"
                    }
                    val countedCell = if (log.countedQty != null) CellVal.Num(log.countedQty) else CellVal.Str("")
                    val expectedCell = if (expectedQty != null) CellVal.Num(expectedQty) else CellVal.Str("")
                    val varianceCell = if (log.countedQty != null && expectedQty != null) {
                        CellVal.Num(log.countedQty - expectedQty)
                    } else {
                        CellVal.Str("")
                    }

                    rows.add(
                        style to listOf(
                            CellVal.Str(log.companyCode),
                            CellVal.Str(log.sessionNo),
                            CellVal.Str(log.sessionDate),
                            CellVal.Str(log.deviceMac),
                            CellVal.Str(log.deviceUid),
                            CellVal.Str(log.operatorUsername),
                            CellVal.Str(log.operatorName),
                            CellVal.Str(log.sapMaterialCode),
                            CellVal.Str(log.legacyCode.ifBlank { legacy }),
                            CellVal.Str(log.description.ifBlank { desc }),
                            CellVal.Str(log.uom.ifBlank { uom }),
                            CellVal.Str(log.originalWarehouse.ifBlank { defWh }),
                            CellVal.Str(log.originalLocation.ifBlank { defBin }),
                            CellVal.Str(log.updatedWarehouse),
                            CellVal.Str(log.updatedLocation),
                            CellVal.Str(if (log.locationChanged) "TRUE" else "FALSE"),
                            countedCell,
                            expectedCell,
                            varianceCell,
                            CellVal.Str(ItemConditions.exportLabel(log.conditionStatus)),
                            CellVal.Str(log.note),
                            CellVal.Str(statusText),
                            CellVal.Str(if (rowConflict) "TRUE" else "FALSE"),
                            CellVal.Str(if (locMissing || log.locationMissingFlag) "TRUE" else "FALSE"),
                            CellVal.Str(log.matchSource),
                            CellVal.Str(log.countedAt)
                        )
                    )
                }
            }
        }

        // Sheet 2: Executive Summary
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
            5 to listOf(CellVal.Str("ردیف‌های دارای تداخل کد قدیم (قرمز)"), CellVal.Num(countConflict.toDouble())),
            0 to listOf(CellVal.Str("تعداد کل ردیف‌های ثبت‌شده"), CellVal.Num(logs.size.toDouble())),
            0 to listOf(CellVal.Str("موارد اصلاح محل قرارگیری"), CellVal.Num(countLocChanged.toDouble())),
            0 to listOf(CellVal.Str("موارد آسیب‌دیده (DAMAGED)"), CellVal.Num(countDamaged.toDouble())),
            0 to listOf(CellVal.Str("موارد ضایعات (SCRAP)"), CellVal.Num(countScrap.toDouble()))
        )

        writeSimpleXlsx(output, listOf("Reconciliation" to rows, "Summary" to summaryRows))
    }

    // Full Company Backup across all sessions
    fun exportCompanyBackupWorkbook(
        output: OutputStream,
        companyCode: String,
        allLogs: List<CountLogEntity>
    ) {
        val headers = listOf(
            "company_code", "session_no", "session_date", "device_mac", "device_uid",
            "operator_username", "operator_name", "sap_material_code", "legacy_code",
            "description", "uom", "original_wh", "original_bin", "updated_wh", "updated_bin",
            "location_changed", "counted_qty", "item_condition", "note", "counted_at"
        )
        val rows = mutableListOf<Pair<Int, List<CellVal>>>()
        rows.add(1 to headers.map { CellVal.Str(it) })
        for (log in allLogs) {
            rows.add(
                0 to listOf(
                    CellVal.Str(log.companyCode),
                    CellVal.Str(log.sessionNo),
                    CellVal.Str(log.sessionDate),
                    CellVal.Str(log.deviceMac),
                    CellVal.Str(log.deviceUid),
                    CellVal.Str(log.operatorUsername),
                    CellVal.Str(log.operatorName),
                    CellVal.Str(log.sapMaterialCode),
                    CellVal.Str(log.legacyCode),
                    CellVal.Str(log.description),
                    CellVal.Str(log.uom),
                    CellVal.Str(log.originalWarehouse),
                    CellVal.Str(log.originalLocation),
                    CellVal.Str(log.updatedWarehouse),
                    CellVal.Str(log.updatedLocation),
                    CellVal.Str(if (log.locationChanged) "TRUE" else "FALSE"),
                    if (log.countedQty != null) CellVal.Num(log.countedQty) else CellVal.Str(""),
                    CellVal.Str(ItemConditions.exportLabel(log.conditionStatus)),
                    CellVal.Str(log.note),
                    CellVal.Str(log.countedAt)
                )
            )
        }
        writeSimpleXlsx(output, listOf("Full_Backup_${companyCode}" to rows))
    }

    fun exportMasterTemplate(output: OutputStream, companyCode: String) {
        val rows = listOf(
            1 to listOf("company_code", "sap_material_code", "legacy_code", "description", "uom", "warehouse_code", "default_bin_location").map { CellVal.Str(it) },
            0 to listOf(CellVal.Str(companyCode), CellVal.Str("0000000010000421"), CellVal.Str("OLD-9912"), CellVal.Str("ورق MDF 16 میل سفید صابونی پاک چوب"), CellVal.Str("SHEET"), CellVal.Str("WH01"), CellVal.Str("A-01-01")),
            0 to listOf(CellVal.Str(companyCode), CellVal.Str("0000000010000885"), CellVal.Str("OLD-9912"), CellVal.Str("ورق MDF 16 میل گردویی آنتیک پاک چوب"), CellVal.Str("SHEET"), CellVal.Str("WH01"), CellVal.Str("A-01-02")),
            0 to listOf(CellVal.Str(companyCode), CellVal.Str("0000000010001200"), CellVal.Str("OLD-4410"), CellVal.Str("چسب گرانول لبه چسبان 25 کیلویی"), CellVal.Str("KG"), CellVal.Str("WH02"), CellVal.Str("B-02-01"))
        )
        writeSimpleXlsx(output, listOf("Master_Items" to rows))
    }

    fun exportSessionStockTemplate(output: OutputStream, companyCode: String, sessionNo: String) {
        val rows = listOf(
            1 to listOf("company_code", "session_no", "sap_material_code", "expected_qty", "uom", "warehouse_code", "default_bin_location").map { CellVal.Str(it) },
            0 to listOf(CellVal.Str(companyCode), CellVal.Str(sessionNo), CellVal.Str("0000000010000421"), CellVal.Num(120.0), CellVal.Str("SHEET"), CellVal.Str("WH01"), CellVal.Str("A-01-01")),
            0 to listOf(CellVal.Str(companyCode), CellVal.Str(sessionNo), CellVal.Str("0000000010000885"), CellVal.Num(85.5), CellVal.Str("SHEET"), CellVal.Str("WH01"), CellVal.Str("A-01-02")),
            0 to listOf(CellVal.Str(companyCode), CellVal.Str(sessionNo), CellVal.Str("0000000010001200"), CellVal.Num(250.25), CellVal.Str("KG"), CellVal.Str("WH02"), CellVal.Str("B-02-01"))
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

            // Style 1 uses exact Pak Choob brand teal-green (#469080 -> darker header #2F6E61)
            putText(
                "xl/styles.xml",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="2">
    <font><sz val="11"/><name val="Calibri"/></font>
    <font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>
  </fonts>
  <fills count="7">
    <fill><patternFill patternType="none"/></fill>
    <fill><patternFill patternType="gray125"/></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FF2F6E61"/><bgColor indexed="64"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFDCFCE7"/><bgColor indexed="64"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFFFEDD5"/><bgColor indexed="64"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFDBEAFE"/><bgColor indexed="64"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFFEE2E2"/><bgColor indexed="64"/></patternFill></fill>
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
  <cellXfs count="6">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1"/>
    <xf numFmtId="0" fontId="1" fillId="2" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
    <xf numFmtId="0" fontId="0" fillId="3" borderId="1" xfId="0" applyFill="1" applyBorder="1"/>
    <xf numFmtId="0" fontId="0" fillId="4" borderId="1" xfId="0" applyFill="1" applyBorder="1"/>
    <xf numFmtId="0" fontId="0" fillId="5" borderId="1" xfId="0" applyFill="1" applyBorder="1"/>
    <xf numFmtId="0" fontId="0" fillId="6" borderId="1" xfId="0" applyFill="1" applyBorder="1"/>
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
                        maxCols == 2 && c == 1 -> 34
                        c == 10 || c == 21 -> 32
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
                        "si" -> {
                            inSi = true
                            current.clear()
                        }
                        "t" -> if (inSi) {
                            current.append(parser.nextText())
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "si") {
                        inSi = false
                        list.add(current.toString())
                    }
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
                            if (currentCellType == "inlineStr") {
                                cellBuf.append(parser.nextText())
                            }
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
                            if (row != null && row.any { it.isNotBlank() }) {
                                rows.add(row)
                            }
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
            try {
                BigDecimal(trimmed).stripTrailingZeros().toPlainString()
            } catch (_: Exception) {
                trimmed
            }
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
            if (ch in 'A'..'Z') {
                col = col * 26 + (ch.code - 'A'.code + 1)
            } else if (ch in 'a'..'z') {
                col = col * 26 + (ch.code - 'a'.code + 1)
            } else break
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
