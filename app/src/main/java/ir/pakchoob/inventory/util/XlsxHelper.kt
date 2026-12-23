package ir.pakchoob.inventory.util

import ir.pakchoob.inventory.data.AllowedLocationEntity
import ir.pakchoob.inventory.data.CountLogEntity
import ir.pakchoob.inventory.data.MasterItemEntity
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ImportResult(
    val items: List<MasterItemEntity>,
    val locations: List<AllowedLocationEntity>,
    val detectedCompanies: Set<String>,
    val conflictCount: Int
)

object XlsxHelper {

    fun importWorkbook(input: InputStream, defaultCompanyCode: String): ImportResult {
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    entries[entry.name] = zis.readBytes()
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val sharedStrings = entries["xl/sharedStrings.xml"]?.let { parseSharedStrings(it) } ?: emptyList()
        val sheetPaths = resolveSheetPaths(entries)

        val masterSheetEntry = sheetPaths.entries.firstOrNull {
            it.key.equals("Master_Items", ignoreCase = true) ||
                it.key.contains("master", ignoreCase = true) ||
                it.key.contains("item", ignoreCase = true) ||
                it.key.contains("کالا")
        } ?: sheetPaths.entries.firstOrNull()

        val locSheetEntry = sheetPaths.entries.firstOrNull {
            it.key.equals("Allowed_Locations", ignoreCase = true) ||
                it.key.contains("location", ignoreCase = true) ||
                it.key.contains("bin", ignoreCase = true) ||
                it.key.contains("محل") ||
                it.key.contains("قفسه")
        }

        val companies = mutableSetOf<String>()
        val rawItems = mutableListOf<MasterItemEntity>()

        if (masterSheetEntry != null) {
            val xmlBytes = entries[masterSheetEntry.value]
            if (xmlBytes != null) {
                val rows = parseSheetRows(xmlBytes, sharedStrings)
                if (rows.size >= 2) {
                    val headerMap = buildHeaderMap(rows[0])
                    val idxCompany = findCol(headerMap, listOf("company_code", "company", "شرکت", "کد شرکت"))
                    val idxSap = findCol(headerMap, listOf("sap_material_code", "sap_code", "material", "sap", "کد کالا", "کد sap"))
                    val idxLegacy = findCol(headerMap, listOf("legacy_code", "old_code", "legacy", "کد قدیم"))
                    val idxDesc = findCol(headerMap, listOf("description", "desc", "material_desc", "شرح کالا", "شرح"))
                    val idxBin = findCol(headerMap, listOf("default_bin_location", "bin", "location", "location_code", "محل قرارگیری", "محل قرار گیری", "قفسه"))
                    val idxUom = findCol(headerMap, listOf("uom", "unit", "واحد", "واحد اندازه گیری", "واحد اندازه‌گیری"))
                    val idxExpected = findCol(headerMap, listOf("expected_qty", "system_qty", "book_qty", "stock", "موجودی", "موجودی سیستم"))

                    for (r in 1 until rows.size) {
                        val row = rows[r]
                        val sap = cleanCode(row.getOrNull(idxSap))
                        if (sap.isBlank()) continue
                        val comp = cleanCode(row.getOrNull(idxCompany)).ifBlank { defaultCompanyCode.uppercase(Locale.US) }
                        val legacy = cleanCode(row.getOrNull(idxLegacy))
                        val desc = row.getOrNull(idxDesc)?.trim().orEmpty()
                        val bin = cleanCode(row.getOrNull(idxBin))
                        val uom = row.getOrNull(idxUom)?.trim().orEmpty().ifBlank { "EA" }
                        val expected = parseDoubleSafe(row.getOrNull(idxExpected))

                        companies.add(comp)
                        rawItems.add(
                            MasterItemEntity(
                                companyCode = comp,
                                sapMaterialCode = sap,
                                legacyCode = legacy,
                                description = desc,
                                uom = uom,
                                defaultBinLocation = bin,
                                expectedQty = expected,
                                legacyConflict = false
                            )
                        )
                    }
                }
            }
        }

        // Detect legacy code conflicts per company (same legacyCode -> >1 distinct sapMaterialCode)
        val conflictKeys = rawItems
            .filter { it.legacyCode.isNotBlank() }
            .groupBy { it.companyCode to it.legacyCode }
            .filterValues { group -> group.map { it.sapMaterialCode }.distinct().size > 1 }
            .keys

        val finalItems = rawItems.map { item ->
            val hasConflict = item.legacyCode.isNotBlank() && (item.companyCode to item.legacyCode) in conflictKeys
            item.copy(legacyConflict = hasConflict)
        }

        // Parse Allowed Locations sheet if present
        val locations = mutableListOf<AllowedLocationEntity>()
        if (locSheetEntry != null) {
            val xmlBytes = entries[locSheetEntry.value]
            if (xmlBytes != null) {
                val rows = parseSheetRows(xmlBytes, sharedStrings)
                if (rows.size >= 2) {
                    val headerMap = buildHeaderMap(rows[0])
                    val idxCompany = findCol(headerMap, listOf("company_code", "company", "شرکت", "کد شرکت"))
                    val idxLoc = findCol(headerMap, listOf("location_code", "bin", "location", "محل قرارگیری", "محل قرار گیری", "کد محل"))
                    val idxZone = findCol(headerMap, listOf("zone", "area", "بخش", "زون"))
                    val idxActive = findCol(headerMap, listOf("is_active", "active", "فعال"))

                    for (r in 1 until rows.size) {
                        val row = rows[r]
                        val locCode = cleanCode(row.getOrNull(idxLoc))
                        if (locCode.isBlank()) continue
                        val comp = cleanCode(row.getOrNull(idxCompany)).ifBlank { defaultCompanyCode.uppercase(Locale.US) }
                        val zone = row.getOrNull(idxZone)?.trim().orEmpty()
                        val activeStr = row.getOrNull(idxActive)?.trim().orEmpty()
                        val isActive = activeStr.isBlank() || !activeStr.equals("false", ignoreCase = true) && activeStr != "0"
                        companies.add(comp)
                        locations.add(
                            AllowedLocationEntity(
                                companyCode = comp,
                                locationCode = locCode,
                                zone = zone,
                                isActive = isActive
                            )
                        )
                    }
                }
            }
        }

        return ImportResult(
            items = finalItems,
            locations = locations,
            detectedCompanies = companies,
            conflictCount = finalItems.count { it.legacyConflict }
        )
    }

    fun importLocationsOnly(input: InputStream, defaultCompanyCode: String): List<AllowedLocationEntity> {
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) entries[entry.name] = zis.readBytes()
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        val sharedStrings = entries["xl/sharedStrings.xml"]?.let { parseSharedStrings(it) } ?: emptyList()
        val sheetPaths = resolveSheetPaths(entries)
        val firstSheet = sheetPaths.entries.firstOrNull {
            it.key.contains("location", ignoreCase = true) || it.key.contains("محل")
        } ?: sheetPaths.entries.firstOrNull() ?: return emptyList()

        val xmlBytes = entries[firstSheet.value] ?: return emptyList()
        val rows = parseSheetRows(xmlBytes, sharedStrings)
        if (rows.size < 2) return emptyList()

        val headerMap = buildHeaderMap(rows[0])
        val idxCompany = findCol(headerMap, listOf("company_code", "company", "شرکت", "کد شرکت"))
        val idxLoc = findCol(headerMap, listOf("location_code", "bin", "location", "محل قرارگیری", "محل قرار گیری", "کد محل"))
        val idxZone = findCol(headerMap, listOf("zone", "area", "بخش", "زون"))

        val result = mutableListOf<AllowedLocationEntity>()
        for (r in 1 until rows.size) {
            val row = rows[r]
            val loc = cleanCode(row.getOrNull(if (idxLoc >= 0) idxLoc else 0))
            if (loc.isBlank()) continue
            val comp = cleanCode(row.getOrNull(idxCompany)).ifBlank { defaultCompanyCode.uppercase(Locale.US) }
            val zone = row.getOrNull(idxZone)?.trim().orEmpty()
            result.add(AllowedLocationEntity(companyCode = comp, locationCode = loc, zone = zone, isActive = true))
        }
        return result
    }

    // Export Reconciliation XLSX with exact color highlights:
    // Style 1: Header (Dark Green #1B4332, white bold)
    // Style 2: OK (Green #DCFCE7)
    // Style 3: RECOUNTED (Orange #FFEDD5)
    // Style 4: UNCOUNTED (Blue #DBEAFE)
    // Style 5: LEGACY_CONFLICT (Red #FEE2E2)
    fun exportReconciliationWorkbook(
        output: OutputStream,
        companyCode: String,
        sessionNo: String,
        sessionDate: String,
        deviceMac: String,
        deviceUid: String,
        masterItems: List<MasterItemEntity>,
        logs: List<CountLogEntity>
    ) {
        val headers = listOf(
            "company_code", "session_no", "session_date", "device_mac", "device_uid",
            "operator_name", "sap_material_code", "legacy_code", "description", "uom",
            "default_bin", "updated_bin", "location_changed", "counted_qty",
            "expected_qty_blind", "variance", "audit_status", "legacy_conflict_flag",
            "match_source", "counted_at"
        )

        val logsBySap = logs.groupBy { it.sapMaterialCode }
        val rows = mutableListOf<Pair<Int, List<CellVal>>>()

        // Header row (style 1)
        rows.add(1 to headers.map { CellVal.Str(it) })

        for (item in masterItems) {
            val itemLogs = logsBySap[item.sapMaterialCode].orEmpty()
            if (itemLogs.isEmpty()) {
                val style = if (item.legacyConflict) 5 else 4
                val statusText = if (item.legacyConflict) "UNCOUNTED | LEGACY_CONFLICT" else "UNCOUNTED"
                rows.add(
                    style to listOf(
                        CellVal.Str(companyCode),
                        CellVal.Str(sessionNo),
                        CellVal.Str(sessionDate),
                        CellVal.Str(deviceMac),
                        CellVal.Str(deviceUid),
                        CellVal.Str(""),
                        CellVal.Str(item.sapMaterialCode),
                        CellVal.Str(item.legacyCode),
                        CellVal.Str(item.description),
                        CellVal.Str(item.uom),
                        CellVal.Str(item.defaultBinLocation),
                        CellVal.Str(""),
                        CellVal.Str("FALSE"),
                        CellVal.Str(""),
                        CellVal.Num(item.expectedQty),
                        CellVal.Str(""),
                        CellVal.Str(statusText),
                        CellVal.Str(if (item.legacyConflict) "TRUE" else "FALSE"),
                        CellVal.Str(""),
                        CellVal.Str("")
                    )
                )
            } else {
                val isRecounted = itemLogs.size > 1
                for (log in itemLogs) {
                    val hasConflict = item.legacyConflict || log.legacyConflictFlag
                    val style = when {
                        hasConflict -> 5
                        isRecounted -> 3
                        else -> 2
                    }
                    val statusText = when {
                        hasConflict && isRecounted -> "RECOUNTED | LEGACY_CONFLICT"
                        hasConflict -> "OK | LEGACY_CONFLICT"
                        isRecounted -> "RECOUNTED"
                        else -> "OK"
                    }
                    val varianceCell = if (log.countedQty != null) {
                        CellVal.Num(log.countedQty - item.expectedQty)
                    } else {
                        CellVal.Str("")
                    }
                    val countedCell = if (log.countedQty != null) {
                        CellVal.Num(log.countedQty)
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
                            CellVal.Str(log.operatorName),
                            CellVal.Str(log.sapMaterialCode),
                            CellVal.Str(log.legacyCode),
                            CellVal.Str(log.description),
                            CellVal.Str(log.uom),
                            CellVal.Str(log.originalLocation),
                            CellVal.Str(log.updatedLocation),
                            CellVal.Str(if (log.locationChanged) "TRUE" else "FALSE"),
                            countedCell,
                            CellVal.Num(item.expectedQty),
                            varianceCell,
                            CellVal.Str(statusText),
                            CellVal.Str(if (hasConflict) "TRUE" else "FALSE"),
                            CellVal.Str(log.matchSource),
                            CellVal.Str(log.countedAt)
                        )
                    )
                }
            }
        }

        writeSimpleXlsx(output, listOf("Reconciliation" to rows))
    }

    fun exportSampleTemplate(output: OutputStream, companyCode: String) {
        val masterRows = listOf(
            1 to listOf("company_code", "sap_material_code", "legacy_code", "description", "default_bin_location", "uom", "expected_qty").map { CellVal.Str(it) },
            0 to listOf(CellVal.Str(companyCode), CellVal.Str("0010000421"), CellVal.Str("OLD-9912"), CellVal.Str("ورق MDF 16 میل سفید پاک چوب"), CellVal.Str("A-01-01"), CellVal.Str("SHEET"), CellVal.Num(120.0)),
            0 to listOf(CellVal.Str(companyCode), CellVal.Str("0010000885"), CellVal.Str("OLD-9912"), CellVal.Str("ورق MDF 16 میل گردویی پاک چوب"), CellVal.Str("A-01-02"), CellVal.Str("SHEET"), CellVal.Num(85.5)),
            0 to listOf(CellVal.Str(companyCode), CellVal.Str("0010001200"), CellVal.Str("OLD-4410"), CellVal.Str("چسب گرانول لبه چسبان 25 کیلویی"), CellVal.Str("B-02-01"), CellVal.Str("KG"), CellVal.Num(250.0))
        )
        val locRows = listOf(
            1 to listOf("company_code", "location_code", "zone", "is_active").map { CellVal.Str(it) },
            0 to listOf(CellVal.Str(companyCode), CellVal.Str("A-01-01"), CellVal.Str("سالن A"), CellVal.Str("TRUE")),
            0 to listOf(CellVal.Str(companyCode), CellVal.Str("A-01-02"), CellVal.Str("سالن A"), CellVal.Str("TRUE")),
            0 to listOf(CellVal.Str(companyCode), CellVal.Str("B-02-01"), CellVal.Str("سالن B"), CellVal.Str("TRUE")),
            0 to listOf(CellVal.Str(companyCode), CellVal.Str("B-02-02"), CellVal.Str("سالن B"), CellVal.Str("TRUE"))
        )
        writeSimpleXlsx(output, listOf("Master_Items" to masterRows, "Allowed_Locations" to locRows))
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

            val sheetOverrides = sheets.indices.joinToString("
") { i ->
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
                """    <sheet name="${escapeXml(name)}" sheetId="${idx + 1}" r:id="rId${idx + 1}"/>"""
            }.joinToString("
")
            putText(
                "xl/workbook.xml",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
$sheetEntriesXml
  </sheets>
</workbook>"""
            )

            val wbRelsXml = sheets.indices.joinToString("
") { idx ->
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

            // Styles: 0=default, 1=header(#1B4332), 2=OK(#DCFCE7), 3=RECOUNTED(#FFEDD5), 4=UNCOUNTED(#DBEAFE), 5=CONFLICT(#FEE2E2)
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
    <fill><patternFill patternType="solid"><fgColor rgb="FF1B4332"/><bgColor indexed="64"/></patternFill></fill>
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
                    val width = if (c == 9) 34 else 18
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
        entries["xl/_rels/workbook.xml.rels"]?.let { bytes ->
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setInput(ByteArrayInputStream(bytes), "UTF-8")
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name == "Relationship") {
                    val id = parser.getAttributeValue(null, "Id")
                    val target = parser.getAttributeValue(null, "Target")
                    if (id != null && target != null) {
                        val normalized = if (target.startsWith("/")) target.drop(1)
                        else if (target.startsWith("xl/")) target
                        else "xl/$target"
                        relMap[id] = normalized
                    }
                }
                event = parser.next()
            }
        }

        val sheets = linkedMapOf<String, String>()
        entries["xl/workbook.xml"]?.let { bytes ->
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setInput(ByteArrayInputStream(bytes), "UTF-8")
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name == "sheet") {
                    val name = parser.getAttributeValue(null, "name") ?: "Sheet"
                    var relId: String? = null
                    for (i in 0 until parser.attributeCount) {
                        if (parser.getAttributeName(i).endsWith("id") && parser.getAttributeName(i) != "sheetId") {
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
            entries.keys.filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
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
        var cellValue = ""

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
                            cellValue = ""
                        }
                        "v" -> {
                            val raw = parser.nextText()
                            cellValue = if (currentCellType == "s") {
                                raw.toIntOrNull()?.let { sharedStrings.getOrNull(it) } ?: ""
                            } else {
                                raw
                            }
                        }
                        "t" -> {
                            if (currentCellType == "inlineStr") {
                                cellValue += parser.nextText()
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
                                row[currentColIdx] = cellValue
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
            val norm = raw.trim().lowercase(Locale.US).replace("‌", " ")
            if (norm.isNotBlank()) map[norm] = index
        }
        return map
    }

    private fun findCol(headerMap: Map<String, Int>, candidates: List<String>): Int {
        for (c in candidates) {
            val key = c.trim().lowercase(Locale.US).replace("‌", " ")
            headerMap[key]?.let { return it }
        }
        for (c in candidates) {
            val key = c.trim().lowercase(Locale.US).replace("‌", " ")
            headerMap.entries.firstOrNull { it.key.contains(key) }?.let { return it.value }
        }
        return -1
    }

    private fun cleanCode(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.endsWith(".0") && trimmed.dropLast(2).all { it.isDigit() }) {
            return trimmed.dropLast(2)
        }
        return trimmed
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
            .replace(""", "&quot;")
            .replace("'", "&apos;")
    }
}
