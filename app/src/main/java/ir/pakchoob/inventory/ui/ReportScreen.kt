package ir.pakchoob.inventory.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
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
    onDeleteLog: (CountLogEntity) -> Unit
) {
    val canExport = activeUser.canExportExcel || activeUser.isAdmin

    val expectedSaps = remember(sessionStocks, masterItems) {
        if (sessionStocks.isNotEmpty()) sessionStocks.map { it.sapMaterialCode }.toSet()
        else masterItems.map { it.sapMaterialCode }.toSet()
    }
    val countedSaps = remember(countLogs) { countLogs.map { it.sapMaterialCode }.toSet() }
    val recountSaps = remember(countLogs) {
        countLogs.groupingBy { it.sapMaterialCode }.eachCount().filterValues { it > 1 }.keys
    }
    val uncountedCount = remember(expectedSaps, countedSaps) {
        expectedSaps.count { it !in countedSaps }
    }
    val locChangedCount = remember(countLogs) { countLogs.count { it.locationChanged } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PakChoobCream)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Card(colors = CardDefaults.cardColors(containerColor = PakChoobSand), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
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
                    StatBadge("مانده 🔵", uncountedCount.toString(), UncountedBlueBg, UncountedBlue)
                }
                Text("اصلاح محل قرارگیری: $locChangedCount مورد  |  تعداد کل ردیف‌های ثبت: ${countLogs.size}", fontSize = 11.sp, color = Color.DarkGray)
            }
        }

        if (canExport) {
            Button(
                onClick = onExportExcel,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PakChoobGreen)
            ) {
                Icon(Icons.Default.Download, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("دانلود خروجی اکسل سند ${activeSession.sessionNo} (.xlsx)", fontWeight = FontWeight.Bold)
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
                Text("کاربر فعلی مجوز دانلود خروجی اکسل ندارد.", color = ConflictRed, fontSize = 12.sp)
            }
        }

        Text(
            text = "رنگ‌های خروجی اکسل: 🟢 عادی | 🟠 شمارش مجدد | 🔵 شمارش‌نشده | 🔴 تداخل کد قدیم (صفرهای ابتدایی کد SAP حفظ می‌شود)",
            fontSize = 11.sp,
            color = Color.DarkGray
        )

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
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "SAP: ${AppPrefs.stripLeadingZeros(log.sapMaterialCode)} | قدیم: ${log.legacyCode.ifBlank { "-" }}",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = PakChoobGreen
                            )
                            if (activeUser.isAdmin && activeSession.isActive) {
                                IconButton(onClick = { onDeleteLog(log) }, modifier = Modifier.size(26.dp)) {
                                    Icon(Icons.Default.Delete, contentDescription = "حذف", tint = ConflictRed, modifier = Modifier.size(18.dp))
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
                        Text("کاربر: ${log.operatorName} (${log.operatorUsername}) | ${log.countedAt}", fontSize = 10.sp, color = Color.Gray)
                    }
                }
            }
        }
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
