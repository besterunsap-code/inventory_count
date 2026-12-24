package ir.pakchoob.inventory.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.pakchoob.inventory.data.*
import ir.pakchoob.inventory.util.AppPrefs
import ir.pakchoob.inventory.util.CountableItem
import ir.pakchoob.inventory.util.InventoryEngine
import ir.pakchoob.inventory.util.JalaliDateUtil
import ir.pakchoob.inventory.util.QtyCheckLevel
import ir.pakchoob.inventory.util.XlsxHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private enum class CountMode(val label: String) {
    SEARCH("جستجوی کالا"),
    SHELF("شمارش قفسه‌به‌قفسه")
}

private enum class SearchFilter(val label: String) {
    ALL("همه"),
    SESSION_ONLY("فقط سند فعلی"),
    UNCOUNTED("شمارش‌نشده 🔵"),
    CONFLICTS("تداخل کد قدیم 🔴"),
    MISSING_LOC("محل نامعتبر ⚠️")
}

@Composable
fun CountScreen(
    companyCode: String,
    activeSession: InventorySessionEntity,
    activeUser: UserEntity,
    masterItems: List<MasterItemEntity>,
    sessionStocks: List<SessionStockEntity>,
    allowedLocations: List<AllowedLocationEntity>,
    countLogs: List<CountLogEntity>,
    dao: InventoryDao,
    prefs: AppPrefs,
    abnormalQtyThreshold: Double,
    preselectedVariantKey: MaterialVariantKey? = null,
    onClearPreselected: () -> Unit = {}
) {
    val p = LocalAppPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var countMode by remember { mutableStateOf(CountMode.SEARCH) }
    var searchQuery by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf(SearchFilter.ALL) }
    var selectedItem by remember { mutableStateOf<CountableItem?>(null) }
    var entryMatchHint by remember { mutableStateOf("SEARCH_MATCH") }

    var showSearchScanner by remember { mutableStateOf(false) }
    var showManualItemDialog by remember { mutableStateOf(false) }
    var manualInitialCode by remember { mutableStateOf("") }

    var selectedShelfWh by remember { mutableStateOf("") }
    var selectedShelfBin by remember { mutableStateOf("") }
    var showShelfPicker by remember { mutableStateOf(false) }

    val canCount = activeSession.isActive && (activeUser.canCount || activeUser.isAdmin)

    // UNIFIED catalog merging Master Items + Session Stocks so EVERY Valuation/Batch variant shows up!
    val countableCatalog = remember(masterItems, sessionStocks) {
        InventoryEngine.buildCountableItems(masterItems, sessionStocks)
    }

    // Collect all known Valuation Types across the catalog for quick selection during count
    val knownValuationTypes = remember(countableCatalog) {
        val base = linkedSetOf("NEW", "BROKEN", "USED", "SCRAP")
        countableCatalog.map { it.valuationType }.filter { it.isNotBlank() }.forEach { base.add(it) }
        base.toList()
    }

    val countsByVariant = remember(countLogs) { countLogs.groupingBy { it.variantKey() }.eachCount() }
    val lastLogByVariant = remember(countLogs) { countLogs.associateBy { it.variantKey() } }

    LaunchedEffect(preselectedVariantKey, countableCatalog) {
        if (preselectedVariantKey != null) {
            val found = countableCatalog.firstOrNull { it.variantKey() == preselectedVariantKey }
            if (found != null) {
                selectedItem = found
                entryMatchHint = "UNCOUNTED_REVIEW"
                onClearPreselected()
            }
        }
    }

    val allShelves = remember(allowedLocations, countableCatalog) {
        val set = linkedSetOf<Pair<String, String>>()
        allowedLocations.forEach { set.add(it.warehouseCode to it.locationCode) }
        countableCatalog.forEach {
            if (it.defaultBinLocation.isNotBlank()) {
                set.add(it.warehouseCode.ifBlank { "-" } to it.defaultBinLocation)
            }
        }
        set.toList().sortedWith(compareBy({ it.first }, { it.second }))
    }

    LaunchedEffect(countMode, allShelves) {
        if (countMode == CountMode.SHELF && selectedShelfBin.isBlank() && allShelves.isNotEmpty()) {
            selectedShelfWh = allShelves.first().first
            selectedShelfBin = allShelves.first().second
        }
    }

    // Filter + Partial Substring Search on SAP code & Legacy code!
    val filteredItems = remember(searchQuery, activeFilter, countableCatalog, countsByVariant) {
        val baseList = countableCatalog.filter { item ->
            val vk = item.variantKey()
            when (activeFilter) {
                SearchFilter.ALL -> true
                SearchFilter.SESSION_ONLY -> item.inCurrentSession || countableCatalog.none { it.inCurrentSession }
                SearchFilter.UNCOUNTED -> (countsByVariant[vk] ?: 0) == 0 &&
                    (item.inCurrentSession || countableCatalog.none { it.inCurrentSession })
                SearchFilter.CONFLICTS -> item.legacyConflict
                SearchFilter.MISSING_LOC -> item.locationMissing
            }
        }
        if (searchQuery.isBlank()) {
            if (activeFilter == SearchFilter.ALL) baseList.take(50) else baseList.take(120)
        } else {
            InventoryEngine.searchCountableItems(baseList, searchQuery).take(100)
        }
    }

    val shelfItems = remember(selectedShelfWh, selectedShelfBin, countableCatalog, countsByVariant) {
        if (selectedShelfBin.isBlank()) emptyList()
        else countableCatalog.filter { item ->
            item.defaultBinLocation.equals(selectedShelfBin, ignoreCase = true) &&
                (selectedShelfWh == "-" || selectedShelfWh.isBlank() || item.warehouseCode.equals(selectedShelfWh, ignoreCase = true))
        }.sortedWith(compareBy({ (countsByVariant[it.variantKey()] ?: 0) > 0 }, { it.sapNormalizedCode }, { it.valuationType }))
    }

    if (selectedItem != null) {
        val currentItem = selectedItem!!
        val vk = currentItem.variantKey()
        CountEntryView(
            item = currentItem,
            companyCode = companyCode,
            activeSession = activeSession,
            activeUser = activeUser,
            allowedLocations = allowedLocations,
            knownValuationTypes = knownValuationTypes,
            previousCountTimes = countsByVariant[vk] ?: 0,
            searchQuery = searchQuery,
            defaultMatchHint = entryMatchHint,
            abnormalQtyThreshold = abnormalQtyThreshold,
            onBack = { selectedItem = null },
            onSave = { parsedQty, chosenValType, chosenBatch, newWh, newBin, locChanged, condition, note, matchSource ->
                scope.launch {
                    val savedRound = withContext(Dispatchers.IO) {
                        val prevInDb = dao.countExistingVariantLogs(
                            companyCode = companyCode,
                            sessionNo = activeSession.sessionNo,
                            sapCode = currentItem.sapMaterialCode,
                            valuationType = chosenValType,
                            batchNo = chosenBatch
                        )
                        dao.insertCountLog(
                            CountLogEntity(
                                companyCode = companyCode,
                                sessionNo = activeSession.sessionNo,
                                sessionDate = activeSession.sessionDate,
                                deviceMac = prefs.getEffectiveDeviceMac(),
                                deviceUid = prefs.getDeviceUid(),
                                operatorUsername = activeUser.username,
                                operatorName = activeUser.fullName,
                                sapMaterialCode = currentItem.sapMaterialCode,
                                legacyCode = currentItem.legacyCode,
                                description = currentItem.description,
                                valuationType = chosenValType,
                                batchNo = chosenBatch,
                                uom = currentItem.uom,
                                originalWarehouse = currentItem.warehouseCode,
                                originalLocation = currentItem.defaultBinLocation,
                                updatedWarehouse = newWh,
                                updatedLocation = newBin,
                                locationChanged = locChanged,
                                countedQty = parsedQty,
                                countRoundNo = prevInDb + 1,
                                isManualItem = false,
                                conditionStatus = condition,
                                note = note.trim(),
                                matchSource = matchSource,
                                legacyConflictFlag = currentItem.legacyConflict,
                                locationMissingFlag = currentItem.locationMissing && !locChanged,
                                countedAt = JalaliDateUtil.nowShamsiTimestamp()
                            )
                        )
                        if (locChanged && newBin.isNotBlank()) {
                            dao.updateMasterLocation(
                                companyCode = companyCode,
                                sapCode = currentItem.sapMaterialCode,
                                valuationType = currentItem.valuationType,
                                batchNo = currentItem.batchNo,
                                newWh = newWh,
                                newBin = newBin
                            )
                        }
                        prevInDb + 1
                    }
                    Toast.makeText(context, "شمارش شماره $savedRound ذخیره شد ✅", Toast.LENGTH_SHORT).show()
                    selectedItem = null
                }
            }
        )
        return
    }

    // Main Count Tab Layout
    Column(modifier = Modifier.fillMaxSize().background(p.canvas)) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            if (!activeSession.isActive) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(p.conflictRedBg)
                        .border(1.dp, p.conflictRed, RoundedCornerShape(10.dp))
                        .padding(9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = p.conflictRed, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "سند ${activeSession.sessionNo} غیرفعال است؛ شمارش قفل بوده و فقط دانلود/ادغام مجاز است.",
                        color = p.conflictRed,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            // Mode Switcher + Manual Unlisted Item Action
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(p.card)
                        .border(1.dp, p.border, RoundedCornerShape(12.dp))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    CountMode.entries.forEach { mode ->
                        val isSelected = countMode == mode
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (isSelected) p.primary else Color.Transparent)
                                .clickable { countMode = mode }
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (mode == CountMode.SEARCH) Icons.Default.Search else Icons.Default.GridView,
                                contentDescription = null,
                                tint = if (isSelected) (if (p.isDark) Color(0xFF0A1F16) else Color.White) else p.primary,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = mode.label,
                                color = if (isSelected) (if (p.isDark) Color(0xFF0A1F16) else Color.White) else p.primary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                if (canCount) {
                    FilledTonalButton(
                        onClick = {
                            manualInitialCode = searchQuery.trim()
                            showManualItemDialog = true
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = p.manualPurpleBg,
                            contentColor = p.manualPurple
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                    ) {
                        Icon(Icons.Default.AddCircleOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("کالای دستی", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                }
            }

            if (countMode == CountMode.SEARCH) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = p.card, unfocusedContainerColor = p.card),
                        placeholder = { Text("بخشی از کد SAP، کد قدیم، Valuation، بچ یا شرح...", fontSize = 12.sp) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = p.primary) },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Default.Clear, contentDescription = "پاک کردن")
                                }
                            }
                        },
                        singleLine = true
                    )

                    FilledIconButton(
                        onClick = { showSearchScanner = true },
                        modifier = Modifier.size(52.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = p.primaryAccent, contentColor = Color.White)
                    ) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = "اسکن بارکد", modifier = Modifier.size(24.dp))
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SearchFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = activeFilter == filter,
                            onClick = { activeFilter = filter },
                            label = { Text(filter.label, fontSize = 11.sp) }
                        )
                    }
                }

                if (searchQuery.isNotBlank() && filteredItems.any { it.legacyConflict }) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(p.conflictRedBg)
                            .border(1.dp, p.conflictRed, RoundedCornerShape(10.dp))
                            .padding(9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(p.conflictRed))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "توجه: کد قدیم به بیش از یک کد SAP متصل است. لطفاً کالای دقیق را انتخاب کنید.",
                            color = p.conflictRed,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                if (countableCatalog.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "هنوز کالایی برای شرکت $companyCode آپلود نشده است.\nاز تب «داده‌های پایه» اکسل آپلود کنید یا از دکمه «کالای دستی» استفاده نمایید.",
                            color = p.textMuted,
                            textAlign = TextAlign.Center,
                            fontSize = 13.sp
                        )
                    }
                } else if (filteredItems.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("کالایی با عبارت «$searchQuery» در لیست یافت نشد.", color = p.textMuted)
                            if (canCount) {
                                Button(
                                    onClick = {
                                        manualInitialCode = searchQuery.trim()
                                        showManualItemDialog = true
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = p.manualPurple),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("ثبت دستی «${searchQuery.trim().ifBlank { "کالای جدید" }}»")
                                }
                            }
                        }
                    }
                } else {
                    Text("نمایش ${filteredItems.size} از ${countableCatalog.size} ردیف کالا", fontSize = 11.sp, color = p.textMuted)
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                        items(filteredItems, key = { it.uniqueKey }) { item ->
                            val vk = item.variantKey()
                            ItemRowCard(
                                item = item,
                                prevCount = countsByVariant[vk] ?: 0,
                                lastLog = lastLogByVariant[vk],
                                onClick = {
                                    entryMatchHint = "SEARCH_MATCH"
                                    selectedItem = item
                                }
                            )
                        }
                    }
                }
            } else {
                // --- SHELF-BY-SHELF MODE ---
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { showShelfPicker = true },
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = p.card),
                    elevation = CardDefaults.cardElevation(2.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.LocationOn, contentDescription = null, tint = p.primary)
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text("قفسه / محل انتخاب‌شده:", fontSize = 11.sp, color = p.textMuted)
                                Text(
                                    text = if (selectedShelfBin.isNotBlank()) "انبار: $selectedShelfWh  |  قفسه: $selectedShelfBin"
                                    else "انتخاب قفسه برای شمارش...",
                                    fontWeight = FontWeight.Bold,
                                    color = p.primary,
                                    fontSize = 14.sp
                                )
                            }
                        }
                        Text(
                            text = "تغییر قفسه",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = p.primary,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(p.sand).padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }

                val totalOnShelf = shelfItems.size
                val countedOnShelf = shelfItems.count { (countsByVariant[it.variantKey()] ?: 0) > 0 }
                val progress = if (totalOnShelf > 0) countedOnShelf.toFloat() / totalOnShelf.toFloat() else 0f
                val pct = (progress * 100).toInt()

                Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = p.card)) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("پیشرفت شمارش قفسه: $countedOnShelf از $totalOnShelf قلم", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = p.primary)
                            Text("$pct%", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = if (pct == 100 && totalOnShelf > 0) p.okGreen else p.primaryAccent)
                        }
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                            color = if (pct == 100 && totalOnShelf > 0) p.okGreen else p.primary,
                            trackColor = p.sand
                        )
                    }
                }

                if (shelfItems.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("کالایی روی این قفسه ثبت نشده است.\nقفسه دیگری انتخاب کنید.", color = p.textMuted, textAlign = TextAlign.Center)
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                        items(shelfItems, key = { it.uniqueKey }) { item ->
                            val vk = item.variantKey()
                            ItemRowCard(
                                item = item,
                                prevCount = countsByVariant[vk] ?: 0,
                                lastLog = lastLogByVariant[vk],
                                onClick = {
                                    entryMatchHint = "SHELF_MODE"
                                    selectedItem = item
                                }
                            )
                        }
                    }
                }
            }
        }

        // Bottom Recent Counts Strip
        if (countLogs.isNotEmpty()) {
            Surface(color = p.card, shadowElevation = 4.dp, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(Icons.Default.History, contentDescription = null, tint = p.primary, modifier = Modifier.size(15.dp))
                        Text("آخرین شمارش‌ها:", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = p.primary)
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(countLogs.take(6), key = { it.id }) { log ->
                            val dotColor = when {
                                log.isManualItem -> p.manualPurple
                                log.conditionStatus == ItemConditions.DAMAGED -> p.warnAmber
                                log.conditionStatus == ItemConditions.SCRAP -> p.conflictRed
                                else -> p.okGreen
                            }
                            Column(
                                modifier = Modifier
                                    .widthIn(min = 132.dp, max = 175.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(p.canvas)
                                    .border(1.dp, p.border, RoundedCornerShape(10.dp))
                                    .padding(horizontal = 9.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                                    Text(
                                        text = log.description.ifBlank { AppPrefs.stripLeadingZeros(log.sapMaterialCode) },
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = p.textPrimary
                                    )
                                }
                                Text(
                                    text = "${log.countedQty?.let { InventoryEngine.formatQty(it) } ?: "محل"} ${log.uom}${if (log.valuationType.isNotBlank()) " • ${log.valuationType}" else ""} • ${JalaliDateUtil.timeOnly(log.countedAt)}",
                                    fontSize = 10.sp,
                                    color = p.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSearchScanner) {
        BarcodeScannerDialog(
            onBarcodeScanned = { scanned ->
                showSearchScanner = false
                val clean = XlsxHelper.normalizePersianDigits(scanned.trim())
                searchQuery = clean
                countMode = CountMode.SEARCH
                val stripped = AppPrefs.stripLeadingZeros(clean)
                val exactMatches = countableCatalog.filter {
                    it.sapMaterialCode.equals(clean, ignoreCase = true) ||
                        it.sapNormalizedCode.equals(stripped, ignoreCase = true) ||
                        it.legacyCode.equals(clean, ignoreCase = true)
                }
                if (exactMatches.size == 1) {
                    entryMatchHint = "BARCODE_SCAN"
                    selectedItem = exactMatches.first()
                } else if (exactMatches.size > 1) {
                    Toast.makeText(context, "${exactMatches.size} مورد (Valuation/Batch یا کد قدیم) یافت شد؛ لطفاً انتخاب کنید", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "کد اسکن شد: $clean", Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { showSearchScanner = false }
        )
    }

    if (showManualItemDialog) {
        ManualUnlistedItemDialog(
            initialCode = manualInitialCode,
            allowedLocations = allowedLocations,
            knownValuationTypes = knownValuationTypes,
            abnormalQtyThreshold = abnormalQtyThreshold,
            onDismiss = { showManualItemDialog = false },
            onSaveManual = { sapCode, legacyCode, desc, valType, batchNo, uom, wh, bin, qty, condition, note ->
                scope.launch {
                    withContext(Dispatchers.IO) {
                        val prevCount = dao.countExistingVariantLogs(
                            companyCode = companyCode,
                            sessionNo = activeSession.sessionNo,
                            sapCode = sapCode,
                            valuationType = valType,
                            batchNo = batchNo
                        )
                        dao.insertCountLog(
                            CountLogEntity(
                                companyCode = companyCode,
                                sessionNo = activeSession.sessionNo,
                                sessionDate = activeSession.sessionDate,
                                deviceMac = prefs.getEffectiveDeviceMac(),
                                deviceUid = prefs.getDeviceUid(),
                                operatorUsername = activeUser.username,
                                operatorName = activeUser.fullName,
                                sapMaterialCode = sapCode,
                                legacyCode = legacyCode,
                                description = desc,
                                valuationType = valType,
                                batchNo = batchNo,
                                uom = uom,
                                originalWarehouse = wh,
                                originalLocation = bin,
                                updatedWarehouse = wh,
                                updatedLocation = bin,
                                locationChanged = false,
                                countedQty = qty,
                                countRoundNo = prevCount + 1,
                                isManualItem = true,
                                conditionStatus = condition,
                                note = note,
                                matchSource = "MANUAL_UNLISTED",
                                legacyConflictFlag = false,
                                locationMissingFlag = false,
                                countedAt = JalaliDateUtil.nowShamsiTimestamp()
                            )
                        )
                    }
                    Toast.makeText(context, "کالای دستی خارج از لیست ثبت شد 🟣", Toast.LENGTH_SHORT).show()
                    showManualItemDialog = false
                }
            }
        )
    }

    if (showShelfPicker) {
        var shelfFilter by remember { mutableStateOf("") }
        val filtered = allShelves.filter { (wh, bin) ->
            shelfFilter.isBlank() || wh.contains(shelfFilter, ignoreCase = true) || bin.contains(shelfFilter, ignoreCase = true)
        }
        AlertDialog(
            onDismissRequest = { showShelfPicker = false },
            containerColor = p.card,
            title = { Text("انتخاب قفسه برای شمارش") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = shelfFilter, onValueChange = { shelfFilter = it }, label = { Text("جستجوی انبار یا کد قفسه...") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    LazyColumn(modifier = Modifier.heightIn(max = 300.dp)) {
                        items(filtered) { (wh, bin) ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedShelfWh = wh
                                        selectedShelfBin = bin
                                        showShelfPicker = false
                                    }
                                    .padding(vertical = 10.dp, horizontal = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("انبار: $wh", fontWeight = FontWeight.SemiBold, color = p.wood, fontSize = 13.sp)
                                Text("قفسه: $bin", fontWeight = FontWeight.Bold, color = p.primary, fontSize = 14.sp)
                            }
                            HorizontalDivider(color = p.divider)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showShelfPicker = false }) { Text("بستن") } }
        )
    }
}

@Composable
private fun ItemRowCard(
    item: CountableItem,
    prevCount: Int,
    lastLog: CountLogEntity?,
    onClick: () -> Unit
) {
    val p = LocalAppPalette.current
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = p.card),
        elevation = CardDefaults.cardElevation(2.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("کد SAP: ${item.sapNormalizedCode}", fontWeight = FontWeight.Bold, color = p.primary, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (item.legacyConflict) BadgePill("🔴 تداخل", p.conflictRedBg, p.conflictRed)
                    if (item.locationMissing) BadgePill("⚠️ محل نامعتبر", p.warnAmberBg, p.warnAmber)
                    when {
                        prevCount > 1 -> BadgePill("🟠 $prevCount شمارش", p.recountOrangeBg, p.recountOrange)
                        prevCount == 1 -> BadgePill("✅ ${lastLog?.countedQty?.let { InventoryEngine.formatQty(it) } ?: "ثبت شد"}", p.okGreenBg, p.okGreen)
                        item.inCurrentSession -> BadgePill("🔵 مانده", p.uncountedBlueBg, p.uncountedBlue)
                    }
                }
            }

            // Larger, bold Legacy Code (15.sp)!
            if (item.legacyCode.isNotBlank()) {
                Text(
                    text = "کد قدیم: ${item.legacyCode}",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = p.wood
                )
            }

            // Prominent Valuation Type & Batch badges ALWAYS visible when present!
            if (item.valuationType.isNotBlank() || item.batchNo.isNotBlank()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (item.valuationType.isNotBlank()) {
                        val isBroken = item.valuationType.contains("BROKEN", ignoreCase = true) ||
                            item.valuationType.contains("DAMAGE", ignoreCase = true) ||
                            item.valuationType.contains("SCRAP", ignoreCase = true)
                        BadgePill(
                            text = "Valuation: ${item.valuationType}",
                            bg = if (isBroken) p.warnAmberBg else p.okGreenBg,
                            fg = if (isBroken) p.warnAmber else p.okGreen,
                            fontSizeSp = 11
                        )
                    }
                    if (item.batchNo.isNotBlank()) {
                        BadgePill("Batch: ${item.batchNo}", p.uncountedBlueBg, p.uncountedBlue, fontSizeSp = 11)
                    }
                }
            }

            Text(text = item.description, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = p.textPrimary)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("واحد: ${item.uom}", fontSize = 12.sp, color = p.textSecondary)
                Text(
                    text = "انبار: ${item.warehouseCode.ifBlank { "-" }}  |  محل: ${item.defaultBinLocation.ifBlank { "-" }}",
                    fontSize = 12.sp,
                    color = if (item.locationMissing) p.warnAmber else p.textSecondary
                )
            }
        }
    }
}

@Composable
private fun BadgePill(text: String, bg: Color, fg: Color, fontSizeSp: Int = 10) {
    Text(
        text = text,
        color = fg,
        fontSize = fontSizeSp.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 3.dp)
    )
}

@Composable
private fun CountEntryView(
    item: CountableItem,
    companyCode: String,
    activeSession: InventorySessionEntity,
    activeUser: UserEntity,
    allowedLocations: List<AllowedLocationEntity>,
    knownValuationTypes: List<String>,
    previousCountTimes: Int,
    searchQuery: String,
    defaultMatchHint: String,
    abnormalQtyThreshold: Double,
    onBack: () -> Unit,
    onSave: (
        parsedQty: Double?,
        chosenValType: String,
        chosenBatch: String,
        newWh: String,
        newBin: String,
        locChanged: Boolean,
        condition: String,
        note: String,
        matchSource: String
    ) -> Unit
) {
    val p = LocalAppPalette.current
    val context = LocalContext.current

    val canCount = activeSession.isActive && (activeUser.canCount || activeUser.isAdmin)
    val canEditLoc = activeSession.isActive && (activeUser.canEditLocation || activeUser.isAdmin)

    // FIXED: Starts EMPTY ("") with placeholder "0" so typing "5" yields "5", NOT "50"!
    var qtyText by remember(item.uniqueKey) { mutableStateOf("") }
    var selectedWh by remember(item.uniqueKey) { mutableStateOf(item.warehouseCode) }
    var selectedBin by remember(item.uniqueKey) { mutableStateOf(item.defaultBinLocation) }
    var showBinPicker by remember { mutableStateOf(false) }

    // FIXED: Dedicated Valuation Type & Batch selection visible right inside CountEntryView!
    var chosenValType by remember(item.uniqueKey) { mutableStateOf(item.valuationType) }
    var chosenBatch by remember(item.uniqueKey) { mutableStateOf(item.batchNo) }
    var showValEditor by remember(item.uniqueKey) { mutableStateOf(false) }

    var showCalculator by remember { mutableStateOf(false) }
    var calcPacks by remember(item.uniqueKey) { mutableStateOf("") }
    var calcPerPack by remember(item.uniqueKey) { mutableStateOf("") }
    var calcExtra by remember(item.uniqueKey) { mutableStateOf("") }

    val calcResult: Double? = remember(calcPacks, calcPerPack, calcExtra) {
        val a = XlsxHelper.normalizePersianDigits(calcPacks).toDoubleOrNull()
        val b = XlsxHelper.normalizePersianDigits(calcPerPack).toDoubleOrNull()
        val c = XlsxHelper.normalizePersianDigits(calcExtra).toDoubleOrNull() ?: 0.0
        if (a != null && b != null) (a * b) + c else if (calcExtra.isNotBlank()) c else null
    }

    var conditionStatus by remember(item.uniqueKey) { mutableStateOf(ItemConditions.GOOD) }
    var noteText by remember(item.uniqueKey) { mutableStateOf("") }

    // Live anomaly evaluation (shows inline warning immediately as user types!)
    val liveParsedQty = remember(qtyText) {
        if (qtyText.isBlank()) null else XlsxHelper.normalizePersianDigits(qtyText.trim()).toDoubleOrNull()
    }
    val liveAnomaly = remember(liveParsedQty, abnormalQtyThreshold, item.expectedQtyBlind) {
        if (liveParsedQty == null) null
        else InventoryEngine.evaluateQuantityAnomaly(liveParsedQty, abnormalQtyThreshold, item.expectedQtyBlind)
    }

    var pendingAbnormalConfirm by remember { mutableStateOf<Pair<Double, String>?>(null) }

    val locChanged = selectedWh.trim() != item.warehouseCode.trim() || selectedBin.trim() != item.defaultBinLocation.trim()

    fun adjustQty(delta: Double) {
        val current = XlsxHelper.normalizePersianDigits(qtyText).toDoubleOrNull() ?: 0.0
        val next = (current + delta).coerceAtLeast(0.0)
        qtyText = InventoryEngine.formatQty(next)
    }

    fun executeFinalSave(parsedQty: Double?) {
        val qNorm = XlsxHelper.normalizePersianDigits(searchQuery.trim())
        val qStripped = AppPrefs.stripLeadingZeros(qNorm)
        val matchSource = when {
            defaultMatchHint == "BARCODE_SCAN" -> "BARCODE_SCAN"
            defaultMatchHint == "SHELF_MODE" -> "SHELF_MODE"
            defaultMatchHint == "UNCOUNTED_REVIEW" -> "UNCOUNTED_REVIEW"
            item.sapMaterialCode.equals(qNorm, ignoreCase = true) ||
                item.sapNormalizedCode.equals(qStripped, ignoreCase = true) -> "SAP_DIRECT"
            item.legacyConflict -> "LEGACY_CONFLICT_RESOLVED"
            item.legacyCode.equals(qNorm, ignoreCase = true) -> "LEGACY_DIRECT"
            else -> "SEARCH_MATCH"
        }
        onSave(
            parsedQty,
            chosenValType.trim().uppercase(Locale.US),
            chosenBatch.trim().uppercase(Locale.US),
            selectedWh.trim(),
            selectedBin.trim(),
            locChanged,
            conditionStatus,
            noteText,
            matchSource
        )
    }

    Column(modifier = Modifier.fillMaxSize().background(p.canvas)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(if (p.isDark) p.headerBg else p.primaryAccent)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "بازگشت", tint = Color.White)
                }
                Spacer(Modifier.width(4.dp))
                Text("ثبت شمارش (نوبت ${previousCountTimes + 1})", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            Text(
                text = "شرکت: $companyCode | سند: ${activeSession.sessionNo}",
                color = Color.White,
                fontSize = 11.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White.copy(alpha = 0.16f))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }

        Box(modifier = Modifier.fillMaxWidth().background(p.card).padding(horizontal = 14.dp, vertical = 8.dp)) {
            Text(
                text = "کالا: ${item.description} (${item.sapNormalizedCode}${if (chosenValType.isNotBlank()) " | $chosenValType" else ""})",
                fontSize = 12.sp,
                color = p.textSecondary,
                fontWeight = FontWeight.Medium
            )
        }
        HorizontalDivider(color = p.border)

        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!activeSession.isActive) {
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.conflictRedBg).padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = p.conflictRed, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("این شماره انبارگردانی غیرفعال است و امکان ثبت شمارش وجود ندارد.", color = p.conflictRed, fontSize = 12.sp)
                }
            }

            // Card 1: Item Info (with LARGER Legacy Code 16.sp Bold!)
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = p.card),
                elevation = CardDefaults.cardElevation(2.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("اطلاعات کالا", fontWeight = FontWeight.Bold, color = p.primaryAccent, fontSize = 14.sp)
                    HorizontalDivider(color = p.divider)
                    Text("کد SAP: ${item.sapNormalizedCode}", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = p.primary)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "کد قدیم: ${item.legacyCode.ifBlank { "-" }}",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = p.wood
                        )
                        if (item.legacyConflict) {
                            Spacer(Modifier.width(8.dp))
                            BadgePill("🔴 تداخل کد قدیم", p.conflictRedBg, p.conflictRed, fontSizeSp = 11)
                        }
                    }
                    Text("شرح کالا: ${item.description}", fontSize = 13.sp, color = p.textPrimary)
                    Text("انبار و محل پیش‌فرض: ${item.warehouseCode.ifBlank { "-" }} / ${item.defaultBinLocation.ifBlank { "-" }}", fontSize = 12.sp, color = p.textSecondary)

                    if (item.locationMissing) {
                        Text(
                            text = "⚠️ محل پیش‌فرض در اطلاعات پایه تعریف نشده است.",
                            color = p.warnAmber,
                            fontSize = 11.sp,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.warnAmberBg).padding(7.dp)
                        )
                    }
                    if (previousCountTimes > 0) {
                        Text(
                            text = "🟠 شمارش مجدد (شمارش شماره ${previousCountTimes + 1}): قبلاً $previousCountTimes بار ثبت شده؛ ردیف جدید ذخیره می‌شود.",
                            color = p.recountOrange,
                            fontSize = 11.sp,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.recountOrangeBg).padding(7.dp)
                        )
                    }
                }
            }

            // Card 2: FIXED — Dedicated SAP Valuation Type & Batch Card ALWAYS visible during Count!
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = p.card),
                elevation = CardDefaults.cardElevation(2.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("وضعیت Valuation و شماره بچ (SAP)", fontWeight = FontWeight.Bold, color = p.primaryAccent, fontSize = 14.sp)
                        if (activeSession.isActive) {
                            TextButton(
                                onClick = { showValEditor = !showValEditor },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(if (showValEditor) "بستن" else "تغییر / انتخاب", fontSize = 11.sp, color = p.primary)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        val isBroken = chosenValType.contains("BROKEN", ignoreCase = true) ||
                            chosenValType.contains("DAMAGE", ignoreCase = true) ||
                            chosenValType.contains("SCRAP", ignoreCase = true)
                        BadgePill(
                            text = "Valuation: ${chosenValType.ifBlank { "بدون ارزیابی" }}",
                            bg = when {
                                chosenValType.isBlank() -> p.sand
                                isBroken -> p.warnAmberBg
                                else -> p.okGreenBg
                            },
                            fg = when {
                                chosenValType.isBlank() -> p.textSecondary
                                isBroken -> p.warnAmber
                                else -> p.okGreen
                            },
                            fontSizeSp = 12
                        )
                        BadgePill(
                            text = "Batch: ${chosenBatch.ifBlank { "-" }}",
                            bg = p.uncountedBlueBg,
                            fg = p.uncountedBlue,
                            fontSizeSp = 12
                        )
                    }

                    if (showValEditor && activeSession.isActive) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = chosenValType.isBlank(),
                                onClick = { chosenValType = "" },
                                label = { Text("بدون ارزیابی", fontSize = 11.sp) }
                            )
                            knownValuationTypes.forEach { vt ->
                                FilterChip(
                                    selected = chosenValType.equals(vt, ignoreCase = true),
                                    onClick = { chosenValType = vt },
                                    label = { Text(vt, fontSize = 11.sp) }
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = chosenValType,
                                onValueChange = { chosenValType = it.take(30) },
                                label = { Text("Valuation Type", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = chosenBatch,
                                onValueChange = { chosenBatch = it.take(30) },
                                label = { Text("شماره بچ (Batch)", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Card 3: Location / Bin Selector
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = p.card),
                elevation = CardDefaults.cardElevation(2.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("محل قرارگیری / قفسه", fontWeight = FontWeight.Bold, color = p.primaryAccent, fontSize = 14.sp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.5.dp, if (locChanged) p.primary else p.border, RoundedCornerShape(10.dp))
                            .background(if (canEditLoc) p.card else p.inputBg)
                            .clickable(enabled = canEditLoc) { showBinPicker = true }
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (canEditLoc) Icons.Default.LocationOn else Icons.Default.Lock,
                                contentDescription = null,
                                tint = if (canEditLoc) p.primaryAccent else p.textMuted,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (selectedBin.isNotBlank()) "انبار: ${selectedWh.ifBlank { "-" }}  |  قفسه: $selectedBin"
                                else "انتخاب از لیست محل‌های مجاز...",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                color = if (canEditLoc) p.textPrimary else p.textMuted
                            )
                        }
                        Icon(
                            imageVector = if (canEditLoc) Icons.Default.CheckCircle else Icons.Default.Lock,
                            contentDescription = null,
                            tint = if (locChanged) p.okGreen else if (canEditLoc) p.primaryAccent else p.textMuted,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text(
                        text = when {
                            !canEditLoc -> "دسترسی ویرایش محل برای این کاربر یا سند قفل است."
                            locChanged -> "تغییر محل به $selectedWh / $selectedBin مجاز است ✓"
                            else -> "برای اصلاح محل قرارگیری (فقط از لیست مجاز) لمس کنید."
                        },
                        fontSize = 11.sp,
                        color = if (locChanged) p.okGreen else p.textMuted
                    )
                }
            }

            // Card 4: Inline Calculator + Clean Empty-Start Quantity Stepper + Live Anomaly Banner!
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = p.card),
                elevation = CardDefaults.cardElevation(2.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("تعداد شمارش شده", fontWeight = FontWeight.Bold, color = p.primaryAccent, fontSize = 14.sp)
                        if (canCount) {
                            TextButton(
                                onClick = { showCalculator = !showCalculator },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Icon(Icons.Default.Calculate, contentDescription = null, modifier = Modifier.size(16.dp), tint = p.primary)
                                Spacer(Modifier.width(4.dp))
                                Text(if (showCalculator) "بستن ماشین‌حساب" else "ماشین‌حساب بسته", fontSize = 11.sp, color = p.primary)
                            }
                        }
                    }

                    if (showCalculator && canCount) {
                        Column(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.sand).padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("محاسبه سریع: (تعداد بسته × در بسته) + تک", fontSize = 11.sp, color = p.primary, fontWeight = FontWeight.Medium)
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedTextField(
                                    value = calcPacks, onValueChange = { calcPacks = it },
                                    label = { Text("بسته", fontSize = 10.sp) }, singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = p.card, unfocusedContainerColor = p.card),
                                    modifier = Modifier.weight(1f)
                                )
                                Text("×", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = p.primary)
                                OutlinedTextField(
                                    value = calcPerPack, onValueChange = { calcPerPack = it },
                                    label = { Text("در بسته", fontSize = 10.sp) }, singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = p.card, unfocusedContainerColor = p.card),
                                    modifier = Modifier.weight(1f)
                                )
                                Text("+", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = p.primary)
                                OutlinedTextField(
                                    value = calcExtra, onValueChange = { calcExtra = it },
                                    label = { Text("تک", fontSize = 10.sp) }, singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = p.card, unfocusedContainerColor = p.card),
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("نتیجه: ${calcResult?.let { InventoryEngine.formatQty(it) } ?: "-"} ${item.uom}", fontWeight = FontWeight.Bold, color = p.primary, fontSize = 13.sp)
                                Button(
                                    onClick = {
                                        if (calcResult != null) {
                                            qtyText = InventoryEngine.formatQty(calcResult)
                                            showCalculator = false
                                        }
                                    },
                                    enabled = calcResult != null,
                                    colors = ButtonDefaults.buttonColors(containerColor = p.primary),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    shape = RoundedCornerShape(8.dp)
                                ) { Text("اعمال در تعداد", fontSize = 12.sp) }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalIconButton(
                            onClick = { adjustQty(1.0) },
                            enabled = canCount,
                            modifier = Modifier.size(44.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = p.sand, contentColor = p.primary)
                        ) { Icon(Icons.Default.Add, contentDescription = "افزایش") }

                        val boxBorder = when (liveAnomaly?.level) {
                            QtyCheckLevel.ERROR_TOO_LARGE -> p.conflictRed
                            QtyCheckLevel.WARN_ABNORMAL -> p.warnAmber
                            else -> p.border
                        }

                        Box(
                            modifier = Modifier
                                .widthIn(min = 130.dp, max = 190.dp)
                                .padding(horizontal = 12.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(p.inputBg)
                                .border(if (liveAnomaly?.level != null && liveAnomaly.level != QtyCheckLevel.OK) 2.dp else 1.dp, boxBorder, RoundedCornerShape(10.dp))
                                .padding(vertical = 8.dp, horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (qtyText.isEmpty()) {
                                Text(
                                    text = "0",
                                    fontFamily = PersianFontFamily,
                                    fontSize = 30.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = p.textMuted.copy(alpha = 0.45f),
                                    textAlign = TextAlign.Center
                                )
                            }
                            BasicTextField(
                                value = qtyText,
                                onValueChange = { newVal ->
                                    if (canCount) {
                                        val sanitized = InventoryEngine.sanitizeQtyInput(qtyText, newVal)
                                        if (sanitized != null) qtyText = sanitized
                                    }
                                },
                                enabled = canCount,
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                textStyle = TextStyle(
                                    fontFamily = PersianFontFamily,
                                    fontSize = 30.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (canCount) p.textPrimary else p.textMuted,
                                    textAlign = TextAlign.Center
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        FilledTonalIconButton(
                            onClick = { adjustQty(-1.0) },
                            enabled = canCount,
                            modifier = Modifier.size(44.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = p.sand, contentColor = p.wood)
                        ) { Icon(Icons.Default.Remove, contentDescription = "کاهش") }
                    }

                    // LIVE Inline Abnormal / Huge Number Warning Banner!
                    if (liveAnomaly != null && liveAnomaly.level != QtyCheckLevel.OK) {
                        val isErr = liveAnomaly.level == QtyCheckLevel.ERROR_TOO_LARGE
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isErr) p.conflictRedBg else p.warnAmberBg)
                                .border(1.dp, if (isErr) p.conflictRed else p.warnAmber, RoundedCornerShape(8.dp))
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (isErr) Icons.Default.Error else Icons.Default.Warning,
                                contentDescription = null,
                                tint = if (isErr) p.conflictRed else p.warnAmber,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = liveAnomaly.message,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isErr) p.conflictRed else p.warnAmber
                            )
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(1.0, 5.0, 10.0, 50.0).forEach { step ->
                            OutlinedButton(
                                onClick = { adjustQty(step) },
                                enabled = canCount,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(vertical = 6.dp)
                            ) { Text("+${step.toInt()}", fontWeight = FontWeight.Bold, fontSize = 13.sp) }
                        }
                    }

                    Text("واحد سنجش (قفل): ${item.uom}", fontSize = 12.sp, color = p.textSecondary, fontWeight = FontWeight.Medium)
                }
            }

            // Card 5: Condition Chips + Note
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = p.card),
                elevation = CardDefaults.cardElevation(2.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("وضعیت کالا و یادداشت", fontWeight = FontWeight.Bold, color = p.primaryAccent, fontSize = 14.sp)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ConditionChip("سالم", conditionStatus == ItemConditions.GOOD, p.okGreenBg, p.okGreen, activeSession.isActive, Modifier.weight(1f)) {
                            conditionStatus = ItemConditions.GOOD
                        }
                        ConditionChip("آسیب‌دیده", conditionStatus == ItemConditions.DAMAGED, p.warnAmberBg, p.warnAmber, activeSession.isActive, Modifier.weight(1f)) {
                            conditionStatus = ItemConditions.DAMAGED
                        }
                        ConditionChip("ضایعات", conditionStatus == ItemConditions.SCRAP, p.conflictRedBg, p.conflictRed, activeSession.isActive, Modifier.weight(1f)) {
                            conditionStatus = ItemConditions.SCRAP
                        }
                    }
                    OutlinedTextField(
                        value = noteText,
                        onValueChange = { noteText = it.take(120) },
                        enabled = activeSession.isActive,
                        label = { Text("یادداشت کوتاه (اختیاری)", fontSize = 12.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Save Button (Enforces Abnormal Qty Guard!)
            Button(
                onClick = {
                    val parsedQty: Double? = if (canCount) {
                        val norm = XlsxHelper.normalizePersianDigits(qtyText.trim())
                        if (norm.isEmpty()) {
                            Toast.makeText(context, "لطفاً تعداد شمارش را وارد کنید (برای موجودی صفر، عدد 0 را بزنید)", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        val d = norm.toDoubleOrNull()
                        if (d == null || d < 0.0) {
                            Toast.makeText(context, "لطفاً یک عدد معتبر (صحیح یا اعشاری) وارد کنید", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        d
                    } else null

                    if (!canCount && !locChanged) {
                        Toast.makeText(context, "تغییری در محل قرارگیری ثبت نشده است", Toast.LENGTH_SHORT).show()
                        return@Button
                    }

                    if (parsedQty != null) {
                        val check = InventoryEngine.evaluateQuantityAnomaly(parsedQty, abnormalQtyThreshold, item.expectedQtyBlind)
                        when (check.level) {
                            QtyCheckLevel.ERROR_TOO_LARGE -> {
                                Toast.makeText(context, check.message, Toast.LENGTH_LONG).show()
                                return@Button
                            }
                            QtyCheckLevel.WARN_ABNORMAL -> {
                                pendingAbnormalConfirm = parsedQty to check.message
                                return@Button
                            }
                            QtyCheckLevel.OK -> executeFinalSave(parsedQty)
                        }
                    } else {
                        executeFinalSave(null)
                    }
                },
                enabled = activeSession.isActive && (canCount || canEditLoc),
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = p.primaryAccent)
            ) {
                Icon(Icons.Default.Check, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("ثبت و ذخیره شمارش", fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }

            OutlinedButton(
                onClick = onBack,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(12.dp)
            ) { Text("انصراف", fontSize = 14.sp) }
        }
    }

    // Mandatory Abnormal Qty Confirmation Dialog
    if (pendingAbnormalConfirm != null) {
        val (qtyVal, reasonMsg) = pendingAbnormalConfirm!!
        AlertDialog(
            onDismissRequest = { pendingAbnormalConfirm = null },
            containerColor = p.card,
            title = { Text("⚠️ هشدار عدد غیرعادی", color = p.warnAmber, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "عدد واردشده: ${InventoryEngine.formatQty(qtyVal)} ${item.uom}\n\n$reasonMsg",
                    fontSize = 13.sp,
                    color = p.textPrimary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingAbnormalConfirm = null
                        executeFinalSave(qtyVal)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = p.primary)
                ) { Text("بله، عدد صحیح است و ثبت کن") }
            },
            dismissButton = {
                OutlinedButton(onClick = { pendingAbnormalConfirm = null }) { Text("اصلاح عدد") }
            }
        )
    }

    if (showBinPicker) {
        var locFilter by remember { mutableStateOf("") }
        val filteredLocs = allowedLocations.filter {
            locFilter.isBlank() || it.warehouseCode.contains(locFilter, ignoreCase = true) || it.locationCode.contains(locFilter, ignoreCase = true)
        }
        AlertDialog(
            onDismissRequest = { showBinPicker = false },
            containerColor = p.card,
            title = { Text("انتخاب محل قرارگیری مجاز") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = locFilter, onValueChange = { locFilter = it }, label = { Text("جستجوی کد انبار یا محل...") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (filteredLocs.isEmpty()) {
                        Text("محل مجازی یافت نشد. ابتدا در بخش «داده‌های پایه» محل‌ها را تعریف کنید.", color = p.conflictRed, fontSize = 12.sp)
                    } else {
                        LazyColumn(modifier = Modifier.heightIn(max = 280.dp)) {
                            items(filteredLocs) { loc ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selectedWh = loc.warehouseCode
                                            selectedBin = loc.locationCode
                                            showBinPicker = false
                                        }
                                        .padding(vertical = 10.dp, horizontal = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("انبار: ${loc.warehouseCode}", fontWeight = FontWeight.SemiBold, color = p.wood, fontSize = 13.sp)
                                    Text("قفسه: ${loc.locationCode}", fontWeight = FontWeight.Bold, color = p.primary, fontSize = 14.sp)
                                }
                                HorizontalDivider(color = p.divider)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showBinPicker = false }) { Text("بستن") } }
        )
    }
}

@Composable
private fun ManualUnlistedItemDialog(
    initialCode: String,
    allowedLocations: List<AllowedLocationEntity>,
    knownValuationTypes: List<String>,
    abnormalQtyThreshold: Double,
    onDismiss: () -> Unit,
    onSaveManual: (
        sapCode: String,
        legacyCode: String,
        desc: String,
        valType: String,
        batchNo: String,
        uom: String,
        wh: String,
        bin: String,
        qty: Double,
        condition: String,
        note: String
    ) -> Unit
) {
    val p = LocalAppPalette.current
    val context = LocalContext.current

    var sapCode by remember { mutableStateOf(initialCode) }
    var legacyCode by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var valType by remember { mutableStateOf("") }
    var batchNo by remember { mutableStateOf("") }
    var uom by remember { mutableStateOf("EA") }
    var wh by remember { mutableStateOf(allowedLocations.firstOrNull()?.warehouseCode ?: "WH01") }
    var bin by remember { mutableStateOf(allowedLocations.firstOrNull()?.locationCode ?: "") }
    var qtyText by remember { mutableStateOf("") }
    var condition by remember { mutableStateOf(ItemConditions.GOOD) }
    var note by remember { mutableStateOf("") }

    var showScanner by remember { mutableStateOf(false) }
    var showAbnormalConfirm by remember { mutableStateOf<Pair<Double, String>?>(null) }

    fun submitWithQty(q: Double) {
        onSaveManual(
            XlsxHelper.normalizePersianDigits(sapCode.trim()).take(40),
            XlsxHelper.normalizePersianDigits(legacyCode.trim()).take(40),
            desc.trim().ifBlank { "کالای دستی خارج از لیست" }.take(100),
            XlsxHelper.normalizePersianDigits(valType.trim()).uppercase(Locale.US).take(30),
            XlsxHelper.normalizePersianDigits(batchNo.trim()).uppercase(Locale.US).take(30),
            uom.trim().ifBlank { "EA" }.take(20),
            XlsxHelper.normalizePersianDigits(wh.trim()).uppercase(Locale.US).take(20),
            XlsxHelper.normalizePersianDigits(bin.trim()).uppercase(Locale.US).take(40),
            q,
            condition,
            note.trim().take(120)
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.card,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.AddCircle, contentDescription = null, tint = p.manualPurple)
                Text("ثبت دستی کالای خارج از لیست", fontWeight = FontWeight.Bold, color = p.manualPurple, fontSize = 15.sp)
            }
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = sapCode, onValueChange = { sapCode = it },
                        label = { Text("کد کالا / SAP *", fontSize = 12.sp) },
                        singleLine = true, modifier = Modifier.weight(1f)
                    )
                    FilledIconButton(
                        onClick = { showScanner = true },
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = p.primaryAccent, contentColor = Color.White)
                    ) { Icon(Icons.Default.QrCodeScanner, contentDescription = "اسکن بارکد") }
                }

                OutlinedTextField(value = legacyCode, onValueChange = { legacyCode = it }, label = { Text("کد قدیم (اختیاری)", fontSize = 12.sp) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("شرح کالا *", fontSize = 12.sp) }, singleLine = true, modifier = Modifier.fillMaxWidth())

                // Quick Valuation Chips
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    knownValuationTypes.forEach { vt ->
                        FilterChip(selected = valType.equals(vt, ignoreCase = true), onClick = { valType = vt }, label = { Text(vt, fontSize = 10.sp) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = valType, onValueChange = { valType = it }, label = { Text("Valuation", fontSize = 11.sp) }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = batchNo, onValueChange = { batchNo = it }, label = { Text("Batch (بچ)", fontSize = 11.sp) }, singleLine = true, modifier = Modifier.weight(1f))
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = qtyText,
                        onValueChange = { newVal ->
                            val san = InventoryEngine.sanitizeQtyInput(qtyText, newVal)
                            if (san != null) qtyText = san
                        },
                        label = { Text("تعداد شمارش *", fontSize = 12.sp) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1.2f)
                    )
                    OutlinedTextField(value = uom, onValueChange = { uom = it }, label = { Text("واحد", fontSize = 11.sp) }, singleLine = true, modifier = Modifier.weight(1f))
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    listOf("SHEET", "EA", "KG", "M", "BOX").forEach { unit ->
                        FilterChip(selected = uom.equals(unit, ignoreCase = true), onClick = { uom = unit }, label = { Text(unit, fontSize = 10.sp) })
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = wh, onValueChange = { wh = it }, label = { Text("کد انبار", fontSize = 12.sp) }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = bin, onValueChange = { bin = it }, label = { Text("محل قرارگیری", fontSize = 12.sp) }, singleLine = true, modifier = Modifier.weight(1.2f))
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ConditionChip("سالم", condition == ItemConditions.GOOD, p.okGreenBg, p.okGreen, true, Modifier.weight(1f)) { condition = ItemConditions.GOOD }
                    ConditionChip("آسیب‌دیده", condition == ItemConditions.DAMAGED, p.warnAmberBg, p.warnAmber, true, Modifier.weight(1f)) { condition = ItemConditions.DAMAGED }
                    ConditionChip("ضایعات", condition == ItemConditions.SCRAP, p.conflictRedBg, p.conflictRed, true, Modifier.weight(1f)) { condition = ItemConditions.SCRAP }
                }

                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("یادداشت (اختیاری)", fontSize = 12.sp) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(
                colors = ButtonDefaults.buttonColors(containerColor = p.manualPurple),
                onClick = {
                    val c = XlsxHelper.normalizePersianDigits(sapCode.trim())
                    val q = XlsxHelper.normalizePersianDigits(qtyText.trim()).toDoubleOrNull()
                    if (c.isBlank()) {
                        Toast.makeText(context, "کد کالا الزامی است", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    if (q == null || q < 0.0) {
                        Toast.makeText(context, "تعداد شمارش معتبر وارد کنید", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    val check = InventoryEngine.evaluateQuantityAnomaly(q, abnormalQtyThreshold, null)
                    when (check.level) {
                        QtyCheckLevel.ERROR_TOO_LARGE -> Toast.makeText(context, check.message, Toast.LENGTH_LONG).show()
                        QtyCheckLevel.WARN_ABNORMAL -> showAbnormalConfirm = q to check.message
                        QtyCheckLevel.OK -> submitWithQty(q)
                    }
                }
            ) { Text("ثبت کالای دستی") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف") } }
    )

    if (showScanner) {
        BarcodeScannerDialog(
            onBarcodeScanned = { scanned ->
                sapCode = XlsxHelper.normalizePersianDigits(scanned.trim())
                showScanner = false
            },
            onDismiss = { showScanner = false }
        )
    }

    if (showAbnormalConfirm != null) {
        val (qv, msg) = showAbnormalConfirm!!
        AlertDialog(
            onDismissRequest = { showAbnormalConfirm = null },
            containerColor = p.card,
            title = { Text("⚠️ هشدار عدد غیرعادی", color = p.warnAmber, fontWeight = FontWeight.Bold) },
            text = { Text("عدد واردشده: ${InventoryEngine.formatQty(qv)}\n\n$msg") },
            confirmButton = {
                Button(
                    onClick = {
                        showAbnormalConfirm = null
                        submitWithQty(qv)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = p.primary)
                ) { Text("بله، ثبت کن") }
            },
            dismissButton = { OutlinedButton(onClick = { showAbnormalConfirm = null }) { Text("اصلاح") } }
        )
    }
}

@Composable
private fun ConditionChip(
    label: String,
    selected: Boolean,
    activeBg: Color,
    activeFg: Color,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val p = LocalAppPalette.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) activeBg else p.inputBg)
            .border(width = if (selected) 1.5.dp else 1.dp, color = if (selected) activeFg else p.border, shape = RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) activeFg else p.textSecondary,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            fontSize = 12.sp
        )
    }
}
