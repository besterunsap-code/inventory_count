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
    prefs: AppPrefs
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var searchQuery by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf(SearchFilter.ALL) }
    var selectedItem by remember { mutableStateOf<MasterItemEntity?>(null) }

    val sessionStockMap = remember(sessionStocks) { sessionStocks.associateBy { it.sapMaterialCode } }
    val countsBySap = remember(countLogs) { countLogs.groupingBy { it.sapMaterialCode }.eachCount() }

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
            onBack = { selectedItem = null },
            onSave = { parsedQty, newWh, newBin, locChanged, matchSource ->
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
                    Toast.makeText(context, "شمارش با موفقیت در ردیف جدید ذخیره شد ✅", Toast.LENGTH_SHORT).show()
                    selectedItem = null
                }
            }
        )
        return
    }

    // Search & Selection List View
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PakChoobCream)
            .padding(14.dp),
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
                    text = "سند انبارگردانی ${activeSession.sessionNo} غیرفعال است؛ ثبت شمارش قفل بوده و فقط دانلود خروجی مجاز است.",
                    color = ConflictRed,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // Upgraded Search Input
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Color.White,
                unfocusedContainerColor = Color.White
            ),
            placeholder = { Text("جستجوی کد SAP (بدون صفر)، کد قدیم، شرح یا محل...", fontSize = 13.sp) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = PakChoobGreen) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Default.Clear, contentDescription = "پاک کردن")
                    }
                }
            },
            singleLine = true
        )

        // Filter Chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SearchFilter.entries.forEach { filter ->
                FilterChip(
                    selected = activeFilter == filter,
                    onClick = { activeFilter = filter },
                    label = { Text(filter.label, fontSize = 11.sp) }
                )
            }
        }

        // Legacy Conflict Alert Banner when searching
        if (searchQuery.isNotBlank() && filteredItems.any { it.legacyConflict }) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ConflictRedBg)
                    .border(1.dp, ConflictRed, RoundedCornerShape(10.dp))
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(ConflictRed))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "توجه: کد قدیم به بیش از یک کد SAP متصل است. لطفاً کالای دقیق را انتخاب کنید.",
                    color = ConflictRed,
                    fontSize = 12.sp,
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
            Text(
                text = "نتایج نمایش داده‌شده: ${filteredItems.size} از ${masterItems.size} کالا",
                fontSize = 11.sp,
                color = Color.Gray
            )
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filteredItems, key = { it.id }) { item ->
                    val prevCount = countsBySap[item.sapMaterialCode] ?: 0
                    val inSession = item.sapMaterialCode in sessionStockMap
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedItem = item },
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
                                // Hide leading zeros in display!
                                Text(
                                    text = "کد SAP: ${item.sapNormalizedCode}",
                                    fontWeight = FontWeight.Bold,
                                    color = PakChoobGreen,
                                    fontSize = 14.sp
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (item.legacyConflict) {
                                        BadgePill("🔴 تداخل", ConflictRedBg, ConflictRed)
                                    }
                                    if (item.locationMissing) {
                                        BadgePill("⚠️ محل نامعتبر", WarnAmberBg, WarnAmber)
                                    }
                                    if (prevCount > 0) {
                                        BadgePill("🟠 $prevCount شمارش", RecountOrangeBg, RecountOrange)
                                    } else if (inSession) {
                                        BadgePill("🔵 مانده", UncountedBlueBg, UncountedBlue)
                                    }
                                }
                            }
                            Text(
                                text = "کد قدیم: ${item.legacyCode.ifBlank { "-" }}",
                                fontSize = 12.sp,
                                color = PakChoobWood
                            )
                            Text(text = item.description, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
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

// Redesigned Count Entry View closely matching user's preferred mockup (image_ed5dfd.png)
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
    onBack: () -> Unit,
    onSave: (Double?, String, String, Boolean, String) -> Unit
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
        // Dark Header matching reference UI
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(PakChoobTeal)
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
                    .background(Color.White.copy(alpha = 0.16f))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }

        // Subtitle bar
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
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("اطلاعات کالا", fontWeight = FontWeight.Bold, color = PakChoobTeal, fontSize = 14.sp)
                    HorizontalDivider(color = Color(0xFFF1F5F9))
                    Text("کد SAP: ${item.sapNormalizedCode}", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("کد قدیم: ${item.legacyCode.ifBlank { "-" }}", fontSize = 13.sp, color = PakChoobWood)
                        if (item.legacyConflict) {
                            Spacer(Modifier.width(8.dp))
                            Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(ConflictRed))
                            Spacer(Modifier.width(4.dp))
                            Text("تداخل کد قدیم", color = ConflictRed, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Text("شرح کالا: ${item.description}", fontSize = 13.sp)
                    Text(
                        text = "انبار و محل پیش‌فرض: ${origWh.ifBlank { "-" }} / ${origBin.ifBlank { "-" }}",
                        fontSize = 13.sp,
                        color = Color(0xFF475569)
                    )
                    if (item.locationMissing) {
                        Text(
                            text = "⚠️ محل قرارگیری پیش‌فرض در اطلاعات پایه تعریف نشده است.",
                            color = WarnAmber,
                            fontSize = 11.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(WarnAmberBg)
                                .padding(8.dp)
                        )
                    }
                    if (previousCountTimes > 0) {
                        Text(
                            text = "🟠 این کالا قبلاً $previousCountTimes بار در سند ${activeSession.sessionNo} شمارش شده است؛ ثبت مجدد در یک ردیف جداگانه ذخیره می‌شود.",
                            color = RecountOrange,
                            fontSize = 11.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(RecountOrangeBg)
                                .padding(8.dp)
                        )
                    }
                }
            }

            // Card 2: Location / Bin Selector (RTL: Warehouse -> Bin)
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(2.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("محل قرارگیری / قفسه", fontWeight = FontWeight.Bold, color = PakChoobTeal, fontSize = 14.sp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .border(
                                1.5.dp,
                                if (locChanged) PakChoobGreen else Color(0xFFCBD5E1),
                                RoundedCornerShape(10.dp)
                            )
                            .background(if (canEditLoc) Color.White else Color(0xFFF8FAFC))
                            .clickable(enabled = canEditLoc) { showBinPicker = true }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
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
                                text = if (selectedBin.isNotBlank()) "انبار: ${selectedWh.ifBlank { "-" }}  |  محل: $selectedBin"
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

            // Card 3: Counted Quantity (Big centered stepper + quick +1/+5/+10/+50 chips + locked UOM)
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(2.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "تعداد شمارش شده",
                        fontWeight = FontWeight.Bold,
                        color = PakChoobTeal,
                        fontSize = 14.sp
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Plus Button (Right side in RTL -> visually right/left clean)
                        FilledTonalIconButton(
                            onClick = { adjustQty(1.0) },
                            enabled = canCount,
                            modifier = Modifier.size(44.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = PakChoobSand,
                                contentColor = PakChoobGreen
                            )
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "افزایش")
                        }

                        // Big Centered Editable Decimal Number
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

                        // Minus Button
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

                    // Quick Increment Chips (+1, +5, +10, +50)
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
                        item.sapMaterialCode.equals(qNorm, ignoreCase = true) ||
                            item.sapNormalizedCode.equals(qStripped, ignoreCase = true) -> "SAP_DIRECT"
                        item.legacyConflict -> "LEGACY_CONFLICT_RESOLVED"
                        item.legacyCode.equals(qNorm, ignoreCase = true) -> "LEGACY_DIRECT"
                        else -> "SEARCH_MATCH"
                    }

                    onSave(parsedQty, selectedWh.trim(), selectedBin.trim(), locChanged, matchSource)
                },
                enabled = activeSession.isActive && (canCount || canEditLoc),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PakChoobTeal)
            ) {
                Text("ثبت و ذخیره شمارش", fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }

            // Cancel Button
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
                                    Text("محل: ${loc.locationCode}", fontWeight = FontWeight.Bold, color = PakChoobGreen, fontSize = 14.sp)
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

private fun formatNumberClean(value: Double): String {
    return if (value % 1.0 == 0.0) {
        value.toLong().toString()
    } else {
        String.format(Locale.US, "%.3f", value).trimEnd('0').trimEnd('.')
    }
}
