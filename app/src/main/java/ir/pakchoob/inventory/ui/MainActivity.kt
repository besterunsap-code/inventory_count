package ir.pakchoob.inventory.ui

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.pakchoob.inventory.R
import ir.pakchoob.inventory.data.*
import ir.pakchoob.inventory.util.AppPrefs
import ir.pakchoob.inventory.util.JalaliDateUtil
import ir.pakchoob.inventory.util.ShareUtil
import ir.pakchoob.inventory.util.XlsxHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(
                    colorScheme = PakChoobColorScheme,
                    typography = PakChoobTypography
                ) {
                    PakChoobRootApp()
                }
            }
        }
    }
}

@Composable
fun PakChoobRootApp() {
    val context = LocalContext.current
    val db = remember { AppDatabase.getInstance(context) }
    val dao = remember { db.dao() }
    val prefs = remember { AppPrefs(context) }
    val scope = rememberCoroutineScope()

    val companies by dao.observeCompanies().collectAsState(initial = emptyList())
    val users by dao.observeUsers().collectAsState(initial = emptyList())

    var loggedInUserId by remember { mutableStateOf<Long?>(null) }
    var activeCompanyCode by remember { mutableStateOf<String?>(null) }
    var activeSessionId by remember { mutableStateOf<Long?>(null) }
    var activeTab by remember { mutableIntStateOf(0) }
    var preselectedSapCode by remember { mutableStateOf<String?>(null) }
    var uploadSummaryDialog by remember { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            if (dao.getCompaniesOnce().isEmpty()) {
                dao.upsertCompany(CompanyEntity("CO01", "گروه صنعتی پاک چوب (مرکزی)", true))
            }
            if (dao.getUsersOnce().isEmpty()) {
                dao.insertUser(
                    UserEntity(
                        username = SecurityConfig.DEFAULT_ADMIN_USERNAME,
                        fullName = "مدیر سیستم (ادمین)",
                        passwordHash = SecurityConfig.ADMIN_RESET_SHA256,
                        canCount = true,
                        canEditLocation = true,
                        canImportExcel = true,
                        canExportExcel = true,
                        isAdmin = true
                    )
                )
            }
            if (dao.getSessionsOnce("CO01").isEmpty()) {
                dao.upsertSession(
                    InventorySessionEntity(
                        companyCode = "CO01",
                        sessionNo = "1405-01",
                        sessionDate = JalaliDateUtil.todayShamsi(),
                        title = "انبارگردانی دوره اول",
                        isActive = true
                    )
                )
            }
        }
    }

    val loggedInUser = users.firstOrNull { it.id == loggedInUserId }

    if (loggedInUser == null) {
        LoginScreen(
            dao = dao,
            onLoginSuccess = { user ->
                loggedInUserId = user.id
                activeCompanyCode = null
                activeSessionId = null
            }
        )
        return
    }

    val currentCompCode = activeCompanyCode
    val sessionsForCompany by dao.observeSessions(currentCompCode ?: "CO01").collectAsState(initial = emptyList())
    val activeSession = sessionsForCompany.firstOrNull { it.id == activeSessionId }

    if (currentCompCode == null || activeSession == null) {
        SessionSelectorScreen(
            loggedInUser = loggedInUser,
            companies = companies,
            dao = dao,
            onSelectSession = { comp, sess, initialTab ->
                activeCompanyCode = comp.companyCode
                activeSessionId = sess.id
                activeTab = if (initialTab == 3 && !loggedInUser.isAdmin) 0 else initialTab
            },
            onLogout = {
                loggedInUserId = null
                activeCompanyCode = null
                activeSessionId = null
            }
        )
        return
    }

    LaunchedEffect(loggedInUser.isAdmin) {
        if (!loggedInUser.isAdmin && activeTab == 3) activeTab = 0
    }

    val masterItems by dao.observeMasterItems(currentCompCode).collectAsState(initial = emptyList())
    val sessionStocks by dao.observeSessionStocks(currentCompCode, activeSession.sessionNo).collectAsState(initial = emptyList())
    val allowedLocations by dao.observeLocations(currentCompCode).collectAsState(initial = emptyList())
    val countLogs by dao.observeCountLogs(currentCompCode, activeSession.sessionNo).collectAsState(initial = emptyList())

    // --- Excel Export / Backup / Share Launchers ---
    val exportReconciliationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val mSnap = dao.getMasterItemsOnce(currentCompCode)
                        val sSnap = dao.getSessionStocksOnce(currentCompCode, activeSession.sessionNo)
                        val lSnap = dao.getCountLogsOnce(currentCompCode, activeSession.sessionNo)
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            XlsxHelper.exportReconciliationWorkbook(
                                output = out,
                                companyCode = currentCompCode,
                                sessionNo = activeSession.sessionNo,
                                sessionDate = activeSession.sessionDate,
                                deviceMac = prefs.getEffectiveDeviceMac(),
                                deviceUid = prefs.getDeviceUid(),
                                masterItems = mSnap,
                                sessionStocks = sSnap,
                                logs = lSnap
                            )
                        }
                    }
                    uploadSummaryDialog = "خروجی اکسل آماده شد ✅" to
                        "فایل تطبیق سند «${activeSession.sessionNo}» شرکت «$currentCompCode» (شامل شیت تطبیق رنگی، وضعیت کالا، یادداشت و شیت خلاصه Summary) با حفظ صفرهای ابتدایی کد SAP ذخیره شد."
                } catch (e: Exception) {
                    uploadSummaryDialog = "خطا در ساخت خروجی اکسل" to (e.message ?: "خطای ناشناخته")
                }
            }
        }
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val total = withContext(Dispatchers.IO) {
                        val allLogs = dao.getAllCompanyCountLogsOnce(currentCompCode)
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            XlsxHelper.exportCompanyBackupWorkbook(out, currentCompCode, allLogs)
                        }
                        allLogs.size
                    }
                    uploadSummaryDialog = "بکاپ کامل ذخیره شد ✅" to "تعداد $total ردیف شمارش از تمام اسناد شرکت $currentCompCode در فایل اکسل ذخیره شد."
                } catch (e: Exception) {
                    uploadSummaryDialog = "خطا در ذخیره بکاپ" to (e.message ?: "خطای ناشناخته")
                }
            }
        }
    }

    fun triggerShareReconciliation() {
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val mSnap = dao.getMasterItemsOnce(currentCompCode)
                    val sSnap = dao.getSessionStocksOnce(currentCompCode, activeSession.sessionNo)
                    val lSnap = dao.getCountLogsOnce(currentCompCode, activeSession.sessionNo)
                    ShareUtil.shareXlsxFile(
                        context = context,
                        fileName = "PakChoob_${currentCompCode}_${activeSession.sessionNo}.xlsx",
                        subject = "گزارش انبارگردانی پاک چوب - شرکت $currentCompCode - سند ${activeSession.sessionNo}"
                    ) { fos ->
                        XlsxHelper.exportReconciliationWorkbook(
                            output = fos,
                            companyCode = currentCompCode,
                            sessionNo = activeSession.sessionNo,
                            sessionDate = activeSession.sessionDate,
                            deviceMac = prefs.getEffectiveDeviceMac(),
                            deviceUid = prefs.getDeviceUid(),
                            masterItems = mSnap,
                            sessionStocks = sSnap,
                            logs = lSnap
                        )
                    }
                }
            } catch (e: Exception) {
                Toast.makeText(context, "خطا در اشتراک‌گذاری: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun triggerShareBackup() {
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val allLogs = dao.getAllCompanyCountLogsOnce(currentCompCode)
                    ShareUtil.shareXlsxFile(
                        context = context,
                        fileName = "PakChoob_FullBackup_${currentCompCode}.xlsx",
                        subject = "بکاپ کامل انبارگردانی پاک چوب - شرکت $currentCompCode"
                    ) { fos ->
                        XlsxHelper.exportCompanyBackupWorkbook(fos, currentCompCode, allLogs)
                    }
                }
            } catch (e: Exception) {
                Toast.makeText(context, "خطا در ارسال بکاپ: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    // --- Excel Import Launchers ---
    val importMasterLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val summary = withContext(Dispatchers.IO) {
                        val existingLocs = dao.getLocationsOnce(currentCompCode)
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            val parsed = XlsxHelper.parseMasterWorkbook(input, currentCompCode, existingLocs)
                            parsed.detectedCompanies.forEach { code ->
                                if (dao.getCompaniesOnce().none { it.companyCode == code }) {
                                    dao.upsertCompany(CompanyEntity(code, "شرکت $code", true))
                                }
                            }
                            if (parsed.importedLocations.isNotEmpty()) dao.upsertLocations(parsed.importedLocations)
                            if (parsed.importedItems.isNotEmpty()) {
                                dao.upsertMasterItems(parsed.importedItems)
                                parsed.detectedCompanies.forEach { c -> XlsxHelper.refreshFlagsForCompany(dao, c) }
                            }
                            parsed
                        }
                    }
                    if (summary != null) {
                        val msg = buildString {
                            if (summary.warningMessage.isNotBlank()) append("⚠️ ${summary.warningMessage}\n\n")
                            append("• کل ردیف‌های خوانده‌شده: ${summary.totalRowsRead}\n")
                            append("• کالاهای وارد / بروزرسانی شده: ${summary.importedItems.size}\n")
                            if (summary.importedLocations.isNotEmpty()) append("• محل‌های قرارگیری واردشده: ${summary.importedLocations.size}\n")
                            append("• تداخل کد قدیم 🔴: ${summary.legacyConflictCount}\n")
                            append("• محل قرارگیری تعریف‌نشده ⚠️: ${summary.missingLocationCount}")
                            if (summary.missingLocationCount > 0) append("\n\nلطفاً محل‌های علامت‌دار را در تب «محل‌ها» تعریف کنید.")
                        }
                        uploadSummaryDialog = "گزارش آپلود مستر کالا" to msg
                    }
                } catch (e: Exception) {
                    uploadSummaryDialog = "خطا در خواندن فایل مستر کالا" to "مطمئن شوید فایل با پسوند .xlsx باشد.\nجزئیات: ${e.message}"
                }
            }
        }
    }

    val importSessionStockLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val summary = withContext(Dispatchers.IO) {
                        val existingMasters = dao.getMasterItemsOnce(currentCompCode)
                        val existingLocs = dao.getLocationsOnce(currentCompCode)
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            val parsed = XlsxHelper.parseSessionStockWorkbook(
                                input = input,
                                defaultCompanyCode = currentCompCode,
                                defaultSessionNo = activeSession.sessionNo,
                                existingMasters = existingMasters,
                                existingAllowedLocations = existingLocs
                            )
                            parsed.detectedCompanies.forEach { code ->
                                if (dao.getCompaniesOnce().none { it.companyCode == code }) {
                                    dao.upsertCompany(CompanyEntity(code, "شرکت $code", true))
                                }
                            }
                            parsed.detectedSessions.forEach { (comp, sNo) ->
                                if (dao.getSession(comp, sNo) == null) {
                                    dao.upsertSession(
                                        InventorySessionEntity(
                                            companyCode = comp,
                                            sessionNo = sNo,
                                            sessionDate = JalaliDateUtil.todayShamsi(),
                                            title = "سند بارگذاری‌شده از اکسل",
                                            isActive = true
                                        )
                                    )
                                }
                            }
                            if (parsed.alsoExtractedMasters.isNotEmpty()) {
                                dao.upsertMasterItems(parsed.alsoExtractedMasters)
                                parsed.detectedCompanies.forEach { c -> XlsxHelper.refreshFlagsForCompany(dao, c) }
                            }
                            if (parsed.importedStocks.isNotEmpty()) dao.upsertSessionStocks(parsed.importedStocks)
                            parsed
                        }
                    }
                    if (summary != null) {
                        val msg = buildString {
                            if (summary.warningMessage.isNotBlank()) append("⚠️ ${summary.warningMessage}\n\n")
                            append("• کل ردیف‌های خوانده‌شده: ${summary.totalRowsRead}\n")
                            append("• رکوردهای موجودی سند ثبت‌شده: ${summary.importedStocks.size}\n")
                            if (summary.alsoExtractedMasters.isNotEmpty()) append("• کالاهای مستر هم‌زمان بروزرسانی شد: ${summary.alsoExtractedMasters.size}\n")
                            append("• کدهای SAP که هنوز در مستر کالا نیستند: ${summary.missingInMasterCount}\n")
                            append("• محل قرارگیری تعریف‌نشده ⚠️: ${summary.missingLocationCount}")
                        }
                        uploadSummaryDialog = "گزارش آپلود موجودی سند انبارگردانی" to msg
                    }
                } catch (e: Exception) {
                    uploadSummaryDialog = "خطا در خواندن فایل سند" to "مطمئن شوید فایل با پسوند .xlsx باشد.\nجزئیات: ${e.message}"
                }
            }
        }
    }

    val importLocationsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val summary = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            val parsed = XlsxHelper.parseLocationsWorkbook(input, currentCompCode)
                            if (parsed.importedLocations.isNotEmpty()) {
                                dao.upsertLocations(parsed.importedLocations)
                                parsed.detectedCompanies.forEach { c -> XlsxHelper.refreshFlagsForCompany(dao, c) }
                            }
                            parsed
                        }
                    }
                    if (summary != null) {
                        val msg = buildString {
                            if (summary.warningMessage.isNotBlank()) append("⚠️ ${summary.warningMessage}\n\n")
                            append("• کل ردیف‌های خوانده‌شده: ${summary.totalRowsRead}\n")
                            append("• محل‌های مجاز وارد / بروزرسانی شده: ${summary.importedLocations.size}\n")
                            append("• وضعیت هشدار محل کالاها به صورت خودکار بروزرسانی شد.")
                        }
                        uploadSummaryDialog = "گزارش آپلود محل‌های قرارگیری" to msg
                    }
                } catch (e: Exception) {
                    uploadSummaryDialog = "خطا در خواندن فایل محل‌ها" to (e.message ?: "خطای ناشناخته")
                }
            }
        }
    }

    val downloadMasterTemplateLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                context.contentResolver.openOutputStream(uri)?.use { XlsxHelper.exportMasterTemplate(it, currentCompCode) }
                withContext(Dispatchers.Main) { Toast.makeText(context, "فایل نمونه مستر کالا ذخیره شد", Toast.LENGTH_SHORT).show() }
            }
        }
    }

    val downloadSessionTemplateLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                context.contentResolver.openOutputStream(uri)?.use {
                    XlsxHelper.exportSessionStockTemplate(it, currentCompCode, activeSession.sessionNo)
                }
                withContext(Dispatchers.Main) { Toast.makeText(context, "فایل نمونه سند انبارگردانی ذخیره شد", Toast.LENGTH_SHORT).show() }
            }
        }
    }

    val downloadLocationsTemplateLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                context.contentResolver.openOutputStream(uri)?.use { XlsxHelper.exportLocationsTemplate(it, currentCompCode) }
                withContext(Dispatchers.Main) { Toast.makeText(context, "فایل نمونه محل‌های مجاز ذخیره شد", Toast.LENGTH_SHORT).show() }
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
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.White),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_pakchoob_logo),
                                contentDescription = null,
                                modifier = Modifier.height(22.dp)
                            )
                        }
                        Column {
                            Text("انبارگردانی پاک چوب", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text(
                                text = "شرکت: $currentCompCode | سند: ${activeSession.sessionNo} (${if (activeSession.isActive) "فعال" else "بسته"}) | ${loggedInUser.fullName}",
                                fontSize = 10.sp,
                                color = Color(0xFFD7F2EC)
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { activeSessionId = null }) {
                        Icon(Icons.Default.SwapHoriz, contentDescription = "تغییر سند/شرکت", tint = Color.White)
                    }
                    IconButton(onClick = {
                        loggedInUserId = null
                        activeCompanyCode = null
                        activeSessionId = null
                    }) {
                        Icon(Icons.Default.Logout, contentDescription = "خروج", tint = Color.White)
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
                    label = { Text("گزارش", fontSize = 11.sp) }
                )
                NavigationBarItem(
                    selected = activeTab == 2,
                    onClick = { activeTab = 2 },
                    icon = { Icon(Icons.Default.Storage, contentDescription = null) },
                    label = { Text("داده‌های پایه", fontSize = 11.sp) }
                )
                if (loggedInUser.isAdmin) {
                    NavigationBarItem(
                        selected = activeTab == 3,
                        onClick = { activeTab = 3 },
                        icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                        label = { Text("تنظیمات", fontSize = 11.sp) }
                    )
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (activeTab) {
                0 -> CountScreen(
                    companyCode = currentCompCode,
                    activeSession = activeSession,
                    activeUser = loggedInUser,
                    masterItems = masterItems,
                    sessionStocks = sessionStocks,
                    allowedLocations = allowedLocations,
                    countLogs = countLogs,
                    dao = dao,
                    prefs = prefs,
                    preselectedSapCode = preselectedSapCode,
                    onClearPreselected = { preselectedSapCode = null }
                )
                1 -> ReportScreen(
                    companyCode = currentCompCode,
                    activeSession = activeSession,
                    deviceMac = prefs.getEffectiveDeviceMac(),
                    deviceUid = prefs.getDeviceUid(),
                    activeUser = loggedInUser,
                    masterItems = masterItems,
                    sessionStocks = sessionStocks,
                    countLogs = countLogs,
                    onExportExcel = {
                        exportReconciliationLauncher.launch("PakChoob_${currentCompCode}_${activeSession.sessionNo}.xlsx")
                    },
                    onShareExcel = { triggerShareReconciliation() },
                    onDeleteLog = { log ->
                        if (loggedInUser.isAdmin && activeSession.isActive) {
                            scope.launch(Dispatchers.IO) { dao.deleteCountLog(log) }
                        }
                    },
                    onJumpToCountItem = { sapCode ->
                        preselectedSapCode = sapCode
                        activeTab = 0
                    }
                )
                2 -> MasterDataScreen(
                    companyCode = currentCompCode,
                    activeSession = activeSession,
                    activeUser = loggedInUser,
                    masterItems = masterItems,
                    sessionStocks = sessionStocks,
                    allowedLocations = allowedLocations,
                    dao = dao,
                    onImportMaster = { importMasterLauncher.launch(arrayOf("*/*")) },
                    onImportSessionStock = { importSessionStockLauncher.launch(arrayOf("*/*")) },
                    onImportLocations = { importLocationsLauncher.launch(arrayOf("*/*")) },
                    onDownloadMasterTemplate = { downloadMasterTemplateLauncher.launch("1_Master_Items_${currentCompCode}.xlsx") },
                    onDownloadSessionTemplate = { downloadSessionTemplateLauncher.launch("2_Session_Stock_${currentCompCode}_${activeSession.sessionNo}.xlsx") },
                    onDownloadLocationsTemplate = { downloadLocationsTemplateLauncher.launch("3_Allowed_Locations_${currentCompCode}.xlsx") }
                )
                3 -> if (loggedInUser.isAdmin) {
                    SettingsScreen(
                        companies = companies,
                        sessions = sessionsForCompany,
                        users = users,
                        activeCompanyCode = currentCompCode,
                        activeSession = activeSession,
                        activeUser = loggedInUser,
                        prefs = prefs,
                        dao = dao,
                        onSelectCompany = { newComp ->
                            activeCompanyCode = newComp
                            activeSessionId = null
                        },
                        onSelectSession = { newSess ->
                            activeSessionId = newSess.id
                        },
                        onSaveFullBackup = {
                            exportBackupLauncher.launch("PakChoob_FullBackup_${currentCompCode}.xlsx")
                        },
                        onShareFullBackup = { triggerShareBackup() }
                    )
                }
            }
        }
    }

    if (uploadSummaryDialog != null) {
        val (title, body) = uploadSummaryDialog!!
        AlertDialog(
            onDismissRequest = { uploadSummaryDialog = null },
            title = { Text(title, fontWeight = FontWeight.Bold, color = PakChoobGreen) },
            text = { Text(body, fontSize = 13.sp) },
            confirmButton = {
                Button(
                    onClick = { uploadSummaryDialog = null },
                    colors = ButtonDefaults.buttonColors(containerColor = PakChoobTeal)
                ) { Text("متوجه شدم") }
            }
        )
    }
}
