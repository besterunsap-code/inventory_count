package ir.pakchoob.inventory.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.pakchoob.inventory.data.*
import ir.pakchoob.inventory.util.AppPrefs
import ir.pakchoob.inventory.util.InventoryEngine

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
    onMergeMultiDevice: () -> Unit,
    onDeleteLog: (CountLogEntity) -> Unit,
    onJumpToCountVariant: (MaterialVariantKey) -> Unit
) {
    val p = LocalAppPalette.current
    val context = LocalContext.current
    val canExport = activeUser.canExportExcel || activeUser.isAdmin
    val canCount = activeSession.isActive && (activeUser.canCount || activeUser.isAdmin)
    val canDeleteRow = activeSession.isActive && (activeUser.isAdmin || activeUser.canCount)

    var subView by remember { mutableIntStateOf(0) }
    var selectedWarehouseFilter by remember { mutableStateOf("ALL") }

    // Mandatory per-row Delete PIN state (ALWAYS asks for PIN 125 for EVERY row!)
    var logPendingDelete by remember { mutableStateOf<CountLogEntity?>(null) }

    val countableCatalog = remember(masterItems, sessionStocks) {
        InventoryEngine.buildCountableItems(masterItems, sessionStocks)
    }
    val expectedItems = remember(countableCatalog, sessionStocks) {
        if (sessionStocks.isNotEmpty()) countableCatalog.filter { it.inCurrentSession }
        else countableCatalog
    }

    val countedKeys = remember(countLogs) { countLogs.map { it.variantKey() }.toSet() }
    val recountKeys = remember(countLogs) {
        countLogs.groupingBy { it.variantKey() }.eachCount().filterValues { it > 1 }.keys
    }
    val uncountedList = remember(expectedItems, countedKeys) {
        expectedItems
            .filter { it.variantKey() !in countedKeys }
            .sortedWith(compareBy({ it.warehouseCode }, { it.defaultBinLocation }, { it.sapNormalizedCode }, { it.valuationType }))
    }

    val uncountedWarehouses = remember(uncountedList) {
        uncountedList.map { it.warehouseCode.ifBlank { "نامشخص" } }.distinct().sorted()
    }
    val filteredUncounted = remember(uncountedList, selectedWarehouseFilter) {
        if (selectedWarehouseFilter == "ALL") uncountedList
        else uncountedList.filter { it.warehouseCode.ifBlank { "نامشخص" } == selectedWarehouseFilter }
    }

    val manualCount = remember(countLogs) { countLogs.count { it.isManualItem } }
    val damagedOrScrapCount = remember(countLogs) {
        countLogs.count { it.conditionStatus == ItemConditions.DAMAGED || it.conditionStatus == ItemConditions.SCRAP }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.canvas)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Card(colors = CardDefaults.cardColors(containerColor = p.sand), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("سند: ${activeSession.sessionNo} (${activeSession.sessionDate})", fontWeight = FontWeight.Bold, color = p.primary, fontSize = 14.sp)
                    Text(
                        text = if (activeSession.isActive) "فعال" else "غیرفعال",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (activeSession.isActive) p.okGreen else p.conflictRed,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (activeSession.isActive) p.okGreenBg else p.conflictRedBg)
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
                Text("شرکت: $companyCode  |  دستگاه: $deviceMac  |  UID: ${deviceUid.takeLast(8)}", fontSize = 11.sp, color = p.textSecondary)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    StatBadge("اقلام سند", expectedItems.size.toString(), p.card, p.primary)
                    StatBadge("شمارش‌شده", countedKeys.size.toString(), p.okGreenBg, p.okGreen)
                    StatBadge("تکراری 🟠", recountKeys.size.toString(), p.recountOrangeBg, p.recountOrange)
                    StatBadge("مانده 🔵", uncountedList.size.toString(), p.uncountedBlueBg, p.uncountedBlue)
                }
                Text(
                    text = "ثبت دستی: $manualCount 🟣 | آسیب‌دیده/ضایعات: $damagedOrScrapCount | کل ثبت‌ها: ${countLogs.size}",
                    fontSize = 11.sp,
                    color = p.textSecondary
                )
            }
        }

        if (canExport) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onExportExcel,
                    modifier = Modifier.weight(1f).height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = p.primary),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("ذخیره اکسل", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Button(
                    onClick = onShareExcel,
                    modifier = Modifier.weight(1f).height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = p.primaryAccent),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("اشتراک‌گذاری", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }

            OutlinedButton(
                onClick = onMergeMultiDevice,
                modifier = Modifier.fillMaxWidth().height(42.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.AutoMirrored.Filled.MergeType, contentDescription = null, tint = p.wood, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("ادغام فایل‌های اکسل چند گوشی (تجمیع نهایی سند)", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = p.wood)
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.conflictRedBg).padding(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = p.conflictRed, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("کاربر فعلی مجوز دانلود یا اشتراک‌گذاری اکسل ندارد.", color = p.conflictRed, fontSize = 12.sp)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(p.card)
                .border(1.dp, p.border, RoundedCornerShape(12.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            SubTogglePill("ثبت‌شده‌ها (${countLogs.size})", subView == 0, Modifier.weight(1f)) { subView = 0 }
            SubTogglePill("جاافتاده‌ها (${uncountedList.size}) 🔵", subView == 1, Modifier.weight(1f)) { subView = 1 }
        }

        if (subView == 0) {
            Text(
                text = "حذف هر ردیف نیازمند وارد کردن رمز حذف است | رنگ اکسل: 🟢 عادی | 🟠 تکراری | 🔵 جاافتاده | 🟣 دستی | 🔴 تداخل",
                fontSize = 10.sp,
                color = p.textMuted
            )
            if (countLogs.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("هنوز شمارشی برای سند ${activeSession.sessionNo} ثبت نشده است.", color = p.textMuted)
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                    items(countLogs, key = { it.id }) { log ->
                        val isRecount = log.variantKey() in recountKeys
                        val bg = when {
                            log.isManualItem -> p.manualPurpleBg
                            log.legacyConflictFlag -> p.conflictRedBg
                            isRecount -> p.recountOrangeBg
                            else -> p.card
                        }
                        Card(colors = CardDefaults.cardColors(containerColor = bg), shape = RoundedCornerShape(10.dp), elevation = CardDefaults.cardElevation(1.dp)) {
                            Column(modifier = Modifier.fillMaxWidth().padding(11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "SAP: ${AppPrefs.stripLeadingZeros(log.sapMaterialCode)}${if (log.valuationType.isNotBlank()) " • ${log.valuationType}" else ""}",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = p.primary
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Text(
                                            text = "شمارش ${log.countRoundNo}",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = p.primaryAccent,
                                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(p.card.copy(alpha = 0.8f)).padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                        if (log.isManualItem) Text("دستی 🟣", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = p.manualPurple)
                                        if (log.conditionStatus != ItemConditions.GOOD) {
                                            val cFg = if (log.conditionStatus == ItemConditions.SCRAP) p.conflictRed else p.warnAmber
                                            Text(ItemConditions.labelFa(log.conditionStatus), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = cFg)
                                        }
                                        if (canDeleteRow) {
                                            IconButton(
                                                onClick = { logPendingDelete = log },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(Icons.Default.DeleteOutline, contentDescription = "حذف با رمز", tint = p.conflictRed, modifier = Modifier.size(20.dp))
                                            }
                                        }
                                    }
                                }
                                // Larger Legacy Code
                                if (log.legacyCode.isNotBlank()) {
                                    Text(
                                        text = "کد قدیم: ${log.legacyCode}",
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = p.wood
                                    )
                                }
                                Text(log.description, fontSize = 12.sp, color = p.textPrimary)
                                if (log.batchNo.isNotBlank()) {
                                    Text("Batch: ${log.batchNo}", fontSize = 11.sp, color = p.uncountedBlue, fontWeight = FontWeight.SemiBold)
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(
                                        text = "تعداد: ${log.countedQty?.let { InventoryEngine.formatQty(it) } ?: "فقط اصلاح محل"} ${log.uom}",
                                        fontWeight = FontWeight.Bold,
                                        color = p.primary,
                                        fontSize = 14.sp
                                    )
                                    Text(
                                        text = if (log.locationChanged) "${log.originalLocation} ← ${log.updatedWarehouse}/${log.updatedLocation}"
                                        else "${log.updatedWarehouse}/${log.updatedLocation}",
                                        color = if (log.locationChanged) p.wood else p.textSecondary,
                                        fontSize = 11.sp
                                    )
                                }
                                if (log.note.isNotBlank()) Text("یادداشت: ${log.note}", fontSize = 11.sp, color = p.wood)
                                Text("کاربر: ${log.operatorName} (${log.operatorUsername}) | ${log.countedAt}", fontSize = 10.sp, color = p.textMuted)
                            }
                        }
                    }
                }
            }
        } else {
            if (uncountedWarehouses.size > 1) {
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = selectedWarehouseFilter == "ALL", onClick = { selectedWarehouseFilter = "ALL" }, label = { Text("همه انبارها (${uncountedList.size})", fontSize = 11.sp) })
                    uncountedWarehouses.forEach { wh ->
                        FilterChip(selected = selectedWarehouseFilter == wh, onClick = { selectedWarehouseFilter = wh }, label = { Text("انبار $wh", fontSize = 11.sp) })
                    }
                }
            }

            if (filteredUncounted.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("عالی! هیچ کالای شمارش‌نشده‌ای باقی نمانده است ✅", color = p.okGreen, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                    items(filteredUncounted, key = { it.uniqueKey }) { item ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = canCount) { onJumpToCountVariant(item.variantKey()) },
                            colors = CardDefaults.cardColors(containerColor = p.card),
                            shape = RoundedCornerShape(10.dp),
                            elevation = CardDefaults.cardElevation(1.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        text = "SAP: ${item.sapNormalizedCode}${if (item.valuationType.isNotBlank()) " • ${item.valuationType}" else ""}${if (item.batchNo.isNotBlank()) " • ${item.batchNo}" else ""}",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        color = p.uncountedBlue
                                    )
                                    if (item.legacyCode.isNotBlank()) {
                                        Text(
                                            text = "کد قدیم: ${item.legacyCode}",
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = p.wood
                                        )
                                    }
                                    Text(item.description, fontSize = 12.sp, color = p.textPrimary)
                                    Text(
                                        text = "انبار: ${item.warehouseCode.ifBlank { "-" }} | قفسه: ${item.defaultBinLocation.ifBlank { "-" }} | واحد: ${item.uom}",
                                        fontSize = 11.sp,
                                        color = p.textSecondary
                                    )
                                }
                                if (canCount) {
                                    Text(
                                        text = "شمارش",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(p.primaryAccent).padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // MANDATORY Per-Row Delete PIN Dialog (asks for PIN "125" on EVERY SINGLE deletion!)
    if (logPendingDelete != null) {
        val target = logPendingDelete!!
        var pinInput by remember(target.id) { mutableStateOf("") }
        var pinError by remember(target.id) { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { logPendingDelete = null },
            containerColor = p.card,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = p.conflictRed)
                    Text("تأیید حذف ردیف شمارش", color = p.conflictRed, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "کالا: ${target.description}\nSAP: ${AppPrefs.stripLeadingZeros(target.sapMaterialCode)}${if (target.valuationType.isNotBlank()) " (${target.valuationType})" else ""} | تعداد: ${target.countedQty?.let { InventoryEngine.formatQty(it) } ?: "-"} ${target.uom}",
                        fontSize = 12.sp,
                        color = p.textSecondary
                    )
                    Text(
                        text = "برای جلوگیری از حذف تصادفی، به ازای حذف هر ردیف باید رمز حذف وارد شود:",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = p.textPrimary
                    )
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { pinInput = it; pinError = "" },
                        label = { Text("رمز حذف ردیف") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp)
                    )
                    if (pinError.isNotBlank()) {
                        Text(
                            text = pinError,
                            color = p.conflictRed,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = p.conflictRed),
                    onClick = {
                        if (InventoryEngine.verifyDeleteRowPin(pinInput)) {
                            onDeleteLog(target)
                            logPendingDelete = null
                            Toast.makeText(context, "ردیف شمارش حذف شد", Toast.LENGTH_SHORT).show()
                        } else {
                            pinError = "رمز حذف اشتباه است! ردیف حذف نشد."
                        }
                    }
                ) { Text("تأیید و حذف") }
            },
            dismissButton = {
                TextButton(onClick = { logPendingDelete = null }) { Text("انصراف") }
            }
        )
    }
}

@Composable
private fun SubTogglePill(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val p = LocalAppPalette.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) p.primary else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) (if (p.isDark) Color(0xFF0A1F16) else Color.White) else p.primary,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp
        )
    }
}

@Composable
private fun StatBadge(label: String, value: String, bg: Color, fg: Color) {
    Column(
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(bg).padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(value, fontWeight = FontWeight.Bold, color = fg, fontSize = 15.sp)
        Text(label, fontSize = 10.sp, color = fg)
    }
}
