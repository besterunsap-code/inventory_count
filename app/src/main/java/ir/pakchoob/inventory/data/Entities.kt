package ir.pakchoob.inventory.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

object UserRoles {
    const val ADMIN = "ADMIN"
    const val COUNT_ONLY = "COUNT_ONLY"
    const val LOC_ONLY = "LOC_ONLY"
    const val BOTH = "BOTH"

    fun label(role: String): String = when (role) {
        ADMIN -> "ادمین (دسترسی کامل)"
        COUNT_ONLY -> "فقط ثبت تعداد"
        LOC_ONLY -> "فقط اصلاح محل قرارگیری"
        BOTH -> "تعداد + محل قرارگیری"
        else -> role
    }

    fun canCount(role: String): Boolean = role == ADMIN || role == COUNT_ONLY || role == BOTH
    fun canEditLocation(role: String): Boolean = role == ADMIN || role == LOC_ONLY || role == BOTH
    fun isAdmin(role: String): Boolean = role == ADMIN
}

object SecurityConfig {
    // SHA-256 of admin PIN 09127699883
    const val ADMIN_RESET_SHA256 = "46f5d3ab2a6e2f80d8908a4c625b53ff7ca827161dae15aaf6efb856596965e9"
}

@Entity(tableName = "companies")
data class CompanyEntity(
    @PrimaryKey val companyCode: String,
    val name: String,
    val isActive: Boolean = true
)

@Entity(tableName = "users")
data class UserEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val username: String,
    val role: String, // ADMIN, COUNT_ONLY, LOC_ONLY, BOTH
    val canImportExcel: Boolean = false,
    val canExportExcel: Boolean = true
)

@Entity(
    tableName = "allowed_locations",
    indices = [Index(value = ["companyCode", "locationCode"], unique = true)]
)
data class AllowedLocationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val companyCode: String,
    val locationCode: String,
    val zone: String = "",
    val isActive: Boolean = true
)

@Entity(
    tableName = "master_items",
    indices = [
        Index(value = ["companyCode", "sapMaterialCode"]),
        Index(value = ["companyCode", "legacyCode"])
    ]
)
data class MasterItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val companyCode: String,
    val sapMaterialCode: String,
    val legacyCode: String,
    val description: String,
    val uom: String,
    val defaultBinLocation: String,
    val expectedQty: Double, // Blind stock: NEVER displayed in Count UI, only in Export
    val legacyConflict: Boolean = false
)

@Entity(
    tableName = "count_logs",
    indices = [Index(value = ["companyCode", "sessionNo", "sapMaterialCode"])]
)
data class CountLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val companyCode: String,
    val sessionNo: String,
    val sessionDate: String,
    val deviceMac: String,
    val deviceUid: String,
    val operatorName: String,
    val sapMaterialCode: String,
    val legacyCode: String,
    val description: String,
    val uom: String, // Locked from master item
    val originalLocation: String,
    val updatedLocation: String,
    val locationChanged: Boolean,
    val countedQty: Double?, // Nullable when LOC_ONLY user updates only bin location
    val matchSource: String, // SAP_DIRECT, LEGACY_DIRECT, LEGACY_CONFLICT_RESOLVED, DESCRIPTION
    val legacyConflictFlag: Boolean,
    val countedAt: String
)
