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
    val p = LocalAppPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var innerTab by remember { mutableIntStateOf(0) }

    var newWarehouseCode by remember { mutableStateOf("") }
    var newLocationCode by remember { mutableStateOf("") }

    val canImport = activeUser.canImportExcel || activeUser.isAdmin
    val canExport = activeUser.canExportExcel || activeUser.isAdmin
    val isAdmin = activeUser.isAdmin

    val masterByVariant = remember(masterItems) { masterItems.associateBy { it.variantKey() } }
    val masterBySap = remember(masterItems) { masterItems.groupBy { it.sapMaterialCode } }
    val missingLocCount = remember(masterItems) { masterItems.count { it.locationMissing } }
    val conflictCount = remember(masterItems) { masterItems.count { it.legacyConflict } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.canvas)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        TabRow(
            selectedTabIndex = innerTab,
            containerColor = p.card,
            contentColor = p.primary
        ) {
            Tab(selected = innerTab == 0, onClick = { innerTab = 0 }, text = { Text("مستر کالا (${masterItems.size})", fontSize = 11.sp) })
            Tab(selected = innerTab == 1, onClick = { innerTab = 1 }, text = { Text("سند (${sessionStocks.size})", fontSize = 11.sp) })
            Tab(selected = innerTab == 2, onClick = { innerTab = 2 }, text = { Text("محل‌ها (${allowedLocations.size})", fontSize = 11.sp) })
        }

        when (innerTab) {
            0 -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onImportMaster,
                        enabled = canImport,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = p.primary)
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
                    Text("کاربر فعلی دسترسی آپلود فایل اکسل ندارد.", color = p.conflictRed, fontSize = 12.sp)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(p.sand)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("کل مستر: ${masterItems.size}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = p.primary)
                    Text("🔴 تداخل قدیم: $conflictCount", fontSize = 11.sp, color = if (conflictCount > 0) p.conflictRed else p.textSecondary)
                    Text("⚠️ محل نامعتبر: $missingLocCount", fontSize = 11.sp, color = if (missingLocCount > 0) p.warnAmber else p.textSecondary)
                }

                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(masterItems.take(250), key = { it.id }) { item ->
                        val cardBg = when {
                            item.legacyConflict -> p.conflictRedBg
                            item.locationMissing -> p.warnAmberBg
                            else -> p.card
                        }
                        Card(colors = CardDefaults.cardColors(containerColor = cardBg), shape = RoundedCornerShape(10.dp)) {
                            Column(modifier = Modifier.fillMaxWidth().padding(11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text("کد SAP: ${item.sapNormalizedCode}", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = p.primary)
                                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        if (item.valuationType.isNotBlank()) {
                                            Text(
                                                text = "Val: ${item.valuationType}",
                                                color = p.primaryAccent,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(p.sand).padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                        if (item.batchNo.isNotBlank()) {
                                            Text(
                                                text = "Batch: ${item.batchNo}",
                                                color = p.uncountedBlue,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(p.uncountedBlueBg).padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                        if (item.legacyConflict) Text("🔴 تداخل", color = p.conflictRed, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        if (item.locationMissing) Text("⚠️ محل نامعتبر", color = p.warnAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                // Larger, bold Legacy Code
                                Text(
                                    text = "کد قدیم: ${item.legacyCode.ifBlank { "-" }}",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = p.wood
                                )
                                Text(item.description, fontSize = 12.sp, color = p.textPrimary)
                                Text(
                                    text = "واحد: ${item.uom} | انبار: ${item.warehouseCode.ifBlank { "-" }} | محل: ${item.defaultBinLocation.ifBlank { "-" }}",
                                    fontSize = 11.sp,
                                    color = p.textSecondary
                                )
                            }
                        }
                    }
                }
            }

            1 -> {
                Card(colors = CardDefaults.cardColors(containerColor = p.sand), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "سند انبارگردانی فعال: ${activeSession.sessionNo} (${activeSession.sessionDate})",
                            fontWeight = FontWeight.Bold,
                            color = p.primary,
                            fontSize = 13.sp
                        )
                        Text(
                            text = "فایل موجودی SAP (با پشتیبانی از کد قدیم، Valuation Type و Batch) را آپلود کنید. موجودی سیستمی در شمارش مخفی می‌ماند.",
                            fontSize = 11.sp,
                            color = p.textSecondary
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onImportSessionStock,
                        enabled = canImport,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = p.primaryAccent)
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
                        val exactMaster = masterByVariant[st.variantKey()]
                        val fallbackMaster = exactMaster ?: masterBySap[st.sapMaterialCode]?.firstOrNull()
                        val effectiveLegacy = st.legacyCode.ifBlank { fallbackMaster?.legacyCode.orEmpty() }
                        val cardBg = if (fallbackMaster == null || st.locationMissing) p.warnAmberBg else p.card

                        Card(colors = CardDefaults.cardColors(containerColor = cardBg), shape = RoundedCornerShape(10.dp)) {
                            Column(modifier = Modifier.fillMaxWidth().padding(11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "کد SAP: ${AppPrefs.stripLeadingZeros(st.sapMaterialCode)}",
                                        fontWeight = FontWeight.Bold,
                                        color = p.primary,
                                        fontSize = 14.sp
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        if (st.valuationType.isNotBlank()) {
                                            Text(
                                                text = "Val: ${st.valuationType}",
                                                color = p.primaryAccent,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(p.sand).padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                        if (st.batchNo.isNotBlank()) {
                                            Text(
                                                text = "Batch: ${st.batchNo}",
                                                color = p.uncountedBlue,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(p.uncountedBlueBg).padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                        if (fallbackMaster == null) Text("⚠️ در مستر نیست", color = p.conflictRed, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                        if (st.locationMissing) Text("⚠️ محل نامعتبر", color = p.warnAmber, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                // FIXED: Legacy Code now displayed prominently in Session Tab with LARGER bold font!
                                Text(
                                    text = "کد قدیم: ${effectiveLegacy.ifBlank { "-" }}",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = p.wood
                                )
                                if (fallbackMaster != null) {
                                    Text(fallbackMaster.description, fontSize = 12.sp, color = p.textPrimary)
                                }
                                Text(
                                    text = "واحد: ${st.uom} | انبار: ${st.warehouseCode.ifBlank { fallbackMaster?.warehouseCode ?: "-" }} | محل: ${st.binLocation.ifBlank { fallbackMaster?.defaultBinLocation ?: "-" }} | موجودی SAP: مخفی",
                                    fontSize = 11.sp,
                                    color = p.textSecondary
                                )
                            }
                        }
                    }
                }
            }

            2 -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onImportLocations,
                        enabled = canImport,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = p.wood)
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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = newWarehouseCode, onValueChange = { newWarehouseCode = it },
                            label = { Text("کد انبار", fontSize = 12.sp) }, placeholder = { Text("WH01", fontSize = 12.sp) },
                            modifier = Modifier.weight(1f), singleLine = true
                        )
                        OutlinedTextField(
                            value = newLocationCode, onValueChange = { newLocationCode = it },
                            label = { Text("محل قرارگیری", fontSize = 12.sp) }, placeholder = { Text("A-01-01", fontSize = 12.sp) },
                            modifier = Modifier.weight(1.2f), singleLine = true
                        )
                        IconButton(onClick = {
                            val wh = XlsxHelper.normalizePersianDigits(newWarehouseCode.trim()).uppercase(Locale.US)
                            val loc = XlsxHelper.normalizePersianDigits(newLocationCode.trim()).uppercase(Locale.US)
                            if (wh.isBlank() || loc.isBlank()) {
                                Toast.makeText(context, "هر دو فیلد کد انبار و محل قرارگیری را وارد کنید", Toast.LENGTH_SHORT).show()
                                return@IconButton
                            }
                            scope.launch(Dispatchers.IO) {
                                dao.upsertLocation(AllowedLocationEntity(companyCode = companyCode, warehouseCode = wh, locationCode = loc, isActive = true))
                                XlsxHelper.refreshFlagsForCompany(dao, companyCode)
                            }
                            newWarehouseCode = ""
                            newLocationCode = ""
                            Toast.makeText(context, "محل قرارگیری ذخیره و بررسی شد ✅", Toast.LENGTH_SHORT).show()
                        }) {
                            Icon(Icons.Default.AddCircle, contentDescription = "افزودن", tint = p.primary, modifier = Modifier.size(32.dp))
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.sand).padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("کد انبار", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = p.primary, modifier = Modifier.weight(1f))
                    Text("محل قرارگیری", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = p.primary, modifier = Modifier.weight(1.2f))
                    Text("وضعیت", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = p.primary)
                }

                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(allowedLocations, key = { it.id }) { loc ->
                        Card(colors = CardDefaults.cardColors(containerColor = p.card), shape = RoundedCornerShape(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(loc.warehouseCode, fontWeight = FontWeight.SemiBold, color = p.wood, modifier = Modifier.weight(1f))
                                Text(loc.locationCode, fontWeight = FontWeight.Bold, color = p.primary, modifier = Modifier.weight(1.2f))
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
                                        Icon(Icons.Default.Delete, contentDescription = "حذف", tint = p.conflictRed, modifier = Modifier.size(18.dp))
                                    }
                                } else {
                                    Icon(Icons.Default.Lock, contentDescription = "قفل", tint = p.textMuted, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
