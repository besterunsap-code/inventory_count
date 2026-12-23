package ir.pakchoob.inventory.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.pakchoob.inventory.data.*
import ir.pakchoob.inventory.util.AppPrefs

@Composable
fun ReportScreen(
    companyCode: String,
    activeSession: InventorySessionEntity,
    deviceMac: String,
    deviceUid: String,
    activeUser: UserEntity,
    masterItems: List<MasterItemEntity>,
    sessionStocks: List<SessionStockEntity>,
    countLogs: List<CountLogEntity>,
    onExportExcel: () -> Unit,
    onShareExcel: () -> Unit,
    onDeleteLog: (CountLogEntity) -> Unit,
    onJumpToCountItem: (String) -> Unit
) {
    val canExport = activeUser.canExportExcel || activeUser.isAdmin
    val canCount = activeSession.isActive && (activeUser.canCount || activeUser.isAdmin)

    var subView by remember { mutableIntStateOf(0) } // 0 = Counted Logs, 1 = Uncounted Review
    var selectedWarehouseFilter by remember { mutableStateOf("ALL") }

    val masterMap = remember(masterItems) { masterItems.associateBy { it.sapMaterialCode } }
    val expectedSaps = remember(sessionStocks, masterItems) {
        if (sessionStocks.isNotEmpty()) sessionStocks.map { it.sapMaterialCode }.distinct()
        else masterItems.map { it.sapMaterialCode }.distinct()
    }
    val countedSaps = remember(countLogs) { countLogs.map { it.sapMaterialCode }.toSet() }
    val recountSaps = remember(countLogs) {
        countLogs.groupingBy { it.sapMaterialCode }.eachCount().filterValues { it > 1 }.keys
    }
    val uncountedList = remember(expectedSaps, countedSaps, masterMap, sessionStocks) {
        val stockMap = sessionStocks.associateBy { it.sapMaterialCode }
        expectedSaps
            .filter { it !in countedSaps }
            .map { sap ->
                val m = masterMap[sap]
                val s = stockMap[sap]
                UncountedItemUi(
                    sapMaterialCode = sap,
                    sapDisplay = AppPrefs.stripLeadingZeros(sap),
                    legacyCode = m?.legacyCode.orEmpty(),
                    description = m?.description.orEmpty().ifBlank { "کالای سند (در مستر تعریف نشده)" },
                    uom = s?.uom?.ifBlank { m?.uom.orEmpty() } ?: m?.uom.orEmpty(),
                    warehouseCode = s?.warehouseCode?.ifBlank { m?.warehouseCode.orEmpty() } ?: m?.warehouseCode.orEmpty(),
                    binLocation = s?.binLocation?.ifBlank { m?.defaultBinLocation.orEmpty() } ?: m?.defaultBinLocation.orEmpty(),
                    hasMaster = m != null
                )
            }
            .sortedWith(compareBy({ it.warehouseCode }, { it.binLocation }, { it.sapDisplay }))
    }

    val uncountedWarehouses = remember(uncountedList) {
        uncountedList.map { it.warehouseCode.ifBlank { "نامشخص" } }.distinct().sorted()
    }
    val filteredUncounted = remember(uncountedList, selectedWarehouseFilter) {
        if (selectedWarehouseFilter == "ALL") uncountedList
        else uncountedList.filter { it.warehouseCode.ifBlank { "نامشخص" } == selectedWarehouseFilter }
    }

    val locChangedCount = remember(countLogs) { countLogs.count { it.locationChanged } }
    val damagedOrScrapCount = remember(countLogs) {
        countLogs.count { it.conditionStatus == ItemConditions.DAMAGED || it.conditionStatus == ItemConditions.SCRAP }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PakChoobCream)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Session Overview Card
        Card(
            colors = CardDefaults.cardColors(containerColor = PakChoobSoft),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "سند: ${activeSession.sessionNo} (${activeSession.sessionDate})",
                        fontWeight = FontWeight.Bold,
                        color = PakChoobGreen,
                        fontSize = 14.sp
                    )
                    Text(
                        text = if (activeSession.isActive) "فعال" else "غیرفعال",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (activeSession.isActive) OkGreen else ConflictRed,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (activeSession.isActive) OkGreenBg else ConflictRedBg)
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
                Text("شرکت: $companyCode  |  دستگاه: $deviceMac  |  UID: ${deviceUid.takeLast(8)}", fontSize = 11.sp, color = Color.DarkGray)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    StatBadge("اقلام سند", expectedSaps.size.toString(), Color.White, PakChoobGreen)
                    StatBadge("شمارش‌شده", countedSaps.size.toString(), OkGreenBg, OkGreen)
                    StatBadge("تکراری 🟠", recountSaps.size.toString(), RecountOrangeBg, RecountOrange)
                    StatBadge("مانده 🔵", uncountedList.size.toString(), UncountedBlueBg, UncountedBlue)
                }
                Text(
                    text = "اصلاح محل: $locChangedCount | آسیب‌دیده/ضایعات: $damagedOrScrapCount | کل ثبت‌ها: ${countLogs.size}",
                    fontSize = 11.sp,
                    color = Color.DarkGray
                )
            }
        }

        // V3 Export & Direct Share Row
        if (canExport) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onExportExcel,
                    modifier = Modifier.weight(1f).height(46.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = PakChoobGreen),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("ذخیره اکسل (.xlsx)", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Button(
                    onClick = onShareExcel,
                    modifier = Modifier.weight(1f).height(46.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = PakChoobTeal),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("اشتراک‌گذاری مستقیم", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ConflictRedBg)
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = ConflictRed, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("کاربر فعلی مجوز دانلود یا اشتراک‌گذاری اکسل ندارد.", color = ConflictRed, fontSize = 12.sp)
            }
        }

        // V3 View Switcher: Counted Logs vs Uncounted (Missed) Review
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White)
                .border(1.dp, Color(0xFFE2E8F0), RoundedCornerShape(12.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            SubTogglePill(
                label = "ثبت‌شده‌ها (${countLogs.size})",
                selected = subView == 0,
                modifier = Modifier.weight(1f)
            ) { subView = 0 }
            SubTogglePill(
                label = "جاافتاده‌ها (${uncountedList.size}) 🔵",
                selected = subView == 1,
                modifier = Modifier.weight(1f)
            ) { subView = 1 }
        }

        if (subView == 0) {
            Text(
                text = "رنگ‌ها در اکسل: 🟢 عادی | 🟠 شمارش مجدد | 🔵 شمارش‌نشده | 🔴 تداخل کد قدیم (+ شیت خلاصه Summary)",
                fontSize = 10.sp,
                color = Color.DarkGray
            )
            if (countLogs.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("هنوز شمارشی برای سند ${activeSession.sessionNo} ثبت نشده است.", color = Color.Gray)
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                    items(countLogs, key = { it.id }) { log ->
                        val isRecount = log.sapMaterialCode in recountSaps
                        val bg = when {
                            log.legacyConflictFlag -> ConflictRedBg
                            isRecount -> RecountOrangeBg
                            else -> Color.White
                        }
                        Card(colors = CardDefaults.cardColors(containerColor = bg), shape = RoundedCornerShape(10.dp), elevation = CardDefaults.cardElevation(1.dp)) {
                            Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "SAP: ${AppPrefs.stripLeadingZeros(log.sapMaterialCode)} | قدیم: ${log.legacyCode.ifBlank { "-" }}",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        color = PakChoobGreen
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (log.conditionStatus != ItemConditions.GOOD) {
                                            val cBg = if (log.conditionStatus == ItemConditions.SCRAP) ConflictRedBg else WarnAmberBg
                                            val cFg = if (log.conditionStatus == ItemConditions.SCRAP) ConflictRed else WarnAmber
                                            Text(
                                                text = ItemConditions.labelFa(log.conditionStatus),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = cFg,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(cBg)
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                        if (activeUser.isAdmin && activeSession.isActive) {
                                            IconButton(onClick = { onDeleteLog(log) }, modifier = Modifier.size(26.dp)) {
                                                Icon(Icons.Default.Delete, contentDescription = "حذف", tint = ConflictRed, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    }
                                }
                                Text(log.description, fontSize = 12.sp)
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(
                                        text = "تعداد: ${log.countedQty?.toString() ?: "فقط اصلاح محل"} ${log.uom}",
                                        fontWeight = FontWeight.SemiBold,
                                        color = PakChoobGreen,
                                        fontSize = 13.sp
                                    )
                                    Text(
                                        text = if (log.locationChanged) "${log.originalLocation} ← ${log.updatedWarehouse}/${log.updatedLocation}"
                                        else "${log.updatedWarehouse}/${log.updatedLocation}",
                                        color = if (log.locationChanged) PakChoobWood else Color.DarkGray,
                                        fontSize = 11.sp
                                    )
                                }
                                if (log.note.isNotBlank()) {
                                    Text("یادداشت: ${log.note}", fontSize = 11.sp, color = PakChoobWood)
                                }
                                Text("کاربر: ${log.operatorName} (${log.operatorUsername}) | ${log.countedAt}", fontSize = 10.sp, color = Color.Gray)
                            }
                        }
                    }
                }
            }
        } else {
            // V3 Uncounted Review View (Before Closing Session)
            if (uncountedWarehouses.size > 1) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = selectedWarehouseFilter == "ALL",
                        onClick = { selectedWarehouseFilter = "ALL" },
                        label = { Text("همه انبارها (${uncountedList.size})", fontSize = 11.sp) }
                    )
                    uncountedWarehouses.forEach { wh ->
                        FilterChip(
                            selected = selectedWarehouseFilter == wh,
                            onClick = { selectedWarehouseFilter = wh },
                            label = { Text("انبار $wh", fontSize = 11.sp) }
                        )
                    }
                }
            }

            if (filteredUncounted.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "عالی! هیچ کالای شمارش‌نشده‌ای باقی نمانده است ✅",
                        color = OkGreen,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                    items(filteredUncounted, key = { it.sapMaterialCode }) { item ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = canCount && item.hasMaster) {
                                    onJumpToCountItem(item.sapMaterialCode)
                                },
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            shape = RoundedCornerShape(10.dp),
                            elevation = CardDefaults.cardElevation(1.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text("SAP: ${item.sapDisplay}${if (item.legacyCode.isNotBlank()) " | قدیم: ${item.legacyCode}" else ""}", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = UncountedBlue)
                                    Text(item.description, fontSize = 12.sp)
                                    Text(
                                        text = "انبار: ${item.warehouseCode.ifBlank { "-" }} | قفسه: ${item.binLocation.ifBlank { "-" }} | واحد: ${item.uom}",
                                        fontSize = 11.sp,
                                        color = Color.DarkGray
                                    )
                                }
                                if (canCount && item.hasMaster) {
                                    Text(
                                        text = "شمارش",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(PakChoobTeal)
                                            .padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class UncountedItemUi(
    val sapMaterialCode: String,
    val sapDisplay: String,
    val legacyCode: String,
    val description: String,
    val uom: String,
    val warehouseCode: String,
    val binLocation: String,
    val hasMaster: Boolean
)

@Composable
private fun SubTogglePill(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) PakChoobTeal else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else PakChoobGreen,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp
        )
    }
}

@Composable
private fun StatBadge(label: String, value: String, bg: Color, fg: Color) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(value, fontWeight = FontWeight.Bold, color = fg, fontSize = 15.sp)
        Text(label, fontSize = 10.sp, color = fg)
    }
}
