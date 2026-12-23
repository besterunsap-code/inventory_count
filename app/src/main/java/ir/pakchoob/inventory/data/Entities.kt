package ir.pakchoob.inventory.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

object AppVersionInfo {
    const val VERSION_NAME = "4.1.0"
    const val BUILD_NUMBER = 5
    const val DEVELOPERS = "Seyed Ali Akbar Mirnia & AI Gemini"
    const val ORGANIZATION = "گروه صنعتی پاک چوب"
}

object SecurityConfig {
    const val DEFAULT_ADMIN_USERNAME = "admin"
    // SHA-256 of default admin password 09127699883
    const val ADMIN_RESET_SHA256 = "46f5d3ab2a6e2f80d8908a4c625b53ff7ca827161dae15aaf6efb856596965e9"
    // SHA-256 of per-row deletion PIN 125
    const val DELETE_ROW_PIN_SHA256 = "0f8ef3377b30fc47f96b48247f463a726a802f62f3faa03d56403751d2f66c67"
}

object ItemConditions {
    const val GOOD = "GOOD"
    const val DAMAGED = "DAMAGED"
    const val SCRAP = "SCRAP"

    fun labelFa(code: String): String = when (code) {
        GOOD -> "سالم"
        DAMAGED -> "آسیب‌دیده"
        SCRAP -> "ضایعات"
        else -> "سالم"
    }

    fun exportLabel(code: String): String = when (code) {
        GOOD -> "سالم (GOOD)"
        DAMAGED -> "آسیب‌دیده (DAMAGED)"
        SCRAP -> "ضایعات (SCRAP)"
        else -> code
    }
}

data class MaterialVariantKey(
    val sapMaterialCode: String,
    val valuationType: String,
    val batchNo: String
) {
    fun normalized(): MaterialVariantKey = MaterialVariantKey(
        sapMaterialCode = sapMaterialCode.trim(),
        valuationType = valuationType.trim().uppercase(),
        batchNo = batchNo.trim().uppercase()
    )
}

@Entity(tableName = "companies")
data class CompanyEntity(
    @PrimaryKey val companyCode: String,
    val name: String,
    val isActive: Boolean = true
)

@Entity(
    tableName = "users",
    indices = [Index(value = ["username"], unique = true)]
)
data class UserEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val username: String,
    val fullName: String,
    val passwordHash: String,
    val canCount: Boolean = true,
    val canEditLocation: Boolean = false,
    val canImportExcel: Boolean = false,
    val canExportExcel: Boolean = true,
    val isAdmin: Boolean = false
) {
    fun permissionsSummary(): String {
        val list = mutableListOf<String>()
        if (isAdmin) list.add("ادمین")
        if (canCount) list.add("ثبت تعداد")
        if (canEditLocation) list.add("اصلاح محل")
        if (canImportExcel) list.add("آپلود اکسل")
        if (canExportExcel) list.add("دانلود و اشتراک اکسل")
        return if (list.isEmpty()) "بدون مجوز" else list.joinToString(" • ")
    }
}

@Entity(
    tableName = "inventory_sessions",
    indices = [Index(value = ["companyCode", "sessionNo"], unique = true)]
)
data class InventorySessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val companyCode: String,
    val sessionNo: String,
    val sessionDate: String,
    val title: String = "",
    val isActive: Boolean = true
)

@Entity(
    tableName = "allowed_locations",
    indices = [Index(value = ["companyCode", "warehouseCode", "locationCode"], unique = true)]
)
data class AllowedLocationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val companyCode: String,
    val warehouseCode: String,
    val locationCode: String,
    val isActive: Boolean = true
)

@Entity(
    tableName = "master_items",
    indices = [
        Index(value = ["companyCode", "sapMaterialCode", "valuationType", "batchNo"], unique = true),
        Index(value = ["companyCode", "sapNormalizedCode"]),
        Index(value = ["companyCode", "legacyCode"])
    ]
)
data class MasterItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val companyCode: String,
    val sapMaterialCode: String,
    val sapNormalizedCode: String,
    val legacyCode: String,
    val description: String,
    val valuationType: String = "",
    val batchNo: String = "",
    val uom: String,
    val warehouseCode: String,
    val defaultBinLocation: String,
    val legacyConflict: Boolean = false,
    val locationMissing: Boolean = false
) {
    fun variantKey(): MaterialVariantKey = MaterialVariantKey(sapMaterialCode, valuationType, batchNo).normalized()
}

@Entity(
    tableName = "session_stocks",
    indices = [
        Index(value = ["companyCode", "sessionNo", "sapMaterialCode", "valuationType", "batchNo"], unique = true),
        Index(value = ["companyCode", "sessionNo"])
    ]
)
data class SessionStockEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val companyCode: String,
    val sessionNo: String,
    val sapMaterialCode: String,
    val legacyCode: String = "",      // Preserved if uploaded in session Excel; falls back to master in UI
    val valuationType: String = "",
    val batchNo: String = "",
    val expectedQty: Double,
    val uom: String,
    val warehouseCode: String = "",
    val binLocation: String = "",
    val locationMissing: Boolean = false
) {
    fun variantKey(): MaterialVariantKey = MaterialVariantKey(sapMaterialCode, valuationType, batchNo).normalized()
}

@Entity(
    tableName = "count_logs",
    indices = [Index(value = ["companyCode", "sessionNo", "sapMaterialCode", "valuationType", "batchNo"])]
)
data class CountLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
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
    val valuationType: String = "",
    val batchNo: String = "",
    val uom: String,
    val originalWarehouse: String,
    val originalLocation: String,
    val updatedWarehouse: String,
    val updatedLocation: String,
    val locationChanged: Boolean,
    val countedQty: Double?,
    val countRoundNo: Int = 1,
    val isManualItem: Boolean = false,
    val conditionStatus: String = ItemConditions.GOOD,
    val note: String = "",
    val matchSource: String,
    val legacyConflictFlag: Boolean,
    val locationMissingFlag: Boolean,
    val countedAt: String
) {
    fun variantKey(): MaterialVariantKey = MaterialVariantKey(sapMaterialCode, valuationType, batchNo).normalized()
}
