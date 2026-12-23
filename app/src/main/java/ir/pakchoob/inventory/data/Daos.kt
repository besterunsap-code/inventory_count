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
    // --- Companies ---
    @Query("SELECT * FROM companies ORDER BY companyCode ASC")
    fun observeCompanies(): Flow<List<CompanyEntity>>

    @Query("SELECT * FROM companies ORDER BY companyCode ASC")
    suspend fun getCompaniesOnce(): List<CompanyEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCompany(company: CompanyEntity)

    @Delete
    suspend fun deleteCompany(company: CompanyEntity)

    @Query("""
        SELECT
          (SELECT COUNT(*) FROM master_items WHERE companyCode = :companyCode) +
          (SELECT COUNT(*) FROM allowed_locations WHERE companyCode = :companyCode) +
          (SELECT COUNT(*) FROM inventory_sessions WHERE companyCode = :companyCode) +
          (SELECT COUNT(*) FROM session_stocks WHERE companyCode = :companyCode) +
          (SELECT COUNT(*) FROM count_logs WHERE companyCode = :companyCode)
    """)
    suspend fun countCompanyLinkedData(companyCode: String): Int

    // --- Users ---
    @Query("SELECT * FROM users ORDER BY id ASC")
    fun observeUsers(): Flow<List<UserEntity>>

    @Query("SELECT * FROM users ORDER BY id ASC")
    suspend fun getUsersOnce(): List<UserEntity>

    @Query("SELECT * FROM users WHERE LOWER(username) = LOWER(:username) LIMIT 1")
    suspend fun findUserByUsername(username: String): UserEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertUser(user: UserEntity): Long

    @Update
    suspend fun updateUser(user: UserEntity)

    @Delete
    suspend fun deleteUser(user: UserEntity)

    @Query("SELECT COUNT(*) FROM users WHERE isAdmin = 1")
    suspend fun countAdmins(): Int

    // --- Inventory Sessions ---
    @Query("SELECT * FROM inventory_sessions WHERE companyCode = :companyCode ORDER BY isActive DESC, id DESC")
    fun observeSessions(companyCode: String): Flow<List<InventorySessionEntity>>

    @Query("SELECT * FROM inventory_sessions ORDER BY companyCode ASC, isActive DESC, id DESC")
    fun observeAllSessions(): Flow<List<InventorySessionEntity>>

    @Query("SELECT * FROM inventory_sessions WHERE companyCode = :companyCode ORDER BY id DESC")
    suspend fun getSessionsOnce(companyCode: String): List<InventorySessionEntity>

    @Query("SELECT * FROM inventory_sessions WHERE companyCode = :companyCode AND sessionNo = :sessionNo LIMIT 1")
    suspend fun getSession(companyCode: String, sessionNo: String): InventorySessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(session: InventorySessionEntity): Long

    @Update
    suspend fun updateSession(session: InventorySessionEntity)

    @Delete
    suspend fun deleteSession(session: InventorySessionEntity)

    @Query("SELECT COUNT(*) FROM count_logs WHERE companyCode = :companyCode AND sessionNo = :sessionNo")
    suspend fun countLogsInSession(companyCode: String, sessionNo: String): Int

    // --- Allowed Locations ---
    @Query("SELECT * FROM allowed_locations WHERE companyCode = :companyCode AND isActive = 1 ORDER BY warehouseCode ASC, locationCode ASC")
    fun observeLocations(companyCode: String): Flow<List<AllowedLocationEntity>>

    @Query("SELECT * FROM allowed_locations WHERE companyCode = :companyCode AND isActive = 1 ORDER BY warehouseCode ASC, locationCode ASC")
    suspend fun getLocationsOnce(companyCode: String): List<AllowedLocationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLocation(location: AllowedLocationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLocations(locations: List<AllowedLocationEntity>)

    @Delete
    suspend fun deleteLocation(location: AllowedLocationEntity)

    // --- Master Items ---
    @Query("SELECT * FROM master_items WHERE companyCode = :companyCode ORDER BY sapNormalizedCode ASC")
    fun observeMasterItems(companyCode: String): Flow<List<MasterItemEntity>>

    @Query("SELECT * FROM master_items WHERE companyCode = :companyCode ORDER BY sapNormalizedCode ASC")
    suspend fun getMasterItemsOnce(companyCode: String): List<MasterItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMasterItems(items: List<MasterItemEntity>)

    @Query("UPDATE master_items SET warehouseCode = :newWh, defaultBinLocation = :newBin, locationMissing = 0 WHERE companyCode = :companyCode AND sapMaterialCode = :sapCode")
    suspend fun updateMasterLocation(companyCode: String, sapCode: String, newWh: String, newBin: String)

    // --- Session Stocks (Blind Qty per Inventory Session) ---
    @Query("SELECT * FROM session_stocks WHERE companyCode = :companyCode AND sessionNo = :sessionNo ORDER BY sapMaterialCode ASC")
    fun observeSessionStocks(companyCode: String, sessionNo: String): Flow<List<SessionStockEntity>>

    @Query("SELECT * FROM session_stocks WHERE companyCode = :companyCode AND sessionNo = :sessionNo ORDER BY sapMaterialCode ASC")
    suspend fun getSessionStocksOnce(companyCode: String, sessionNo: String): List<SessionStockEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSessionStocks(stocks: List<SessionStockEntity>)

    // --- Count Logs ---
    @Query("SELECT * FROM count_logs WHERE companyCode = :companyCode AND sessionNo = :sessionNo ORDER BY id DESC")
    fun observeCountLogs(companyCode: String, sessionNo: String): Flow<List<CountLogEntity>>

    @Query("SELECT * FROM count_logs WHERE companyCode = :companyCode AND sessionNo = :sessionNo ORDER BY id ASC")
    suspend fun getCountLogsOnce(companyCode: String, sessionNo: String): List<CountLogEntity>

    @Insert
    suspend fun insertCountLog(log: CountLogEntity): Long

    @Delete
    suspend fun deleteCountLog(log: CountLogEntity)

    // --- Admin Resets ---
    @Query("DELETE FROM count_logs WHERE companyCode = :companyCode AND sessionNo = :sessionNo")
    suspend fun resetSessionCountLogs(companyCode: String, sessionNo: String)

    @Query("DELETE FROM count_logs")
    suspend fun resetAllCountLogs()

    @Query("DELETE FROM session_stocks")
    suspend fun resetAllSessionStocks()

    @Query("DELETE FROM master_items")
    suspend fun resetAllMasterItems()

    @Query("DELETE FROM allowed_locations")
    suspend fun resetAllLocations()
}
