package ir.pakchoob.inventory.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface InventoryDao {
    // Companies
    @Query("SELECT * FROM companies ORDER BY companyCode ASC")
    fun observeCompanies(): Flow<List<CompanyEntity>>

    @Query("SELECT * FROM companies ORDER BY companyCode ASC")
    suspend fun getCompaniesOnce(): List<CompanyEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCompany(company: CompanyEntity)

    @Delete
    suspend fun deleteCompany(company: CompanyEntity)

    // Users
    @Query("SELECT * FROM users ORDER BY id ASC")
    fun observeUsers(): Flow<List<UserEntity>>

    @Query("SELECT * FROM users ORDER BY id ASC")
    suspend fun getUsersOnce(): List<UserEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertUser(user: UserEntity): Long

    @Delete
    suspend fun deleteUser(user: UserEntity)

    // Allowed Locations
    @Query("SELECT * FROM allowed_locations WHERE companyCode = :companyCode AND isActive = 1 ORDER BY locationCode ASC")
    fun observeLocations(companyCode: String): Flow<List<AllowedLocationEntity>>

    @Query("SELECT * FROM allowed_locations WHERE companyCode = :companyCode AND isActive = 1 ORDER BY locationCode ASC")
    suspend fun getLocationsOnce(companyCode: String): List<AllowedLocationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLocation(location: AllowedLocationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLocations(locations: List<AllowedLocationEntity>)

    @Delete
    suspend fun deleteLocation(location: AllowedLocationEntity)

    @Query("DELETE FROM allowed_locations WHERE companyCode = :companyCode")
    suspend fun clearLocationsForCompany(companyCode: String)

    // Master Items
    @Query("SELECT * FROM master_items WHERE companyCode = :companyCode ORDER BY sapMaterialCode ASC")
    fun observeMasterItems(companyCode: String): Flow<List<MasterItemEntity>>

    @Query("SELECT * FROM master_items WHERE companyCode = :companyCode ORDER BY sapMaterialCode ASC")
    suspend fun getMasterItemsOnce(companyCode: String): List<MasterItemEntity>

    @Query("""
        SELECT * FROM master_items
        WHERE companyCode = :companyCode
          AND (
            UPPER(sapMaterialCode) LIKE '%' || UPPER(:query) || '%'
            OR UPPER(legacyCode) LIKE '%' || UPPER(:query) || '%'
            OR UPPER(description) LIKE '%' || UPPER(:query) || '%'
          )
        ORDER BY
          CASE
            WHEN UPPER(sapMaterialCode) = UPPER(:query) THEN 0
            WHEN UPPER(legacyCode) = UPPER(:query) THEN 1
            ELSE 2
          END,
          sapMaterialCode ASC
        LIMIT 80
    """)
    suspend fun searchItems(companyCode: String, query: String): List<MasterItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMasterItems(items: List<MasterItemEntity>)

    @Query("DELETE FROM master_items WHERE companyCode = :companyCode")
    suspend fun clearMasterItemsForCompany(companyCode: String)

    @Query("UPDATE master_items SET defaultBinLocation = :newBin WHERE companyCode = :companyCode AND sapMaterialCode = :sapCode")
    suspend fun updateMasterDefaultBin(companyCode: String, sapCode: String, newBin: String)

    // Count Logs
    @Query("SELECT * FROM count_logs WHERE companyCode = :companyCode AND sessionNo = :sessionNo ORDER BY id DESC")
    fun observeCountLogs(companyCode: String, sessionNo: String): Flow<List<CountLogEntity>>

    @Query("SELECT * FROM count_logs WHERE companyCode = :companyCode AND sessionNo = :sessionNo ORDER BY id ASC")
    suspend fun getCountLogsOnce(companyCode: String, sessionNo: String): List<CountLogEntity>

    @Query("SELECT COUNT(*) FROM count_logs WHERE companyCode = :companyCode AND sessionNo = :sessionNo AND sapMaterialCode = :sapCode")
    suspend fun getItemCountTimesInSession(companyCode: String, sessionNo: String, sapCode: String): Int

    @Insert
    suspend fun insertCountLog(log: CountLogEntity): Long

    @Delete
    suspend fun deleteCountLog(log: CountLogEntity)

    // Admin Resets
    @Query("DELETE FROM count_logs")
    suspend fun resetAllCountLogs()

    @Query("DELETE FROM master_items")
    suspend fun resetAllMasterItems()

    @Query("DELETE FROM allowed_locations")
    suspend fun resetAllLocations()
}
