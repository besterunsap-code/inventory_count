package ir.pakchoob.inventory

import ir.pakchoob.inventory.data.MasterItemEntity
import ir.pakchoob.inventory.data.SessionStockEntity
import ir.pakchoob.inventory.util.AppPrefs
import ir.pakchoob.inventory.util.InventoryEngine
import ir.pakchoob.inventory.util.QtyCheckLevel
import org.junit.Assert.*
import org.junit.Test

class InventoryV41TestSuite {

    private fun sampleMasters(): List<MasterItemEntity> = listOf(
        // Base material 100 in Master WITHOUT Valuation (real SAP MARA/MAKT scenario!)
        MasterItemEntity(
            id = 1,
            companyCode = "CO01",
            sapMaterialCode = "0000000000000100",
            sapNormalizedCode = "100",
            legacyCode = "OLD-100",
            description = "ورق MDF 16 میل سفید صابونی پاک چوب",
            valuationType = "",
            batchNo = "",
            uom = "SHEET",
            warehouseCode = "WH01",
            defaultBinLocation = "A-01-01"
        ),
        MasterItemEntity(
            id = 2,
            companyCode = "CO01",
            sapMaterialCode = "0000000010000885",
            sapNormalizedCode = "10000885",
            legacyCode = "OLD-9912",
            description = "ورق MDF 16 میل گردویی آنتیک",
            valuationType = "NEW",
            batchNo = "B-01",
            uom = "SHEET",
            warehouseCode = "WH01",
            defaultBinLocation = "A-01-02",
            legacyConflict = true
        ),
        MasterItemEntity(
            id = 3,
            companyCode = "CO01",
            sapMaterialCode = "0000000010000999",
            sapNormalizedCode = "10000999",
            legacyCode = "OLD-9912",
            description = "ورق MDF 18 میل گردویی آنتیک",
            valuationType = "NEW",
            batchNo = "",
            uom = "SHEET",
            warehouseCode = "WH01",
            defaultBinLocation = "A-01-03",
            legacyConflict = true
        )
    )

    private fun sampleSessionStocks(): List<SessionStockEntity> = listOf(
        // SAP code 100 split into NEW (qty 10) and BROKEN (qty 150) inside Session Stock!
        SessionStockEntity(
            id = 10,
            companyCode = "CO01",
            sessionNo = "1405-01",
            sapMaterialCode = "0000000000000100",
            legacyCode = "",
            valuationType = "NEW",
            batchNo = "B-1405-01",
            expectedQty = 10.0,
            uom = "SHEET",
            warehouseCode = "WH01",
            binLocation = "A-01-01"
        ),
        SessionStockEntity(
            id = 11,
            companyCode = "CO01",
            sessionNo = "1405-01",
            sapMaterialCode = "0000000000000100",
            legacyCode = "",
            valuationType = "BROKEN",
            batchNo = "B-1405-02",
            expectedQty = 150.0,
            uom = "SHEET",
            warehouseCode = "WH01",
            binLocation = "A-01-02"
        )
    )

    // Scenario 1: Split Valuation (NEW + BROKEN) MUST appear during inventory counting even if Master has only 1 base row
    @Test
    fun test01_splitValuationAppearsInCountCatalogAndInheritsLegacyCode() {
        val catalog = InventoryEngine.buildCountableItems(sampleMasters(), sampleSessionStocks())
        val items100 = catalog.filter { it.sapNormalizedCode == "100" }
        assertEquals("Code 100 must show 2 valuation rows (NEW & BROKEN)", 2, items100.size)
        val vals = items100.map { it.valuationType }.toSet()
        assertTrue("Must contain NEW", "NEW" in vals)
        assertTrue("Must contain BROKEN", "BROKEN" in vals)
        // Both must inherit legacyCode OLD-100 and description from Master!
        assertTrue(items100.all { it.legacyCode == "OLD-100" })
        assertTrue(items100.all { it.description.contains("MDF") })
    }

    // Scenario 2: Very large number triggers WARN_ABNORMAL above threshold (1000)
    @Test
    fun test02_abnormalQtyThresholdWarning() {
        val okRes = InventoryEngine.evaluateQuantityAnomaly(250.0, 1000.0, 200.0)
        assertEquals(QtyCheckLevel.OK, okRes.level)

        val warnRes = InventoryEngine.evaluateQuantityAnomaly(5000.0, 1000.0, 200.0)
        assertEquals(QtyCheckLevel.WARN_ABNORMAL, warnRes.level)
        assertTrue(warnRes.message.isNotBlank())
    }

    // Scenario 3: Blind Ratio Guard warns on unusual jump (e.g. expected 10, typed 120) WITHOUT revealing expectedQty!
    @Test
    fun test03_blindRatioAnomalyGuardNeverRevealsExpectedStock() {
        val warnRes = InventoryEngine.evaluateQuantityAnomaly(120.0, 1000.0, 10.0)
        assertEquals(QtyCheckLevel.WARN_ABNORMAL, warnRes.level)
        assertFalse("Warning must NEVER reveal expected stock '10'", warnRes.message.contains("10"))
    }

    // Scenario 4: Astronomically huge number (> 1 billion) is blocked as ERROR_TOO_LARGE
    @Test
    fun test04_astronomicalNumberIsBlocked() {
        val errRes = InventoryEngine.evaluateQuantityAnomaly(9_999_999_999.0, 1000.0, null)
        assertEquals(QtyCheckLevel.ERROR_TOO_LARGE, errRes.level)
    }

    // Scenario 5: Delete Row PIN 125 verification (exact, Persian digits, wrong PIN rejected)
    @Test
    fun test05_deleteRowPinRequires125() {
        assertTrue("PIN 125 must pass", InventoryEngine.verifyDeleteRowPin("125"))
        assertTrue("Persian PIN ۱۲۵ must pass", InventoryEngine.verifyDeleteRowPin("۱۲۵"))
        assertFalse("Empty PIN must fail", InventoryEngine.verifyDeleteRowPin(""))
        assertFalse("Wrong PIN 124 must fail", InventoryEngine.verifyDeleteRowPin("124"))
        assertFalse("Admin PIN must not bypass delete PIN", InventoryEngine.verifyDeleteRowPin("09127699883"))
    }

    // Scenario 6: Quantity input starts empty & prevents "0 -> 05/50" bug
    @Test
    fun test06_qtySanitizerPreventsDefaultZeroBug() {
        assertEquals("5", InventoryEngine.sanitizeQtyInput("", "5"))
        assertEquals("5", InventoryEngine.sanitizeQtyInput("0", "05"))
        assertEquals("0", InventoryEngine.sanitizeQtyInput("", "0"))
        assertEquals("0.5", InventoryEngine.sanitizeQtyInput("0.", "0.5"))
        assertEquals("12.25", InventoryEngine.sanitizeQtyInput("12.2", "۱۲٫۲۵"))
        assertNull("Invalid letters rejected", InventoryEngine.sanitizeQtyInput("5", "5a"))
    }

    // Scenario 7: Partial substring search on SAP code (middle / end digits & Persian digits)
    @Test
    fun test07_partialSearchBySapCodeSubstring() {
        val catalog = InventoryEngine.buildCountableItems(sampleMasters(), sampleSessionStocks())
        val res1 = InventoryEngine.searchCountableItems(catalog, "885")
        assertEquals(1, res1.size)
        assertEquals("10000885", res1.first().sapNormalizedCode)

        val resPersian = InventoryEngine.searchCountableItems(catalog, "۹۹۹")
        assertEquals(1, resPersian.size)
        assertEquals("10000999", resPersian.first().sapNormalizedCode)
    }

    // Scenario 8: Partial substring search on Legacy code (ignoring dashes/case/Persian digits)
    @Test
    fun test08_partialSearchByLegacyCodeSubstring() {
        val catalog = InventoryEngine.buildCountableItems(sampleMasters(), sampleSessionStocks())
        val res1 = InventoryEngine.searchCountableItems(catalog, "9912")
        assertEquals("Both conflicting SAP items for OLD-9912 must appear", 2, res1.size)

        val resNoDash = InventoryEngine.searchCountableItems(catalog, "old100")
        assertEquals("Both NEW & BROKEN valuations of OLD-100 must appear", 2, resNoDash.size)

        val resPartial = InventoryEngine.searchCountableItems(catalog, "۹۹۱")
        assertEquals(2, resPartial.size)
    }

    // Scenario 9: Leading zeros preserved in full SAP code & stripped for UI display
    @Test
    fun test09_leadingZeroPreservationAndStripping() {
        assertEquals("100", AppPrefs.stripLeadingZeros("0000000000000100"))
        assertEquals("0", AppPrefs.stripLeadingZeros("0000"))
        val catalog = InventoryEngine.buildCountableItems(sampleMasters(), sampleSessionStocks())
        val row = catalog.first { it.sapNormalizedCode == "100" }
        assertEquals("0000000000000100", row.sapMaterialCode)
        assertEquals("100", row.sapNormalizedCode)
    }

    // Scenario 10: Search by Valuation Type directly (e.g. typing "BROKEN")
    @Test
    fun test10_searchByValuationType() {
        val catalog = InventoryEngine.buildCountableItems(sampleMasters(), sampleSessionStocks())
        val broken = InventoryEngine.searchCountableItems(catalog, "broken")
        assertEquals(1, broken.size)
        assertEquals("BROKEN", broken.first().valuationType)
        assertEquals("100", broken.first().sapNormalizedCode)
    }

    // Scenario 11: Format Qty cleanly for integers and decimals
    @Test
    fun test11_formatQtyCleanly() {
        assertEquals("5", InventoryEngine.formatQty(5.0))
        assertEquals("12.5", InventoryEngine.formatQty(12.5))
        assertEquals("250.25", InventoryEngine.formatQty(250.25))
    }

    // Scenario 12: Multi-token search (SAP/Legacy + Valuation)
    @Test
    fun test12_multiTokenSearchCodeAndValuation() {
        val catalog = InventoryEngine.buildCountableItems(sampleMasters(), sampleSessionStocks())
        val res = InventoryEngine.searchCountableItems(catalog, "100 new")
        assertEquals(3, res.size) // 100 (NEW), 10000885 (NEW), 10000999 (NEW) all contain "100"
        assertTrue(res.all { it.valuationType == "NEW" })
        assertEquals("100", res.first().sapNormalizedCode)

        val brokenRes = InventoryEngine.searchCountableItems(catalog, "100 broken")
        assertEquals(1, brokenRes.size)
        assertEquals("BROKEN", brokenRes.first().valuationType)
        assertEquals("100", brokenRes.first().sapNormalizedCode)
    }
}
