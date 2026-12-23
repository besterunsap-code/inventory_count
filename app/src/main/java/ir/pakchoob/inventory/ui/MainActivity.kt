package ir.pakchoob.inventory.ui

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.LayoutDirection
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

// Pak Choob Industrial Group Brand Palette
val PakChoobGreen = Color(0xFF1B4332)
val PakChoobGreenLight = Color(0xFF2D6A4F)
val PakChoobWood = Color(0xFF7F4F24)
val PakChoobCream = Color(0xFFFFFDF9)
val PakChoobSand = Color(0xFFF3ECE1)
val ConflictRed = Color(0xFFDC2626)
val ConflictRedBg = Color(0xFFFEE2E2)
val RecountOrange = Color(0xFFEA580C)
val RecountOrangeBg = Color(0xFFFFEDD5)
val UncountedBlue = Color(0xFF2563EB)
val UncountedBlueBg = Color(0xFFDBEAFE)
val OkGreenBg = Color(0xFFDCFCE7)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(
                    colorScheme = lightColorScheme(
                        primary = PakChoobGreen,
                        onPrimary = Color.White,
                        secondary = PakChoobWood,
                        onSecondary = Color.White,
                        background = PakChoobCream,
                        surface = Color.White,
                        surfaceVariant = PakChoobSand
                    )
                ) {
                    PakChoobInventoryApp()
                }
            }
        }
    }
}

@Composable
fun PakChoobInventoryApp() {
    val context = LocalContext.current
    val db = remember { AppDatabase.getInstance(context) }
    val dao = remember { db.dao() }
    val prefs = remember { AppPrefs(context) }
    val scope = rememberCoroutineScope()

    var activeTab by remember { mutableIntStateOf(0) }
    var activeCompanyCode by remember { mutableStateOf(prefs.activeCompanyCode) }
    var activeUserId by remember { mutableLongStateOf(prefs.activeUserId) }
    var sessionNo by remember { mutableStateOf(prefs.sessionNo) }
    var sessionDate by remember { mutableStateOf(prefs.sessionDate) }
    var customMac by remember { mutableStateOf(prefs.customDeviceMac) }

    val companies by dao.observeCompanies().collectAsState(initial = emptyList())
    val users by dao.observeUsers().collectAsState(initial = emptyList())
    val masterItems by dao.observeMasterItems(activeCompanyCode).collectAsState(initial = emptyList())
    val allowedLocations by dao.observeLocations(activeCompanyCode).collectAsState(initial = emptyList())
    val countLogs by dao.observeCountLogs(activeCompanyCode, sessionNo).collectAsState(initial = emptyList())

    // Seed initial default company & admin user on first run
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            if (dao.getCompaniesOnce().isEmpty()) {
                dao.upsertCompany(CompanyEntity("CO01", "گروه صنعتی پاک چوب (مرکزی)", true))
            }
            if (dao.getUsersOnce().isEmpty()) {
                val adminId = dao.upsertUser(
                    UserEntity(
                        username = "مدیر سیستم (ادمین)",
                        role = UserRoles.ADMIN,
                        canImportExcel = true,
                        canExportExcel = true
                    )
                )
                prefs.activeUserId = adminId
                withContext(Dispatchers.Main) { activeUserId = adminId }
            }
        }
    }

    val activeUser = users.firstOrNull { it.id == activeUserId } ?: users.firstOrNull() ?: UserEntity(
        id = 0,
        username = "ادمین",
        role = UserRoles.ADMIN,
        canImportExcel = true,
        canExportExcel = true
    )
    val activeCompany = companies.firstOrNull { it.companyCode == activeCompanyCode }

    // Excel Export Launcher (All users can export!)
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val itemsSnap = dao.getMasterItemsOnce(activeCompanyCode)
                        val logsSnap = dao.getCountLogsOnce(activeCompanyCode, sessionNo)
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            XlsxHelper.exportReconciliationWorkbook(
                                output = out,
                                companyCode = activeCompanyCode,
                                sessionNo = sessionNo,
                                sessionDate = sessionDate,
                                deviceMac = prefs.getEffectiveDeviceMac(),
                                deviceUid = prefs.getDeviceUid(),
                                masterItems = itemsSnap,
                                logs = logsSnap
                            )
                        }
                    }
                    Toast.makeText(context, "فایل خروجی اکسل با موفقیت ذخیره شد", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Toast.makeText(context, "خطا در خروجی اکسل: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // Sample Excel Template Launcher
    val sampleTemplateLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            XlsxHelper.exportSampleTemplate(out, activeCompanyCode)
                        }
                    }
                    Toast.makeText(context, "فایل نمونه اکسل ذخیره شد", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Toast.makeText(context, "خطا در ساخت فایل نمونه: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // Excel Master Import Launcher
    val importMasterLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val result = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            val parsed = XlsxHelper.importWorkbook(input, activeCompanyCode)
                            parsed.detectedCompanies.forEach { code ->
                                if (dao.getCompaniesOnce().none { it.companyCode == code }) {
                                    dao.upsertCompany(CompanyEntity(code, "شرکت $code", true))
                                }
                            }
                            if (parsed.items.isNotEmpty()) {
                                parsed.items.groupBy { it.companyCode }.forEach { (comp, compItems) ->
                                    dao.clearMasterItemsForCompany(comp)
                                    dao.insertMasterItems(compItems)
                                }
                            }
                            if (parsed.locations.isNotEmpty()) {
                                dao.upsertLocations(parsed.locations)
                            }
                            parsed
                        }
                    }
                    if (result != null) {
                        val msg = "ایمپورت موفق: ${result.items.size} کالا، ${result.locations.size} محل، ${result.conflictCount} تداخل کد قدیم 🔴"
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    }
                } catch (e: Exception) {
                    Toast.makeText(context, "خطا در خواندن اکسل: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // Excel Locations-Only Import Launcher
    val importLocationsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val count = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            val locs = XlsxHelper.importLocationsOnly(input, activeCompanyCode)
                            if (locs.isNotEmpty()) dao.upsertLocations(locs)
                            locs.size
                        } ?: 0
                    }
                    Toast.makeText(context, "$count محل قرارگیری مجاز بارگذاری شد", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Toast.makeText(context, "خطا در ورود محل‌ها: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = PakChoobGreen,
                    titleContentColor = Color.White
                ),
                title = {
                    Column {
                        Text(
                            text = "انبارگردانی گروه صنعتی پاک چوب",
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        Text(
                            text = "شرکت: ${activeCompany?.companyCode ?: activeCompanyCode} | نوبت: $sessionNo | کاربر: ${activeUser.username}",
                            fontSize = 11.sp,
                            color = Color(0xFFD8F3DC)
                        )
                    }
                },
                actions = {
                    IconButton(onClick = {
                        exportLauncher.launch("PakChoob_${activeCompanyCode}_${sessionNo}.xlsx")
                    }) {
                        Icon(Icons.Default.Download, contentDescription = "خروجی اکسل", tint = Color.White)
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                NavigationBarItem(
                    selected = activeTab == 0,
                    onClick = { activeTab = 0 },
                    icon = { Icon(Icons.Default.Search, contentDescription = null) },
                    label = { Text("شمارش", fontSize = 11.sp) }
                )
                NavigationBarItem(
                    selected = activeTab == 1,
                    onClick = { activeTab = 1 },
                    icon = { Icon(Icons.Default.List, contentDescription = null) },
                    label = { Text("گزارش و خروجی", fontSize = 11.sp) }
                )
                NavigationBarItem(
                    selected = activeTab == 2,
                    onClick = { activeTab = 2 },
                    icon = { Icon(Icons.Default.Storage, contentDescription = null) },
                    label = { Text("داده‌های پایه", fontSize = 11.sp) }
                )
                NavigationBarItem(
                    selected = activeTab == 3,
                    onClick = { activeTab = 3 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text("تنظیمات", fontSize = 11.sp) }
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (activeTab) {
                0 -> CountScreen(
                    companyCode = activeCompanyCode,
                    sessionNo = sessionNo,
                    sessionDate = sessionDate,
                    activeUser = activeUser,
                    dao = dao,
                    prefs = prefs,
                    allowedLocations = allowedLocations,
                    countLogs = countLogs
                )
                1 -> ReportScreen(
                    companyCode = activeCompanyCode,
                    sessionNo = sessionNo,
                    sessionDate = sessionDate,
                    deviceMac = prefs.getEffectiveDeviceMac(),
                    deviceUid = prefs.getDeviceUid(),
                    activeUser = activeUser,
                    masterItems = masterItems,
                    countLogs = countLogs,
                    onExportExcel = {
                        exportLauncher.launch("PakChoob_${activeCompanyCode}_${sessionNo}.xlsx")
                    },
                    onDeleteLog = { log ->
                        if (UserRoles.isAdmin(activeUser.role)) {
                            scope.launch(Dispatchers.IO) { dao.deleteCountLog(log) }
                        } else {
                            Toast.makeText(context, "فقط ادمین اجازه حذف ردیف شمارش را دارد", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
                2 -> MasterDataScreen(
                    companyCode = activeCompanyCode,
                    activeUser = activeUser,
                    masterItems = masterItems,
                    allowedLocations = allowedLocations,
                    dao = dao,
                    onImportMaster = {
                        importMasterLauncher.launch(arrayOf(
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            "*/*"
                        ))
                    },
                    onImportLocations = {
                        importLocationsLauncher.launch(arrayOf(
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            "*/*"
                        ))
                    },
                    onDownloadTemplate = {
                        sampleTemplateLauncher.launch("PakChoob_Template_${activeCompanyCode}.xlsx")
                    }
                )
                3 -> SettingsScreen(
                    companies = companies,
                    users = users,
                    activeCompanyCode = activeCompanyCode,
                    activeUser = activeUser,
                    sessionNo = sessionNo,
                    sessionDate = sessionDate,
                    customMac = customMac,
                    detectedMac = prefs.getEffectiveDeviceMac(),
                    deviceUid = prefs.getDeviceUid(),
                    dao = dao,
                    onSelectCompany = {
                        activeCompanyCode = it
                        prefs.activeCompanyCode = it
                    },
                    onSelectUser = {
                        activeUserId = it.id
                        prefs.activeUserId = it.id
                    },
                    onUpdateSession = { no, dt, mac ->
                        sessionNo = no
                        sessionDate = dt
                        customMac = mac
                        prefs.sessionNo = no
                        prefs.sessionDate = dt
                        prefs.customDeviceMac = mac
                    }
                )
            }
        }
    }
}

@Composable
fun CountScreen(
    companyCode: String,
    sessionNo: String,
    sessionDate: String,
    activeUser: UserEntity,
    dao: InventoryDao,
    prefs: AppPrefs,
    allowedLocations: List<AllowedLocationEntity>,
    countLogs: List<CountLogEntity>
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<MasterItemEntity>>(emptyList()) }
    var selectedItem by remember { mutableStateOf<MasterItemEntity?>(null) }

    var qtyInput by remember { mutableStateOf("") }
    var selectedBin by remember { mutableStateOf("") }
    var showBinPicker by remember { mutableStateOf(false) }

    LaunchedEffect(searchQuery, companyCode) {
        if (searchQuery.isBlank()) {
            searchResults = emptyList()
        } else {
            val normalized = XlsxHelper.normalizePersianDigits(searchQuery.trim())
            searchResults = withContext(Dispatchers.IO) {
                dao.searchItems(companyCode, normalized)
            }
        }
    }

    val countsBySap = remember(countLogs) { countLogs.groupingBy { it.sapMaterialCode }.eachCount() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Role info chip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(PakChoobSand)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "نقش فعال: ${UserRoles.label(activeUser.role)}",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = PakChoobGreen
            )
            Text(
                text = "حالت آفلاین",
                fontSize = 11.sp,
                color = PakChoobWood
            )
        }

        // Search bar (SAP / Legacy / Description)
        OutlinedTextField(
            value = searchQuery,
            onValueChange = {
                searchQuery = it
                selectedItem = null
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("جستجوی کد SAP، کد قدیم یا شرح کالا...") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = {
                        searchQuery = ""
                        selectedItem = null
                    }) {
                        Icon(Icons.Default.Clear, contentDescription = "پاک کردن")
                    }
                }
            },
            singleLine = true
        )

        if (selectedItem == null) {
            val conflictInResults = searchResults.any { it.legacyConflict }
            if (conflictInResults) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(ConflictRedBg)
                        .border(1.dp, ConflictRed, RoundedCornerShape(8.dp))
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(ConflictRed)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "توجه: کد قدیم دارای تداخل است (به بیش از یک کد SAP متصل است). لطفاً کالای دقیق را انتخاب کنید.",
                        color = ConflictRed,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            if (searchQuery.isBlank()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "برای شروع، کد کالا (SAP)، کد قدیم یا بخشی از شرح را وارد کنید.",
                        color = Color.Gray,
                        fontSize = 14.sp
                    )
                }
            } else if (searchResults.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "کالایی در شرکت $companyCode یافت نشد.",
                        color = Color.Gray
                    )
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(searchResults) { item ->
                        val prevCount = countsBySap[item.sapMaterialCode] ?: 0
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedItem = item
                                    selectedBin = item.defaultBinLocation
                                    qtyInput = ""
                                },
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            elevation = CardDefaults.cardElevation(2.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "کد SAP: ${item.sapMaterialCode}",
                                        fontWeight = FontWeight.Bold,
                                        color = PakChoobGreen
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        if (item.legacyConflict) {
                                            Text(
                                                text = "🔴 تداخل کد قدیم",
                                                color = ConflictRed,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(ConflictRedBg)
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                        if (prevCount > 0) {
                                            Text(
                                                text = "🟠 $prevCount بار شمارش",
                                                color = RecountOrange,
                                                fontSize = 11.sp,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(RecountOrangeBg)
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                                Text(text = "کد قدیم: ${item.legacyCode.ifBlank { "-" }}", fontSize = 13.sp, color = PakChoobWood)
                                Text(text = item.description, fontSize = 13.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                    Text(text = "واحد: ${item.uom}", fontSize = 12.sp, color = Color.DarkGray)
                                    Text(text = "محل پیش‌فرض: ${item.defaultBinLocation.ifBlank { "-" }}", fontSize = 12.sp, color = Color.DarkGray)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // Selected Item Count Card (Blind Stock: expectedQty is NEVER shown here!)
            val item = selectedItem!!
            val prevCount = countsBySap[item.sapMaterialCode] ?: 0
            val canCount = UserRoles.canCount(activeUser.role)
            val canEditLoc = UserRoles.canEditLocation(activeUser.role)

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(3.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("اطلاعات کالا", fontWeight = FontWeight.Bold, color = PakChoobGreen, fontSize = 15.sp)
                            TextButton(onClick = { selectedItem = null }) { Text("بازگشت به لیست") }
                        }
                        HorizontalDivider()
                        Text("کد SAP: ${item.sapMaterialCode}", fontWeight = FontWeight.Bold)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("کد قدیم: ${item.legacyCode.ifBlank { "-" }}", color = PakChoobWood)
                            if (item.legacyConflict) {
                                Spacer(Modifier.width(8.dp))
                                Text("🔴 تداخل کد قدیم", color = ConflictRed, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Text("شرح کالا: ${item.description}")
                        Text("واحد اندازه‌گیری (قفل): ${item.uom}", fontWeight = FontWeight.SemiBold, color = PakChoobGreen)
                        Text("محل پیش‌فرض در سیستم: ${item.defaultBinLocation.ifBlank { "-" }}", color = Color.DarkGray)

                        if (prevCount > 0) {
                            Text(
                                text = "🟠 این کالا قبلاً $prevCount بار در نوبت $sessionNo شمارش شده است. ثبت جدید به عنوان ردیف مجزا ذخیره می‌شود.",
                                color = RecountOrange,
                                fontSize = 12.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(RecountOrangeBg)
                                    .padding(8.dp)
                            )
                        }
                    }
                }

                // Bin Location Section (Strictly restricted to Allowed Locations)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(2.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (canEditLoc) Icons.Default.LocationOn else Icons.Default.Lock,
                                contentDescription = null,
                                tint = if (canEditLoc) PakChoobWood else Color.Gray,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (canEditLoc) "محل قرارگیری (فقط از لیست مجاز)" else "محل قرارگیری (قفل برای نقش شما)",
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        OutlinedButton(
                            onClick = { if (canEditLoc) showBinPicker = true },
                            enabled = canEditLoc,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(selectedBin.ifBlank { "انتخاب محل از لیست مجاز..." })
                        }
                        if (canEditLoc && allowedLocations.isEmpty()) {
                            Text(
                                text = "هیچ محل مجازی برای شرکت $companyCode تعریف نشده است. ابتدا در تب داده‌های پایه محل‌ها را اضافه یا ایمپورت کنید.",
                                color = ConflictRed,
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                // Counted Quantity Section (Supports Decimals)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(2.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (canCount) Icons.Default.Edit else Icons.Default.Lock,
                                contentDescription = null,
                                tint = if (canCount) PakChoobGreen else Color.Gray,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (canCount) "تعداد شمارش شده (${item.uom}) - اعشاری مجاز است" else "تعداد شمارش (قفل برای نقش شما)",
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        OutlinedTextField(
                            value = qtyInput,
                            onValueChange = { qtyInput = it },
                            enabled = canCount,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("مثلاً 118 یا 12.5") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true
                        )

                        if (canCount) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                listOf(1.0, 5.0, 10.0, 50.0).forEach { step ->
                                    OutlinedButton(
                                        onClick = {
                                            val cur = XlsxHelper.normalizePersianDigits(qtyInput).toDoubleOrNull() ?: 0.0
                                            val next = cur + step
                                            qtyInput = if (next % 1.0 == 0.0) next.toLong().toString()
                                            else String.format(Locale.US, "%.3f", next).trimEnd('0').trimEnd('.')
                                        },
                                        modifier = Modifier.weight(1f),
                                        contentPadding = PaddingValues(4.dp)
                                    ) {
                                        Text("+${step.toInt()}", fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }

                // Save Button
                Button(
                    onClick = {
                        val parsedQty: Double? = if (canCount) {
                            val norm = XlsxHelper.normalizePersianDigits(qtyInput.trim())
                            val d = norm.toDoubleOrNull()
                            if (d == null || d < 0) {
                                Toast.makeText(context, "لطفاً یک عدد معتبر (صحیح یا اعشاری) وارد کنید", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            d
                        } else {
                            null
                        }

                        val locChanged = selectedBin.trim() != item.defaultBinLocation.trim()
                        if (!canCount && !locChanged) {
                            Toast.makeText(context, "تغییری در محل قرارگیری ثبت نشده است", Toast.LENGTH_SHORT).show()
                            return@Button
                        }

                        val qNorm = XlsxHelper.normalizePersianDigits(searchQuery.trim())
                        val matchSource = when {
                            item.sapMaterialCode.equals(qNorm, ignoreCase = true) -> "SAP_DIRECT"
                            item.legacyConflict -> "LEGACY_CONFLICT_RESOLVED"
                            item.legacyCode.equals(qNorm, ignoreCase = true) -> "LEGACY_DIRECT"
                            else -> "SEARCH_MATCH"
                        }

                        scope.launch {
                            withContext(Dispatchers.IO) {
                                dao.insertCountLog(
                                    CountLogEntity(
                                        companyCode = companyCode,
                                        sessionNo = sessionNo,
                                        sessionDate = sessionDate,
                                        deviceMac = prefs.getEffectiveDeviceMac(),
                                        deviceUid = prefs.getDeviceUid(),
                                        operatorName = activeUser.username,
                                        sapMaterialCode = item.sapMaterialCode,
                                        legacyCode = item.legacyCode,
                                        description = item.description,
                                        uom = item.uom,
                                        originalLocation = item.defaultBinLocation,
                                        updatedLocation = selectedBin.trim(),
                                        locationChanged = locChanged,
                                        countedQty = parsedQty,
                                        matchSource = matchSource,
                                        legacyConflictFlag = item.legacyConflict,
                                        countedAt = JalaliDateUtil.nowShamsiTimestamp()
                                    )
                                )
                                if (locChanged && selectedBin.isNotBlank()) {
                                    dao.updateMasterDefaultBin(companyCode, item.sapMaterialCode, selectedBin.trim())
                                }
                            }
                            Toast.makeText(context, "ثبت شد ✅", Toast.LENGTH_SHORT).show()
                            selectedItem = null
                            qtyInput = ""
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = PakChoobGreen)
                ) {
                    Icon(Icons.Default.Check, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("ثبت و ذخیره شمارش", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    // Searchable Allowed Location Picker Dialog
    if (showBinPicker) {
        var locFilter by remember { mutableStateOf("") }
        val filteredLocs = allowedLocations.filter {
            locFilter.isBlank() ||
                it.locationCode.contains(locFilter, ignoreCase = true) ||
                it.zone.contains(locFilter, ignoreCase = true)
        }
        AlertDialog(
            onDismissRequest = { showBinPicker = false },
            title = { Text("انتخاب محل قرارگیری مجاز") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = locFilter,
                        onValueChange = { locFilter = it },
                        label = { Text("جستجوی قفسه / زون...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    LazyColumn(modifier = Modifier.heightIn(max = 280.dp)) {
                        items(filteredLocs) { loc ->
                            ListItem(
                                headlineContent = { Text(loc.locationCode, fontWeight = FontWeight.Bold) },
                                supportingContent = if (loc.zone.isNotBlank()) { { Text(loc.zone) } } else null,
                                modifier = Modifier.clickable {
                                    selectedBin = loc.locationCode
                                    showBinPicker = false
                                }
                            )
                            HorizontalDivider()
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBinPicker = false }) { Text("بستن") }
            }
        )
    }
}

@Composable
fun ReportScreen(
    companyCode: String,
    sessionNo: String,
    sessionDate: String,
    deviceMac: String,
    deviceUid: String,
    activeUser: UserEntity,
    masterItems: List<MasterItemEntity>,
    countLogs: List<CountLogEntity>,
    onExportExcel: () -> Unit,
    onDeleteLog: (CountLogEntity) -> Unit
) {
    val countedSaps = remember(countLogs) { countLogs.map { it.sapMaterialCode }.toSet() }
    val recountSaps = remember(countLogs) {
        countLogs.groupingBy { it.sapMaterialCode }.eachCount().filterValues { it > 1 }.keys
    }
    val uncountedCount = remember(masterItems, countedSaps) {
        masterItems.count { it.sapMaterialCode !in countedSaps }
    }
    val locChangedCount = remember(countLogs) { countLogs.count { it.locationChanged } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Card(colors = CardDefaults.cardColors(containerColor = PakChoobSand), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("خلاصه نوبت انبارگردانی: $sessionNo ($sessionDate)", fontWeight = FontWeight.Bold, color = PakChoobGreen)
                Text("شناسه دستگاه: $deviceMac  |  UID: ${deviceUid.takeLast(8)}", fontSize = 11.sp, color = Color.DarkGray)
                Spacer(Modifier.height(4.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    StatBadge("کل کالاها", masterItems.size.toString(), Color.White, PakChoobGreen)
                    StatBadge("شمارش‌شده", countedSaps.size.toString(), OkGreenBg, PakChoobGreen)
                    StatBadge("تکراری 🟠", recountSaps.size.toString(), RecountOrangeBg, RecountOrange)
                    StatBadge("مانده 🔵", uncountedCount.toString(), UncountedBlueBg, UncountedBlue)
                }
                Text("تغییر محل قرارگیری: $locChangedCount مورد | کل ردیف‌های ثبت‌شده: ${countLogs.size}", fontSize = 12.sp)
            }
        }

        Button(
            onClick = onExportExcel,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            colors = ButtonDefaults.buttonColors(containerColor = PakChoobGreen)
        ) {
            Icon(Icons.Default.Download, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("خروجی اکسل تطبیق با هایلایت رنگی (.xlsx)", fontWeight = FontWeight.Bold)
        }

        Text("راهنمای رنگ‌ها در اکسل: 🟢 عادی | 🟠 شمارش مجدد | 🔵 شمارش‌نشده | 🔴 تداخل کد قدیم", fontSize = 11.sp, color = Color.DarkGray)

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
            items(countLogs) { log ->
                val isRecount = log.sapMaterialCode in recountSaps
                val bg = when {
                    log.legacyConflictFlag -> ConflictRedBg
                    isRecount -> RecountOrangeBg
                    else -> Color.White
                }
                Card(colors = CardDefaults.cardColors(containerColor = bg), elevation = CardDefaults.cardElevation(1.dp)) {
                    Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("SAP: ${log.sapMaterialCode} | قدیم: ${log.legacyCode.ifBlank { "-" }}", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            if (UserRoles.isAdmin(activeUser.role)) {
                                IconButton(onClick = { onDeleteLog(log) }, modifier = Modifier.size(24.dp)) {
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
                                text = if (log.locationChanged) "محل: ${log.originalLocation} ← ${log.updatedLocation}" else "محل: ${log.updatedLocation}",
                                color = if (log.locationChanged) PakChoobWood else Color.DarkGray,
                                fontSize = 12.sp
                            )
                        }
                        Text("کاربر: ${log.operatorName} | ${log.countedAt}", fontSize = 11.sp, color = Color.Gray)
                    }
                }
            }
        }
    }
}

@Composable
fun StatBadge(label: String, value: String, bg: Color, fg: Color) {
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

@Composable
fun MasterDataScreen(
    companyCode: String,
    activeUser: UserEntity,
    masterItems: List<MasterItemEntity>,
    allowedLocations: List<AllowedLocationEntity>,
    dao: InventoryDao,
    onImportMaster: () -> Unit,
    onImportLocations: () -> Unit,
    onDownloadTemplate: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var innerTab by remember { mutableIntStateOf(0) }
    var newLocCode by remember { mutableStateOf("") }
    var newLocZone by remember { mutableStateOf("") }

    val canImport = activeUser.canImportExcel || UserRoles.isAdmin(activeUser.role)
    val isAdmin = UserRoles.isAdmin(activeUser.role)

    Column(modifier = Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TabRow(selectedTabIndex = innerTab) {
            Tab(selected = innerTab == 0, onClick = { innerTab = 0 }, text = { Text("کالاها (${masterItems.size})") })
            Tab(selected = innerTab == 1, onClick = { innerTab = 1 }, text = { Text("محل‌های مجاز (${allowedLocations.size})") })
        }

        if (innerTab == 0) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onImportMaster,
                    enabled = canImport,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = PakChoobGreen)
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("ورود اکسل کالاها", fontSize = 12.sp)
                }
                OutlinedButton(onClick = onDownloadTemplate, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("فایل نمونه اکسل", fontSize = 12.sp)
                }
            }
            if (!canImport) {
                Text("کاربر فعلی دسترسی آپلود اکسل ندارد.", color = ConflictRed, fontSize = 12.sp)
            }

            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(masterItems.take(200)) { item ->
                    Card(colors = CardDefaults.cardColors(containerColor = if (item.legacyConflict) ConflictRedBg else Color.White)) {
                        Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("SAP: ${item.sapMaterialCode}", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                if (item.legacyConflict) Text("🔴 تداخل", color = ConflictRed, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            Text("قدیم: ${item.legacyCode} | واحد: ${item.uom} | محل: ${item.defaultBinLocation}", fontSize = 12.sp, color = Color.DarkGray)
                            Text(item.description, fontSize = 12.sp)
                        }
                    }
                }
            }
        } else {
            // Allowed Locations Management
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onImportLocations,
                    enabled = canImport,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = PakChoobWood)
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("ورود اکسل محل‌های قرارگیری مجاز")
                }
            }

            if (isAdmin || canImport) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newLocCode,
                        onValueChange = { newLocCode = it },
                        label = { Text("کد محل (مثلاً A-01-03)") },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = newLocZone,
                        onValueChange = { newLocZone = it },
                        label = { Text("زون / سالن") },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                    IconButton(onClick = {
                        if (newLocCode.isNotBlank()) {
                            scope.launch(Dispatchers.IO) {
                                dao.upsertLocation(
                                    AllowedLocationEntity(
                                        companyCode = companyCode,
                                        locationCode = newLocCode.trim().uppercase(Locale.US),
                                        zone = newLocZone.trim(),
                                        isActive = true
                                    )
                                )
                            }
                            newLocCode = ""
                            newLocZone = ""
                            Toast.makeText(context, "محل اضافه شد", Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        Icon(Icons.Default.AddCircle, contentDescription = "افزودن", tint = PakChoobGreen)
                    }
                }
            }

            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(allowedLocations) { loc ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(loc.locationCode, fontWeight = FontWeight.Bold)
                                if (loc.zone.isNotBlank()) Text(loc.zone, fontSize = 12.sp, color = Color.Gray)
                            }
                            if (isAdmin) {
                                IconButton(onClick = { scope.launch(Dispatchers.IO) { dao.deleteLocation(loc) } }) {
                                    Icon(Icons.Default.Delete, contentDescription = "حذف", tint = ConflictRed)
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

@Composable
fun SettingsScreen(
    companies: List<CompanyEntity>,
    users: List<UserEntity>,
    activeCompanyCode: String,
    activeUser: UserEntity,
    sessionNo: String,
    sessionDate: String,
    customMac: String,
    detectedMac: String,
    deviceUid: String,
    dao: InventoryDao,
    onSelectCompany: (String) -> Unit,
    onSelectUser: (UserEntity) -> Unit,
    onUpdateSession: (String, String, String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isAdmin = UserRoles.isAdmin(activeUser.role)

    var sNo by remember(sessionNo) { mutableStateOf(sessionNo) }
    var sDate by remember(sessionDate) { mutableStateOf(sessionDate) }
    var macInput by remember(customMac) { mutableStateOf(customMac) }

    var showAddCompany by remember { mutableStateOf(false) }
    var showAddUser by remember { mutableStateOf(false) }
    var showResetDialog by remember { mutableStateOf(false) }
    var pendingAdminUserSwitch by remember { mutableStateOf<UserEntity?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Session & Device
        Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("تنظیمات نوبت انبارگردانی و دستگاه", fontWeight = FontWeight.Bold, color = PakChoobGreen)
                OutlinedTextField(value = sNo, onValueChange = { sNo = it }, label = { Text("شماره انبارگردانی (مثلاً 1405-01)") }, enabled = isAdmin, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(value = sDate, onValueChange = { sDate = it }, label = { Text("تاریخ انبارگردانی") }, enabled = isAdmin, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(value = macInput, onValueChange = { macInput = it }, label = { Text("MAC / برچسب دستی دستگاه (اختیاری)") }, enabled = isAdmin, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Text("شناسه فعلی دستگاه: $detectedMac  |  UID: $deviceUid", fontSize = 11.sp, color = Color.DarkGray)
                if (isAdmin) {
                    Button(
                        onClick = {
                            onUpdateSession(sNo.trim(), sDate.trim(), macInput.trim())
                            Toast.makeText(context, "تنظیمات نوبت ذخیره شد", Toast.LENGTH_SHORT).show()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = PakChoobGreen)
                    ) { Text("ذخیره تنظیمات نوبت") }
                }
            }
        }

        // 2. Multi-Company Management
        Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("شرکت‌های تعریف‌شده (چندشرکتی)", fontWeight = FontWeight.Bold, color = PakChoobGreen)
                    if (isAdmin) {
                        TextButton(onClick = { showAddCompany = true }) { Text("+ افزودن شرکت") }
                    }
                }
                companies.forEach { comp ->
                    val selected = comp.companyCode == activeCompanyCode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) OkGreenBg else PakChoobSand)
                            .clickable { onSelectCompany(comp.companyCode) }
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${comp.companyCode} - ${comp.name}", fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                        if (selected) Text("فعال ✓", color = PakChoobGreen, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }

        // 3. Users & Roles
        Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("کاربران و سطح دسترسی", fontWeight = FontWeight.Bold, color = PakChoobGreen)
                    if (isAdmin) {
                        TextButton(onClick = { showAddUser = true }) { Text("+ تعریف کاربر") }
                    }
                }
                users.forEach { usr ->
                    val selected = usr.id == activeUser.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) OkGreenBg else PakChoobSand)
                            .clickable {
                                if (UserRoles.isAdmin(usr.role) && !isAdmin) {
                                    pendingAdminUserSwitch = usr
                                } else {
                                    onSelectUser(usr)
                                }
                            }
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(usr.username, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                            Text(
                                "${UserRoles.label(usr.role)} | اکسل ورودی: ${if (usr.canImportExcel) "بله" else "خیر"}",
                                fontSize = 11.sp,
                                color = Color.DarkGray
                            )
                        }
                        if (selected) Text("فعال", color = PakChoobGreen, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }

        // 4. Admin Reset Section (Protected by SHA-256 PIN)
        if (isAdmin) {
            Card(colors = CardDefaults.cardColors(containerColor = ConflictRedBg), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("ریست داده‌های دیتابیس (فقط ادمین)", fontWeight = FontWeight.Bold, color = ConflictRed)
                    Text("پاکسازی داده‌های شمارش یا کل اطلاعات پایه نیازمند رمز ادمین است.", fontSize = 12.sp, color = Color.DarkGray)
                    Button(
                        onClick = { showResetDialog = true },
                        colors = ButtonDefaults.buttonColors(containerColor = ConflictRed),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("ریست داده‌ها با رمز ادمین")
                    }
                }
            }
        }
    }

    // Add Company Dialog
    if (showAddCompany) {
        var code by remember { mutableStateOf("") }
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddCompany = false },
            title = { Text("افزودن شرکت جدید") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text("کد شرکت (مثلاً CO02)") }, singleLine = true)
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("نام شرکت") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (code.isNotBlank()) {
                        scope.launch(Dispatchers.IO) {
                            dao.upsertCompany(CompanyEntity(code.trim().uppercase(Locale.US), name.trim().ifBlank { code.trim() }, true))
                        }
                        showAddCompany = false
                    }
                }) { Text("ذخیره") }
            },
            dismissButton = { TextButton(onClick = { showAddCompany = false }) { Text("انصراف") } }
        )
    }

    // Add User Dialog
    if (showAddUser) {
        var username by remember { mutableStateOf("") }
        var selectedRole by remember { mutableStateOf(UserRoles.COUNT_ONLY) }
        var canImport by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showAddUser = false },
            title = { Text("تعریف کاربر جدید") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text("نام و نام خانوادگی کاربر") }, singleLine = true)
                    Text("نقش کاربر:", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    listOf(UserRoles.COUNT_ONLY, UserRoles.LOC_ONLY, UserRoles.BOTH, UserRoles.ADMIN).forEach { r ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { selectedRole = r }
                        ) {
                            RadioButton(selected = selectedRole == r, onClick = { selectedRole = r })
                            Text(UserRoles.label(r), fontSize = 13.sp)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = canImport || selectedRole == UserRoles.ADMIN, onCheckedChange = { canImport = it })
                        Text("دسترسی آپلود فایل اکسل ورودی", fontSize = 13.sp)
                    }
                    Text("خروجی اکسل برای همه کاربران فعال است.", fontSize = 11.sp, color = PakChoobGreen)
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (username.isNotBlank()) {
                        scope.launch(Dispatchers.IO) {
                            dao.upsertUser(
                                UserEntity(
                                    username = username.trim(),
                                    role = selectedRole,
                                    canImportExcel = canImport || selectedRole == UserRoles.ADMIN,
                                    canExportExcel = true
                                )
                            )
                        }
                        showAddUser = false
                    }
                }) { Text("افزودن") }
            },
            dismissButton = { TextButton(onClick = { showAddUser = false }) { Text("انصراف") } }
        )
    }

    // Admin Switch PIN Dialog (when switching from non-admin back to Admin)
    if (pendingAdminUserSwitch != null) {
        var pin by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pendingAdminUserSwitch = null },
            title = { Text("ورود به نقش ادمین") },
            text = {
                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it },
                    label = { Text("رمز ادمین را وارد کنید") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    val norm = XlsxHelper.normalizePersianDigits(pin.trim())
                    if (AppPrefs.sha256(norm) == SecurityConfig.ADMIN_RESET_SHA256) {
                        onSelectUser(pendingAdminUserSwitch!!)
                        pendingAdminUserSwitch = null
                    } else {
                        Toast.makeText(context, "رمز ادمین اشتباه است", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("تأیید") }
            },
            dismissButton = { TextButton(onClick = { pendingAdminUserSwitch = null }) { Text("انصراف") } }
        )
    }

    // Admin Reset Dialog (Protected by PIN 09127699883 SHA-256)
    if (showResetDialog) {
        var pin by remember { mutableStateOf("") }
        var fullReset by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("تأیید ریست داده‌ها", color = ConflictRed) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { pin = it },
                        label = { Text("رمز ادمین") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = fullReset, onCheckedChange = { fullReset = it })
                        Text("پاکسازی کامل (کالاها + محل‌ها + شمارش‌ها)", fontSize = 12.sp)
                    }
                    if (!fullReset) {
                        Text("در حالت عادی فقط لیست شمارش‌ها پاک می‌شود و کالاها باقی می‌مانند.", fontSize = 11.sp, color = Color.Gray)
                    }
                }
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = ConflictRed),
                    onClick = {
                        val norm = XlsxHelper.normalizePersianDigits(pin.trim())
                        if (AppPrefs.sha256(norm) == SecurityConfig.ADMIN_RESET_SHA256) {
                            scope.launch(Dispatchers.IO) {
                                dao.resetAllCountLogs()
                                if (fullReset) {
                                    dao.resetAllMasterItems()
                                    dao.resetAllLocations()
                                }
                            }
                            Toast.makeText(context, "ریست داده‌ها انجام شد ✅", Toast.LENGTH_LONG).show()
                            showResetDialog = false
                        } else {
                            Toast.makeText(context, "رمز اشتباه است!", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) { Text("اجرای ریست") }
            },
            dismissButton = { TextButton(onClick = { showResetDialog = false }) { Text("انصراف") } }
        )
    }
}
