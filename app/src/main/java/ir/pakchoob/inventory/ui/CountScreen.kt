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
import ir.pakchoob.inventory.util.JalaliDateUtil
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
    preselectedSapCode: String? = null,
    onClearPreselected: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var countMode by remember { mutableStateOf(CountMode.SEARCH) }
    var searchQuery by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf(SearchFilter.ALL) }
    var selectedItem by remember { mutableStateOf<MasterItemEntity?>(null) }
    var entryMatchHint by remember { mutableStateOf("SEARCH_MATCH") }

    // Shelf Mode state
    var selectedShelfWh by remember { mutableStateOf("") }
    var selectedShelfBin by remember { mutableStateOf("") }
    var showShelfPicker by remember { mutableStateOf(false) }

    val sessionStockMap = remember(sessionStocks) { sessionStocks.associateBy { it.sapMaterialCode } }
    val countsBySap = remember(countLogs) { countLogs.groupingBy { it.sapMaterialCode }.eachCount() }
    val lastLogBySap = remember(countLogs) { countLogs.associateBy { it.sapMaterialCode } }

    // Support direct jump from ReportScreen Uncounted list
    LaunchedEffect(preselectedSapCode, masterItems) {
        if (!preselectedSapCode.isNullOrBlank()) {
            val found = masterItems.firstOrNull { it.sapMaterialCode == preselectedSapCode }
            if (found != null) {
                selectedItem = found
                entryMatchHint = "UNCOUNTED_REVIEW"
                onClearPreselected()
            }
        }
    }

    // Build unified shelf options (allowedLocations + any locations present on items)
    val allShelves = remember(allowedLocations, masterItems) {
        val set = linkedSetOf<Pair<String, String>>()
        allowedLocations.forEach { set.add(it.warehouseCode to it.locationCode) }
        masterItems.forEach {
            if (it.defaultBinLocation.isNotBlank()) {
                set.add(it.warehouseCode.ifBlank { "-" } to it.defaultBinLocation)
            }
        }
        set.toList().sortedWith(compareBy({ it.first }, { it.second }))
    }

    // Auto-select first shelf when entering Shelf Mode
    LaunchedEffect(countMode, allShelves) {
        if (countMode == CountMode.SHELF && selectedShelfBin.isBlank() && allShelves.isNotEmpty()) {
            selectedShelfWh = allShelves.first().first
            selectedShelfBin = allShelves.first().second
        }
    }

    // Smart multi-field, multi-word, leading-zero-agnostic search
    val filteredItems = remember(searchQuery, activeFilter, masterItems, sessionStockMap, countsBySap) {
        val normQuery = XlsxHelper.normalizePersianDigits(searchQuery.trim()).lowercase(Locale.US)
        val strippedQuery = AppPrefs.stripLeadingZeros(normQuery)
        val tokens = normQuery.split(Regex("\\s+")).filter { it.isNotBlank() }

        val baseList = masterItems.filter { item ->
            when (activeFilter) {
                SearchFilter.ALL -> true
                SearchFilter.SESSION_ONLY -> sessionStockMap.isEmpty() || item.sapMaterialCode in sessionStockMap
                SearchFilter.UNCOUNTED -> (countsBySap[item.sapMaterialCode] ?: 0) == 0 &&
                    (sessionStockMap.isEmpty() || item.sapMaterialCode in sessionStockMap)
                SearchFilter.CONFLICTS -> item.legacyConflict
                SearchFilter.MISSING_LOC -> item.locationMissing
            }
        }

        if (tokens.isEmpty()) {
            if (activeFilter == SearchFilter.ALL) baseList.take(40) else baseList.take(100)
        } else {
            baseList.filter { item ->
                val sapLower = item.sapMaterialCode.lowercase(Locale.US)
                val sapNormLower = item.sapNormalizedCode.lowercase(Locale.US)
                val legacyLower = item.legacyCode.lowercase(Locale.US)
                val descLower = item.description.lowercase(Locale.US)
                val whLower = item.warehouseCode.lowercase(Locale.US)
                val binLower = item.defaultBinLocation.lowercase(Locale.US)

                val directCodeMatch = sapLower.contains(normQuery) ||
                    sapNormLower.contains(strippedQuery) ||
                    legacyLower.contains(normQuery) ||
                    binLower.contains(normQuery) ||
                    whLower.contains(normQuery)

                val allTokensInText = tokens.all { t ->
                    val tStripped = AppPrefs.stripLeadingZeros(t)
                    sapLower.contains(t) || sapNormLower.contains(tStripped) ||
                        legacyLower.contains(t) || descLower.contains(t) ||
                        whLower.contains(t) || binLower.contains(t)
                }
                directCodeMatch || allTokensInText
            }.sortedWith(
                compareBy<MasterItemEntity>(
                    {
                        when {
                            it.sapNormalizedCode.equals(strippedQuery, ignoreCase = true) ||
                                it.sapMaterialCode.equals(normQuery, ignoreCase = true) -> 0
                            it.legacyCode.equals(normQuery, ignoreCase = true) -> 1
                            it.sapNormalizedCode.startsWith(strippedQuery, ignoreCase = true) -> 2
                            it.legacyCode.startsWith(normQuery, ignoreCase = true) -> 3
                            else -> 4
                        }
                    },
                    { it.sapNormalizedCode }
                )
            ).take(80)
        }
    }

    // Shelf Mode items
    val shelfItems = remember(selectedShelfWh, selectedShelfBin, masterItems, sessionStockMap) {
        if (selectedShelfBin.isBlank()) emptyList()
        else masterItems.filter { item ->
            val stock = sessionStockMap[item.sapMaterialCode]
            val itemWh = stock?.warehouseCode?.ifBlank { item.warehouseCode } ?: item.warehouseCode
            val itemBin = stock?.binLocation?.ifBlank { item.defaultBinLocation } ?: item.defaultBinLocation
            itemBin.equals(selectedShelfBin, ignoreCase = true) &&
                (selectedShelfWh == "-" || selectedShelfWh.isBlank() || itemWh.equals(selectedShelfWh, ignoreCase = true))
        }.sortedWith(compareBy({ (countsBySap[it.sapMaterialCode] ?: 0) > 0 }, { it.sapNormalizedCode }))
    }

    if (selectedItem != null) {
        CountEntryView(
            item = selectedItem!!,
            sessionStock = sessionStockMap[selectedItem!!.sapMaterialCode],
            companyCode = companyCode,
            activeSession = activeSession,
            activeUser = activeUser,
            allowedLocations = allowedLocations,
            previousCountTimes = countsBySap[selectedItem!!.sapMaterialCode] ?: 0,
            searchQuery = searchQuery,
            defaultMatchHint = entryMatchHint,
            onBack = { selectedItem = null },
            onSave = { parsedQty, newWh, newBin, locChanged, condition, note, matchSource ->
                val item = selectedItem!!
                val stock = sessionStockMap[item.sapMaterialCode]
                val effectiveUom = stock?.uom?.ifBlank { item.uom } ?: item.uom
                val origWh = stock?.warehouseCode?.ifBlank { item.warehouseCode } ?: item.warehouseCode
                val origBin = stock?.binLocation?.ifBlank { item.defaultBinLocation } ?: item.defaultBinLocation

                scope.launch {
                    withContext(Dispatchers.IO) {
                        dao.insertCountLog(
                            CountLogEntity(
                                companyCode = companyCode,
                                sessionNo = activeSession.sessionNo,
                                sessionDate = activeSession.sessionDate,
                                deviceMac = prefs.getEffectiveDeviceMac(),
                                deviceUid = prefs.getDeviceUid(),
                                operatorUsername = activeUser.username,
                                operatorName = activeUser.fullName,
                                sapMaterialCode = item.sapMaterialCode, // Full leading zeros preserved!
                                legacyCode = item.legacyCode,
                                description = item.description,
                                uom = effectiveUom,
                                originalWarehouse = origWh,
                                originalLocation = origBin,
                                updatedWarehouse = newWh,
                                updatedLocation = newBin,
                                locationChanged = locChanged,
                                countedQty = parsedQty,
                                conditionStatus = condition,
                                note = note.trim(),
                                matchSource = matchSource,
                                legacyConflictFlag = item.legacyConflict,
                                locationMissingFlag = item.locationMissing && !locChanged,
                                countedAt = JalaliDateUtil.nowShamsiTimestamp()
                            )
                        )
                        if (locChanged && newBin.isNotBlank()) {
                            dao.updateMasterLocation(companyCode, item.sapMaterialCode, newWh, newBin)
                        }
                    }
                    Toast.makeText(context, "شمارش با موفقیت ذخیره شد ✅", Toast.LENGTH_SHORT).show()
                    selectedItem = null
                }
            }
        )
        return
    }

    // Main Count Tab Layout (Mode Switcher + List + Bottom Recent Counts Strip)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PakChoobCream)
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!activeSession.isActive) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(ConflictRedBg)
                        .border(1.dp, ConflictRed, RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = ConflictRed, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "سند ${activeSession.sessionNo} غیرفعال است؛ ثبت شمارش قفل و فقط دانلود/اشتراک‌گذاری مجاز است.",
                        color = ConflictRed,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            // V3 Mode Switcher: Search Mode vs Shelf-by-Shelf Mode
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White)
                    .border(1.dp, Color(0xFFE2E8F0), RoundedCornerShape(12.dp))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                CountMode.entries.forEach { mode ->
                    val isSelected = countMode == mode
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (isSelected) PakChoobTeal else Color.Transparent)
                            .clickable { countMode = mode }
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (mode == CountMode.SEARCH) Icons.Default.Search else Icons.Default.GridView,
                            contentDescription = null,
                            tint = if (isSelected) Color.White else PakChoobGreen,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = mode.label,
                            color = if (isSelected) Color.White else PakChoobGreen,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            if (countMode == CountMode.SEARCH) {
                // --- SEARCH MODE ---
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Color.White,
                        unfocusedContainerColor = Color.White
                    ),
                    placeholder = { Text("جستجوی کد SAP، کد قدیم، شرح یا محل...", fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = PakChoobTeal) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Default.Clear, contentDescription = "پاک کردن")
                            }
                        }
                    },
                    singleLine = true
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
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
                            .background(ConflictRedBg)
                            .border(1.dp, ConflictRed, RoundedCornerShape(10.dp))
                            .padding(9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(ConflictRed))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "توجه: کد قدیم به بیش از یک کد SAP متصل است. لطفاً کالای دقیق را انتخاب کنید.",
                            color = ConflictRed,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                if (masterItems.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "هنوز کالایی برای شرکت $companyCode بارگذاری نشده است.\nاز تب «داده‌های پایه» اکسل کالاها را آپلود کنید.",
                            color = Color.Gray,
                            textAlign = TextAlign.Center
                        )
                    }
                } else if (filteredItems.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("کالایی با این جستجو یا فیلتر یافت نشد.", color = Color.Gray)
                    }
                } else {
                    Text("نمایش ${filteredItems.size} از ${masterItems.size} کالا", fontSize = 11.sp, color = Color.Gray)
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                        items(filteredItems, key = { it.id }) { item ->
                            ItemRowCard(
                                item = item,
                                prevCount = countsBySap[item.sapMaterialCode] ?: 0,
                                lastLog = lastLogBySap[item.sapMaterialCode],
                                inSession = item.sapMaterialCode in sessionStockMap,
                                onClick = {
                                    entryMatchHint = "SEARCH_MATCH"
                                    selectedItem = item
                                }
                            )
                        }
                    }
                }
            } else {
                // --- V3 SHELF-BY-SHELF MODE ---
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showShelfPicker = true },
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(2.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.LocationOn, contentDescription = null, tint = PakChoobTeal)
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text("قفسه / محل انتخاب‌شده:", fontSize = 11.sp, color = Color.Gray)
                                Text(
                                    text = if (selectedShelfBin.isNotBlank()) "انبار: $selectedShelfWh  |  قفسه: $selectedShelfBin"
                                    else "انتخاب قفسه برای شمارش...",
                                    fontWeight = FontWeight.Bold,
                                    color = PakChoobGreen,
                                    fontSize = 14.sp
                                )
                            }
                        }
                        Text(
                            text = "تغییر قفسه",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = PakChoobTeal,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(PakChoobSoft)
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }

                // Live Shelf Progress Bar
                val totalOnShelf = shelfItems.size
                val countedOnShelf = shelfItems.count { (countsBySap[it.sapMaterialCode] ?: 0) > 0 }
                val progress = if (totalOnShelf > 0) countedOnShelf.toFloat() / totalOnShelf.toFloat() else 0f
                val pct = (progress * 100).toInt()

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(1.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                text = "پیشرفت شمارش قفسه: $countedOnShelf از $totalOnShelf قلم",
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = PakChoobGreen
                            )
                            Text(
                                text = "$pct%",
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = if (pct == 100 && totalOnShelf > 0) OkGreen else PakChoobTeal
                            )
                        }
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = if (pct == 100 && totalOnShelf > 0) OkGreen else PakChoobTeal,
                            trackColor = PakChoobSoft
                        )
                    }
                }

                if (shelfItems.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "کالایی روی این قفسه ثبت نشده است.\nقفسه دیگری را انتخاب کنید.",
                            color = Color.Gray,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                        items(shelfItems, key = { it.id }) { item ->
                            ItemRowCard(
                                item = item,
                                prevCount = countsBySap[item.sapMaterialCode] ?: 0,
                                lastLog = lastLogBySap[item.sapMaterialCode],
                                inSession = item.sapMaterialCode in sessionStockMap,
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

        // V3 Recent Counts Strip ("آخرین شمارش‌ها") pinned at bottom of Count Tab
        if (countLogs.isNotEmpty()) {
            Surface(
                color = Color.White,
                shadowElevation = 4.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(Icons.Default.History, contentDescription = null, tint = PakChoobTeal, modifier = Modifier.size(15.dp))
                        Text("آخرین شمارش‌ها:", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = PakChoobGreen)
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(countLogs.take(6), key = { it.id }) { log ->
                            val dotColor = when (log.conditionStatus) {
                                ItemConditions.DAMAGED -> WarnAmber
                                ItemConditions.SCRAP -> ConflictRed
                                else -> OkGreen
                            }
                            Column(
                                modifier = Modifier
                                    .widthIn(min = 128.dp, max = 165.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(PakChoobCream)
                                    .border(1.dp, Color(0xFFE2E8F0), RoundedCornerShape(10.dp))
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
                                        color = PakChoobGreen
                                    )
                                }
                                Text(
                                    text = "${log.countedQty?.let { formatNumberClean(it) } ?: "محل"} ${log.uom}  •  ${JalaliDateUtil.timeOnly(log.countedAt)}",
                                    fontSize = 10.sp,
                                    color = Color(0xFF475569)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Shelf Picker Dialog
    if (showShelfPicker) {
        var shelfFilter by remember { mutableStateOf("") }
        val filtered = allShelves.filter { (wh, bin) ->
            shelfFilter.isBlank() ||
                wh.contains(shelfFilter, ignoreCase = true) ||
                bin.contains(shelfFilter, ignoreCase = true)
        }
        AlertDialog(
            onDismissRequest = { showShelfPicker = false },
            title = { Text("انتخاب قفسه برای شمارش") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = shelfFilter,
                        onValueChange = { shelfFilter = it },
                        label = { Text("جستجوی انبار یا کد قفسه...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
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
                                Text("انبار: $wh", fontWeight = FontWeight.SemiBold, color = PakChoobWood, fontSize = 13.sp)
                                Text("قفسه: $bin", fontWeight = FontWeight.Bold, color = PakChoobGreen, fontSize = 14.sp)
                            }
                            HorizontalDivider()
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
    item: MasterItemEntity,
    prevCount: Int,
    lastLog: CountLogEntity?,
    inSession: Boolean,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(2.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "کد SAP: ${item.sapNormalizedCode}",
                    fontWeight = FontWeight.Bold,
                    color = PakChoobGreen,
                    fontSize = 14.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (item.legacyConflict) BadgePill("🔴 تداخل", ConflictRedBg, ConflictRed)
                    if (item.locationMissing) BadgePill("⚠️ محل نامعتبر", WarnAmberBg, WarnAmber)
                    when {
                        prevCount > 1 -> BadgePill("🟠 $prevCount بار شمارش", RecountOrangeBg, RecountOrange)
                        prevCount == 1 -> BadgePill(
                            text = "✅ ${lastLog?.countedQty?.let { formatNumberClean(it) } ?: "ثبت شد"}",
                            bg = OkGreenBg,
                            fg = OkGreen
                        )
                        inSession -> BadgePill("🔵 مانده", UncountedBlueBg, UncountedBlue)
                    }
                }
            }
            if (item.legacyCode.isNotBlank()) {
                Text("کد قدیم: ${item.legacyCode}", fontSize = 12.sp, color = PakChoobWood)
            }
            Text(text = item.description, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("واحد: ${item.uom}", fontSize = 12.sp, color = Color.DarkGray)
                Text(
                    text = "انبار: ${item.warehouseCode.ifBlank { "-" }}  |  محل: ${item.defaultBinLocation.ifBlank { "-" }}",
                    fontSize = 12.sp,
                    color = if (item.locationMissing) WarnAmber else Color.DarkGray
                )
            }
        }
    }
}

@Composable
private fun BadgePill(text: String, bg: Color, fg: Color) {
    Text(
        text = text,
        color = fg,
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

// V3 Upgraded Count Entry View: Inline Quick Calculator + Condition Chips + Note + Clean Pak Choob UI
@Composable
private fun CountEntryView(
    item: MasterItemEntity,
    sessionStock: SessionStockEntity?,
    companyCode: String,
    activeSession: InventorySessionEntity,
    activeUser: UserEntity,
    allowedLocations: List<AllowedLocationEntity>,
    previousCountTimes: Int,
    searchQuery: String,
    defaultMatchHint: String,
    onBack: () -> Unit,
    onSave: (Double?, String, String, Boolean, String, String, String) -> Unit
) {
    val context = LocalContext.current

    val effectiveUom = sessionStock?.uom?.ifBlank { item.uom } ?: item.uom
    val origWh = sessionStock?.warehouseCode?.ifBlank { item.warehouseCode } ?: item.warehouseCode
    val origBin = sessionStock?.binLocation?.ifBlank { item.defaultBinLocation } ?: item.defaultBinLocation

    val canCount = activeSession.isActive && (activeUser.canCount || activeUser.isAdmin)
    val canEditLoc = activeSession.isActive && (activeUser.canEditLocation || activeUser.isAdmin)

    var qtyText by remember(item.id) { mutableStateOf("0") }
    var selectedWh by remember(item.id) { mutableStateOf(origWh) }
    var selectedBin by remember(item.id) { mutableStateOf(origBin) }
    var showBinPicker by remember { mutableStateOf(false) }

    // V3 Inline Quick Calculator state: (packs × perPack) + extra = calcResult
    var showCalculator by remember { mutableStateOf(false) }
    var calcPacks by remember(item.id) { mutableStateOf("") }
    var calcPerPack by remember(item.id) { mutableStateOf("") }
    var calcExtra by remember(item.id) { mutableStateOf("") }

    val calcResult: Double? = remember(calcPacks, calcPerPack, calcExtra) {
        val a = XlsxHelper.normalizePersianDigits(calcPacks).toDoubleOrNull()
        val b = XlsxHelper.normalizePersianDigits(calcPerPack).toDoubleOrNull()
        val c = XlsxHelper.normalizePersianDigits(calcExtra).toDoubleOrNull() ?: 0.0
        if (a != null && b != null) (a * b) + c else if (calcExtra.isNotBlank()) c else null
    }

    // V3 Condition & Note state
    var conditionStatus by remember(item.id) { mutableStateOf(ItemConditions.GOOD) }
    var noteText by remember(item.id) { mutableStateOf("") }

    val locChanged = selectedWh.trim() != origWh.trim() || selectedBin.trim() != origBin.trim()

    fun adjustQty(delta: Double) {
        val current = XlsxHelper.normalizePersianDigits(qtyText).toDoubleOrNull() ?: 0.0
        val next = (current + delta).coerceAtLeast(0.0)
        qtyText = formatNumberClean(next)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PakChoobCream)
    ) {
        // Pak Choob Teal-Green Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(PakChoobGreen)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.ArrowForward, contentDescription = "بازگشت", tint = Color.White)
                }
                Spacer(Modifier.width(4.dp))
                Text("ثبت شمارش انبار", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            Text(
                text = "شرکت: $companyCode | سند: ${activeSession.sessionNo}",
                color = Color.White,
                fontSize = 11.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White.copy(alpha = 0.18f))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }

        // Subtitle Bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.White)
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Text(
                text = "کالا: ${item.description} (${item.sapNormalizedCode}${if (item.legacyCode.isNotBlank()) " | ${item.legacyCode}" else ""})",
                fontSize = 12.sp,
                color = Color(0xFF334155),
                fontWeight = FontWeight.Medium
            )
        }
        HorizontalDivider(color = Color(0xFFE2E8F0))

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!activeSession.isActive) {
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
                    Text("این شماره انبارگردانی غیرفعال است و امکان ثبت شمارش وجود ندارد.", color = ConflictRed, fontSize = 12.sp)
                }
            }

            // Card 1: Item Info (Blind Stock - NEVER displays expectedQty!)
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(2.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("اطلاعات کالا", fontWeight = FontWeight.Bold, color = PakChoobGreen, fontSize = 14.sp)
                    HorizontalDivider(color = Color(0xFFF1F5F9))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("کد SAP: ${item.sapNormalizedCode}", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("کد قدیم: ${item.legacyCode.ifBlank { "-" }}", fontSize = 12.sp, color = PakChoobWood)
                            if (item.legacyConflict) {
                                Spacer(Modifier.width(6.dp))
                                Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(ConflictRed))
                            }
                        }
                    }
                    Text("شرح: ${item.description}", fontSize = 13.sp)
                    Text(
                        text = "محل پیش‌فرض در سیستم: ${origWh.ifBlank { "-" }} / ${origBin.ifBlank { "-" }}",
                        fontSize = 12.sp,
                        color = Color(0xFF475569)
                    )
                    if (item.locationMissing) {
                        Text(
                            text = "⚠️ محل پیش‌فرض در اطلاعات پایه تعریف نشده است.",
                            color = WarnAmber,
                            fontSize = 11.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(WarnAmberBg)
                                .padding(7.dp)
                        )
                    }
                    if (previousCountTimes > 0) {
                        Text(
                            text = "🟠 این کالا قبلاً $previousCountTimes بار در سند ${activeSession.sessionNo} شمارش شده است؛ ثبت مجدد در ردیف جدید ذخیره می‌شود.",
                            color = RecountOrange,
                            fontSize = 11.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(RecountOrangeBg)
                                .padding(7.dp)
                        )
                    }
                }
            }

            // Card 2: Location / Bin Selector
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(2.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("محل قرارگیری / قفسه", fontWeight = FontWeight.Bold, color = PakChoobGreen, fontSize = 14.sp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .border(
                                1.5.dp,
                                if (locChanged) PakChoobTeal else Color(0xFFCBD5E1),
                                RoundedCornerShape(10.dp)
                            )
                            .background(if (canEditLoc) Color.White else Color(0xFFF8FAFC))
                            .clickable(enabled = canEditLoc) { showBinPicker = true }
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (canEditLoc) Icons.Default.LocationOn else Icons.Default.Lock,
                                contentDescription = null,
                                tint = if (canEditLoc) PakChoobTeal else Color.Gray,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (selectedBin.isNotBlank()) "انبار: ${selectedWh.ifBlank { "-" }}  |  قفسه: $selectedBin"
                                else "انتخاب از لیست محل‌های مجاز...",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                color = if (canEditLoc) Color(0xFF1E293B) else Color.Gray
                            )
                        }
                        Icon(
                            imageVector = if (canEditLoc) Icons.Default.CheckCircle else Icons.Default.Lock,
                            contentDescription = null,
                            tint = if (locChanged) OkGreen else if (canEditLoc) PakChoobTeal else Color.Gray,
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
                        color = if (locChanged) OkGreen else Color.Gray
                    )
                }
            }

            // Card 3: V3 Inline Quick Calculator + Counted Quantity Stepper
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(2.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("تعداد شمارش شده", fontWeight = FontWeight.Bold, color = PakChoobGreen, fontSize = 14.sp)
                        if (canCount) {
                            TextButton(
                                onClick = { showCalculator = !showCalculator },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Icon(Icons.Default.Calculate, contentDescription = null, modifier = Modifier.size(16.dp), tint = PakChoobTeal)
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = if (showCalculator) "بستن ماشین‌حساب" else "ماشین‌حساب پالت/بسته",
                                    fontSize = 11.sp,
                                    color = PakChoobTeal
                                )
                            }
                        }
                    }

                    // V3 Inline Quick Calculator (e.g. 6 × 25 + 4 = 154)
                    if (showCalculator && canCount) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(PakChoobSoft)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "محاسبه سریع: (تعداد بسته × تعداد در بسته) + تک",
                                fontSize = 11.sp,
                                color = PakChoobGreen,
                                fontWeight = FontWeight.Medium
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OutlinedTextField(
                                    value = calcPacks,
                                    onValueChange = { calcPacks = it },
                                    label = { Text("بسته", fontSize = 10.sp) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White),
                                    modifier = Modifier.weight(1f)
                                )
                                Text("×", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = PakChoobGreen)
                                OutlinedTextField(
                                    value = calcPerPack,
                                    onValueChange = { calcPerPack = it },
                                    label = { Text("در بسته", fontSize = 10.sp) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White),
                                    modifier = Modifier.weight(1f)
                                )
                                Text("+", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = PakChoobGreen)
                                OutlinedTextField(
                                    value = calcExtra,
                                    onValueChange = { calcExtra = it },
                                    label = { Text("تک", fontSize = 10.sp) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White),
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "نتیجه: ${calcResult?.let { formatNumberClean(it) } ?: "-"} $effectiveUom",
                                    fontWeight = FontWeight.Bold,
                                    color = PakChoobGreen,
                                    fontSize = 13.sp
                                )
                                Button(
                                    onClick = {
                                        if (calcResult != null) {
                                            qtyText = formatNumberClean(calcResult)
                                            showCalculator = false
                                        }
                                    },
                                    enabled = calcResult != null,
                                    colors = ButtonDefaults.buttonColors(containerColor = PakChoobTeal),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text("اعمال در تعداد", fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    // Main Big Centered Stepper
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalIconButton(
                            onClick = { adjustQty(1.0) },
                            enabled = canCount,
                            modifier = Modifier.size(44.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = PakChoobSoft,
                                contentColor = PakChoobGreen
                            )
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "افزایش")
                        }

                        Box(
                            modifier = Modifier
                                .widthIn(min = 120.dp, max = 180.dp)
                                .padding(horizontal = 12.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (canCount) Color(0xFFF8FAFC) else Color(0xFFF1F5F9))
                                .border(1.dp, Color(0xFFE2E8F0), RoundedCornerShape(10.dp))
                                .padding(vertical = 8.dp, horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            BasicTextField(
                                value = qtyText,
                                onValueChange = { newVal ->
                                    if (canCount) {
                                        val clean = XlsxHelper.normalizePersianDigits(newVal)
                                        if (clean.isEmpty() || clean.matches(Regex("^\\d*\\.?\\d*$"))) {
                                            qtyText = clean
                                        }
                                    }
                                },
                                enabled = canCount,
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                textStyle = TextStyle(
                                    fontFamily = PersianFontFamily,
                                    fontSize = 30.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (canCount) Color(0xFF0F172A) else Color.Gray,
                                    textAlign = TextAlign.Center
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        FilledTonalIconButton(
                            onClick = { adjustQty(-1.0) },
                            enabled = canCount,
                            modifier = Modifier.size(44.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = PakChoobSand,
                                contentColor = PakChoobWood
                            )
                        ) {
                            Icon(Icons.Default.Remove, contentDescription = "کاهش")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(1.0, 5.0, 10.0, 50.0).forEach { step ->
                            OutlinedButton(
                                onClick = { adjustQty(step) },
                                enabled = canCount,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(vertical = 6.dp)
                            ) {
                                Text("+${step.toInt()}", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }
                    }

                    Text(
                        text = "واحد سنجش (قفل): $effectiveUom",
                        fontSize = 12.sp,
                        color = Color(0xFF475569),
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            // Card 4: V3 Item Condition Chips + Optional Note
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(2.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("وضعیت کالا و یادداشت", fontWeight = FontWeight.Bold, color = PakChoobGreen, fontSize = 14.sp)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ConditionChip(
                            label = "سالم",
                            selected = conditionStatus == ItemConditions.GOOD,
                            activeBg = OkGreenBg,
                            activeFg = OkGreen,
                            enabled = activeSession.isActive,
                            modifier = Modifier.weight(1f)
                        ) { conditionStatus = ItemConditions.GOOD }

                        ConditionChip(
                            label = "آسیب‌دیده",
                            selected = conditionStatus == ItemConditions.DAMAGED,
                            activeBg = WarnAmberBg,
                            activeFg = WarnAmber,
                            enabled = activeSession.isActive,
                            modifier = Modifier.weight(1f)
                        ) { conditionStatus = ItemConditions.DAMAGED }

                        ConditionChip(
                            label = "ضایعات",
                            selected = conditionStatus == ItemConditions.SCRAP,
                            activeBg = ConflictRedBg,
                            activeFg = ConflictRed,
                            enabled = activeSession.isActive,
                            modifier = Modifier.weight(1f)
                        ) { conditionStatus = ItemConditions.SCRAP }
                    }

                    OutlinedTextField(
                        value = noteText,
                        onValueChange = { noteText = it.take(120) },
                        enabled = activeSession.isActive,
                        label = { Text("یادداشت کوتاه (اختیاری - مثلاً لب‌پریدگی یا رطوبت)", fontSize = 12.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Primary Save Button
            Button(
                onClick = {
                    val parsedQty: Double? = if (canCount) {
                        val norm = XlsxHelper.normalizePersianDigits(qtyText.trim())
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

                    val qNorm = XlsxHelper.normalizePersianDigits(searchQuery.trim())
                    val qStripped = AppPrefs.stripLeadingZeros(qNorm)
                    val matchSource = when {
                        defaultMatchHint == "SHELF_MODE" -> "SHELF_MODE"
                        defaultMatchHint == "UNCOUNTED_REVIEW" -> "UNCOUNTED_REVIEW"
                        item.sapMaterialCode.equals(qNorm, ignoreCase = true) ||
                            item.sapNormalizedCode.equals(qStripped, ignoreCase = true) -> "SAP_DIRECT"
                        item.legacyConflict -> "LEGACY_CONFLICT_RESOLVED"
                        item.legacyCode.equals(qNorm, ignoreCase = true) -> "LEGACY_DIRECT"
                        else -> "SEARCH_MATCH"
                    }

                    onSave(parsedQty, selectedWh.trim(), selectedBin.trim(), locChanged, conditionStatus, noteText, matchSource)
                },
                enabled = activeSession.isActive && (canCount || canEditLoc),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PakChoobTeal)
            ) {
                Icon(Icons.Default.Check, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("ثبت و ذخیره شمارش", fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }

            OutlinedButton(
                onClick = onBack,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("انصراف", fontSize = 14.sp)
            }
        }
    }

    // Searchable Allowed Locations Dialog (RTL: Warehouse -> Location)
    if (showBinPicker) {
        var locFilter by remember { mutableStateOf("") }
        val filteredLocs = allowedLocations.filter {
            locFilter.isBlank() ||
                it.warehouseCode.contains(locFilter, ignoreCase = true) ||
                it.locationCode.contains(locFilter, ignoreCase = true)
        }
        AlertDialog(
            onDismissRequest = { showBinPicker = false },
            title = { Text("انتخاب محل قرارگیری مجاز") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = locFilter,
                        onValueChange = { locFilter = it },
                        label = { Text("جستجوی کد انبار یا محل...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (filteredLocs.isEmpty()) {
                        Text(
                            text = "محل مجازی یافت نشد. ابتدا در بخش «داده‌های پایه» محل‌های مجاز را تعریف کنید.",
                            color = ConflictRed,
                            fontSize = 12.sp
                        )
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
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("انبار: ${loc.warehouseCode}", fontWeight = FontWeight.SemiBold, color = PakChoobWood, fontSize = 13.sp)
                                    Text("قفسه: ${loc.locationCode}", fontWeight = FontWeight.Bold, color = PakChoobGreen, fontSize = 14.sp)
                                }
                                HorizontalDivider()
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
private fun ConditionChip(
    label: String,
    selected: Boolean,
    activeBg: Color,
    activeFg: Color,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) activeBg else Color(0xFFF8FAFC))
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) activeFg else Color(0xFFE2E8F0),
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) activeFg else Color(0xFF475569),
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            fontSize = 12.sp
        )
    }
}

private fun formatNumberClean(value: Double): String {
    return if (value % 1.0 == 0.0) {
        value.toLong().toString()
    } else {
        String.format(Locale.US, "%.3f", value).trimEnd('0').trimEnd('.')
    }
}
