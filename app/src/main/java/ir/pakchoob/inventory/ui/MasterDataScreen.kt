package ir.pakchoob.inventory.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.pakchoob.inventory.data.*
import ir.pakchoob.inventory.util.AppPrefs
import ir.pakchoob.inventory.util.XlsxHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun MasterDataScreen(
    companyCode: String,
    activeSession: InventorySessionEntity,
    activeUser: UserEntity,
    masterItems: List<MasterItemEntity>,
    sessionStocks: List<SessionStockEntity>,
    allowedLocations: List<AllowedLocationEntity>,
    dao: InventoryDao,
    onImportMaster: () -> Unit,
    onImportSessionStock: () -> Unit,
    onImportLocations: () -> Unit,
    onDownloadMasterTemplate: () -> Unit,
    onDownloadSessionTemplate: () -> Unit,
    onDownloadLocationsTemplate: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var innerTab by remember { mutableIntStateOf(0) }

    // RTL Location input fields: first Warehouse Code (Right), then Location Code (Left)
    var newWarehouseCode by remember { mutableStateOf("") }
    var newLocationCode by remember { mutableStateOf("") }

    val canImport = activeUser.canImportExcel || activeUser.isAdmin
    val canExport = activeUser.canExportExcel || activeUser.isAdmin
    val isAdmin = activeUser.isAdmin

    val masterMap = remember(masterItems) { masterItems.associateBy { it.sapMaterialCode } }
    val missingLocCount = remember(masterItems) { masterItems.count { it.locationMissing } }
    val conflictCount = remember(masterItems) { masterItems.count { it.legacyConflict } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PakChoobCream)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        TabRow(
            selectedTabIndex = innerTab,
            containerColor = Color.White,
            contentColor = PakChoobGreen
        ) {
            Tab(selected = innerTab == 0, onClick = { innerTab = 0 }, text = { Text("مستر کالا (${masterItems.size})", fontSize = 11.sp) })
            Tab(selected = innerTab == 1, onClick = { innerTab = 1 }, text = { Text("سند (${sessionStocks.size})", fontSize = 11.sp) })
            Tab(selected = innerTab == 2, onClick = { innerTab = 2 }, text = { Text("محل‌ها (${allowedLocations.size})", fontSize = 11.sp) })
        }

        when (innerTab) {
            // Sub-tab 1: Master Items (No Quantity - Reusable Master Data)
            0 -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onImportMaster,
                        enabled = canImport,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = PakChoobGreen)
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("آپلود مستر کالا", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onDownloadMasterTemplate,
                        enabled = canExport || canImport,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("نمونه مستر کالا", fontSize = 12.sp)
                    }
                }

                if (!canImport) {
                    Text("کاربر فعلی دسترسی آپلود فایل اکسل ندارد.", color = ConflictRed, fontSize = 12.sp)
                }

                // Quick Status Counters
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(PakChoobSand)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("کل مستر: ${masterItems.size}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = PakChoobGreen)
                    Text("🔴 تداخل قدیم: $conflictCount", fontSize = 11.sp, color = if (conflictCount > 0) ConflictRed else Color.DarkGray)
                    Text("⚠️ محل نامعتبر: $missingLocCount", fontSize = 11.sp, color = if (missingLocCount > 0) WarnAmber else Color.DarkGray)
                }

                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(masterItems.take(250), key = { it.id }) { item ->
                        val cardBg = when {
                            item.legacyConflict -> ConflictRedBg
                            item.locationMissing -> WarnAmberBg
                            else -> Color.White
                        }
                        Card(colors = CardDefaults.cardColors(containerColor = cardBg), shape = RoundedCornerShape(10.dp)) {
                            Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("کد SAP: ${item.sapNormalizedCode}", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = PakChoobGreen)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (item.legacyConflict) Text("🔴 تداخل", color = ConflictRed, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        if (item.locationMissing) Text("⚠️ محل تعریف نشده", color = WarnAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                Text(item.description, fontSize = 12.sp)
                                Text(
                                    text = "قدیم: ${item.legacyCode.ifBlank { "-" }} | واحد: ${item.uom} | انبار: ${item.warehouseCode.ifBlank { "-" }} | محل: ${item.defaultBinLocation.ifBlank { "-" }}",
                                    fontSize = 11.sp,
                                    color = Color.DarkGray
                                )
                            }
                        }
                    }
                }
            }

            // Sub-tab 2: Session Stock (SAP Quantity Snapshot per Inventory Session - Blind Stock!)
            1 -> {
                Card(colors = CardDefaults.cardColors(containerColor = PakChoobSand), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "سند انبارگردانی فعال: ${activeSession.sessionNo} (${activeSession.sessionDate})",
                            fontWeight = FontWeight.Bold,
                            color = PakChoobGreen,
                            fontSize = 13.sp
                        )
                        Text(
                            text = "فایل موجودی SAP مخصوص این شماره انبارگردانی را آپلود کنید. موجودی سیستمی در شمارش مخفی می‌ماند و فقط در خروجی اکسل می‌آید.",
                            fontSize = 11.sp,
                            color = Color.DarkGray
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onImportSessionStock,
                        enabled = canImport,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = PakChoobTeal)
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("آپلود موجودی سند", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onDownloadSessionTemplate,
                        enabled = canExport || canImport,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("نمونه سند", fontSize = 12.sp)
                    }
                }

                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(sessionStocks.take(250), key = { it.id }) { st ->
                        val master = masterMap[st.sapMaterialCode]
                        val cardBg = if (master == null || st.locationMissing) WarnAmberBg else Color.White
                        Card(colors = CardDefaults.cardColors(containerColor = cardBg), shape = RoundedCornerShape(10.dp)) {
                            Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(
                                        text = "کد SAP: ${AppPrefs.stripLeadingZeros(st.sapMaterialCode)}",
                                        fontWeight = FontWeight.Bold,
                                        color = PakChoobGreen,
                                        fontSize = 13.sp
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (master == null) Text("⚠️ در مستر نیست", color = ConflictRed, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                        if (st.locationMissing) Text("⚠️ محل تعریف نشده", color = WarnAmber, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                if (master != null) {
                                    Text(master.description, fontSize = 12.sp)
                                }
                                // Blind Stock: NEVER show expectedQty here!
                                Text(
                                    text = "واحد: ${st.uom} | انبار: ${st.warehouseCode.ifBlank { master?.warehouseCode ?: "-" }} | محل: ${st.binLocation.ifBlank { master?.defaultBinLocation ?: "-" }} | موجودی SAP: مخفی (ثبت‌شده)",
                                    fontSize = 11.sp,
                                    color = Color.DarkGray
                                )
                            }
                        }
                    }
                }
            }

            // Sub-tab 3: Allowed Locations (RTL: Warehouse Code first on Right, then Location Code on Left)
            2 -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onImportLocations,
                        enabled = canImport,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = PakChoobWood)
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("آپلود اکسل محل‌ها", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onDownloadLocationsTemplate,
                        enabled = canExport || canImport,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("نمونه محل‌ها", fontSize = 12.sp)
                    }
                }

                if (isAdmin || canImport) {
                    // RTL Order: First field (Right) = کد انبار, Second field (Left) = محل قرارگیری
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = newWarehouseCode,
                            onValueChange = { newWarehouseCode = it },
                            label = { Text("کد انبار", fontSize = 12.sp) },
                            placeholder = { Text("WH01", fontSize = 12.sp) },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = newLocationCode,
                            onValueChange = { newLocationCode = it },
                            label = { Text("محل قرارگیری", fontSize = 12.sp) },
                            placeholder = { Text("A-01-01", fontSize = 12.sp) },
                            modifier = Modifier.weight(1.2f),
                            singleLine = true
                        )
                        IconButton(onClick = {
                            val wh = XlsxHelper.normalizePersianDigits(newWarehouseCode.trim()).uppercase(Locale.US)
                            val loc = XlsxHelper.normalizePersianDigits(newLocationCode.trim()).uppercase(Locale.US)
                            if (wh.isBlank() || loc.isBlank()) {
                                Toast.makeText(context, "هر دو فیلد کد انبار و محل قرارگیری را وارد کنید", Toast.LENGTH_SHORT).show()
                                return@IconButton
                            }
                            scope.launch(Dispatchers.IO) {
                                dao.upsertLocation(
                                    AllowedLocationEntity(
                                        companyCode = companyCode,
                                        warehouseCode = wh,
                                        locationCode = loc,
                                        isActive = true
                                    )
                                )
                                XlsxHelper.refreshFlagsForCompany(dao, companyCode)
                            }
                            newWarehouseCode = ""
                            newLocationCode = ""
                            Toast.makeText(context, "محل قرارگیری ذخیره و بررسی شد ✅", Toast.LENGTH_SHORT).show()
                        }) {
                            Icon(Icons.Default.AddCircle, contentDescription = "افزودن", tint = PakChoobGreen, modifier = Modifier.size(32.dp))
                        }
                    }
                }

                // Header Row RTL: کد انبار (right) -> محل قرارگیری (left)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(PakChoobSand)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("کد انبار", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = PakChoobGreen, modifier = Modifier.weight(1f))
                    Text("محل قرارگیری", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = PakChoobGreen, modifier = Modifier.weight(1.2f))
                    Text("وضعیت", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = PakChoobGreen)
                }

                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(allowedLocations, key = { it.id }) { loc ->
                        Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(10.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(loc.warehouseCode, fontWeight = FontWeight.SemiBold, color = PakChoobWood, modifier = Modifier.weight(1f))
                                Text(loc.locationCode, fontWeight = FontWeight.Bold, color = PakChoobGreen, modifier = Modifier.weight(1.2f))
                                if (isAdmin) {
                                    IconButton(
                                        onClick = {
                                            scope.launch(Dispatchers.IO) {
                                                dao.deleteLocation(loc)
                                                XlsxHelper.refreshFlagsForCompany(dao, companyCode)
                                            }
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Default.Delete, contentDescription = "حذف", tint = ConflictRed, modifier = Modifier.size(18.dp))
                                    }
                                } else {
                                    Icon(Icons.Default.Lock, contentDescription = "قفل", tint = Color.Gray, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
