package ir.pakchoob.inventory.ui

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.pakchoob.inventory.R
import ir.pakchoob.inventory.data.*
import ir.pakchoob.inventory.util.AppPrefs
import ir.pakchoob.inventory.util.JalaliDateUtil
import ir.pakchoob.inventory.util.XlsxHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AboutVersionDialog(onDismiss: () -> Unit) {
    val p = LocalAppPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.card,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White)
                        .border(1.dp, p.border, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_pakchoob_logo),
                        contentDescription = null,
                        modifier = Modifier.height(28.dp)
                    )
                }
                Column {
                    Text("درباره نرم‌افزار", fontWeight = FontWeight.Bold, color = p.primary, fontSize = 16.sp)
                    Text(AppVersionInfo.ORGANIZATION, fontSize = 12.sp, color = p.wood)
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Card(colors = CardDefaults.cardColors(containerColor = p.sand), shape = RoundedCornerShape(10.dp)) {
                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "نسخه برنامه: v${AppVersionInfo.VERSION_NAME} (Build ${AppVersionInfo.BUILD_NUMBER})",
                            fontWeight = FontWeight.Bold,
                            color = p.primary,
                            fontSize = 13.sp
                        )
                        HorizontalDivider(color = p.border)
                        Text("توسعه‌دهندگان:", fontSize = 11.sp, color = p.textMuted)
                        Text(
                            text = AppVersionInfo.DEVELOPERS,
                            fontWeight = FontWeight.Bold,
                            color = p.textPrimary,
                            fontSize = 13.sp
                        )
                    }
                }
                Text(
                    text = "سامانه انبارگردانی آفلاین، چندشرکتی و یکپارچه با SAP (پشتیبانی از Batch / Split Valuation، بارکدخوان آفلاین، حالت قفسه‌به‌قفسه، ثبت کالای دستی، ادغام چند دستگاه و حالت شب).",
                    fontSize = 12.sp,
                    color = p.textSecondary
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = p.primary)
            ) { Text("بستن") }
        }
    )
}

@Composable
fun LoginScreen(
    dao: InventoryDao,
    isDarkMode: Boolean,
    onToggleDarkMode: () -> Unit,
    onShowAbout: () -> Unit,
    onLoginSuccess: (UserEntity) -> Unit
) {
    val p = LocalAppPalette.current
    val scope = rememberCoroutineScope()
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf("") }

    fun attemptLogin() {
        val u = username.trim()
        val pass = XlsxHelper.normalizePersianDigits(password.trim())
        if (u.isBlank() || pass.isBlank()) {
            errorMsg = "لطفاً نام کاربری و رمز عبور را وارد کنید."
            return
        }
        scope.launch {
            val user = withContext(Dispatchers.IO) { dao.findUserByUsername(u) }
            if (user != null && user.passwordHash == AppPrefs.sha256(pass)) {
                onLoginSuccess(user)
            } else {
                errorMsg = "نام کاربری یا رمز عبور اشتباه است."
            }
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(p.canvas)
            .imePadding()
    ) {
        val minScreenHeight = maxHeight
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .heightIn(min = minScreenHeight)
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top utility bar (Dark Mode + Version button)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onShowAbout) {
                    Icon(Icons.Default.Info, contentDescription = null, tint = p.primary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("نسخه ${AppVersionInfo.VERSION_NAME}", color = p.primary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                IconButton(onClick = onToggleDarkMode) {
                    Icon(
                        imageVector = if (isDarkMode) Icons.Default.LightMode else Icons.Default.DarkMode,
                        contentDescription = "تغییر تم",
                        tint = p.primary
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Full-size Login Card inside verticalScroll — NEVER shrinks when keyboard opens!
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight(),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = p.card),
                elevation = CardDefaults.cardElevation(4.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp, vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(76.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color.White)
                            .border(2.dp, p.border, RoundedCornerShape(18.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_pakchoob_logo),
                            contentDescription = "لوگوی گروه صنعتی پاک چوب",
                            modifier = Modifier.height(48.dp)
                        )
                    }

                    Text(
                        text = "اپلیکیشن انبارگردانی",
                        style = MaterialTheme.typography.headlineSmall,
                        color = p.primary
                    )
                    Text(
                        text = AppVersionInfo.ORGANIZATION,
                        style = MaterialTheme.typography.titleMedium,
                        color = p.wood,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "نسخه ${AppVersionInfo.VERSION_NAME} • آفلاین، چندشرکتی و SAP Batch/Valuation",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.textMuted,
                        textAlign = TextAlign.Center
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp), color = p.divider)

                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it; errorMsg = "" },
                        label = { Text("نام کاربری (User)") },
                        leadingIcon = { Icon(Icons.Default.Person, contentDescription = null, tint = p.primary) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 56.dp)
                    )

                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it; errorMsg = "" },
                        label = { Text("رمز عبور (Password)") },
                        leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null, tint = p.primary) },
                        trailingIcon = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(
                                    if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = null
                                )
                            }
                        },
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { attemptLogin() }),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 56.dp)
                    )

                    if (errorMsg.isNotBlank()) {
                        Text(
                            text = errorMsg,
                            color = p.conflictRed,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(p.conflictRedBg)
                                .padding(10.dp),
                            textAlign = TextAlign.Center
                        )
                    }

                    Button(
                        onClick = { attemptLogin() },
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = p.primary)
                    ) {
                        Text("ورود به سامانه", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }

                    Text(
                        text = "نام کاربری پیش‌فرض مدیر: admin",
                        style = MaterialTheme.typography.labelSmall,
                        color = p.textMuted
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
        }
    }
}

@Composable
fun SessionSelectorScreen(
    loggedInUser: UserEntity,
    companies: List<CompanyEntity>,
    dao: InventoryDao,
    isDarkMode: Boolean,
    onToggleDarkMode: () -> Unit,
    onShowAbout: () -> Unit,
    onSelectSession: (CompanyEntity, InventorySessionEntity, Int) -> Unit,
    onLogout: () -> Unit
) {
    val p = LocalAppPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedCompanyCode by remember(companies) {
        mutableStateOf(companies.firstOrNull()?.companyCode ?: "CO01")
    }
    val selectedCompany = companies.firstOrNull { it.companyCode == selectedCompanyCode } ?: companies.firstOrNull()
    val sessions by dao.observeSessions(selectedCompany?.companyCode ?: "CO01").collectAsState(initial = emptyList())

    var showQuickAddSession by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = p.headerBg,
                    titleContentColor = Color.White
                ),
                title = {
                    Column {
                        Text("انتخاب شرکت و شماره انبارگردانی", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            text = "کاربر: ${loggedInUser.fullName} (${loggedInUser.username})",
                            fontSize = 11.sp,
                            color = p.headerSubText
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onToggleDarkMode) {
                        Icon(if (isDarkMode) Icons.Default.LightMode else Icons.Default.DarkMode, contentDescription = "تم", tint = Color.White)
                    }
                    IconButton(onClick = onShowAbout) {
                        Icon(Icons.Default.Info, contentDescription = "نسخه", tint = Color.White)
                    }
                    IconButton(onClick = onLogout) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "خروج", tint = Color.White)
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(p.canvas)
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = p.sand),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("دسترسی‌های شما:", fontWeight = FontWeight.Bold, color = p.primary, fontSize = 12.sp)
                    Text(loggedInUser.permissionsSummary(), fontSize = 12.sp, color = p.wood)
                }
            }

            Text("۱. انتخاب شرکت:", fontWeight = FontWeight.Bold, color = p.primary, fontSize = 15.sp)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                companies.forEach { comp ->
                    val isSelected = comp.companyCode == selectedCompany?.companyCode
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedCompanyCode = comp.companyCode }
                            .border(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) p.primary else p.border,
                                shape = RoundedCornerShape(12.dp)
                            ),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = if (isSelected) p.okGreenBg else p.card)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Business, contentDescription = null, tint = p.primary)
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(comp.name, fontWeight = FontWeight.Bold, color = p.textPrimary)
                                    Text("کد شرکت: ${comp.companyCode}", fontSize = 12.sp, color = p.textSecondary)
                                }
                            }
                            if (isSelected) Icon(Icons.Default.CheckCircle, contentDescription = null, tint = p.okGreen)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("۲. انتخاب شماره سند انبارگردانی:", fontWeight = FontWeight.Bold, color = p.primary, fontSize = 15.sp)
                if (loggedInUser.isAdmin && selectedCompany != null) {
                    TextButton(onClick = { showQuickAddSession = true }) { Text("+ شماره جدید") }
                }
            }

            if (sessions.isEmpty()) {
                Card(colors = CardDefaults.cardColors(containerColor = p.card), modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(20.dp).fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "هیچ شماره انبارگردانی برای شرکت ${selectedCompany?.companyCode ?: ""} ثبت نشده است.",
                            color = p.textMuted,
                            textAlign = TextAlign.Center
                        )
                        if (loggedInUser.isAdmin && selectedCompany != null) {
                            Button(
                                onClick = { showQuickAddSession = true },
                                colors = ButtonDefaults.buttonColors(containerColor = p.primary)
                            ) { Text("ایجاد اولین شماره انبارگردانی") }
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    sessions.forEach { sess ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (selectedCompany != null) {
                                        val initialTab = if (sess.isActive) 0 else 1
                                        onSelectSession(selectedCompany, sess, initialTab)
                                    }
                                },
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = p.card),
                            elevation = CardDefaults.cardElevation(2.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("سند: ${sess.sessionNo}", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = p.primary)
                                        Text(
                                            text = if (sess.isActive) "فعال" else "غیرفعال (فقط دانلود)",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (sess.isActive) p.okGreen else p.conflictRed,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(if (sess.isActive) p.okGreenBg else p.conflictRedBg)
                                                .padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                    Text("تاریخ انبارگردانی: ${sess.sessionDate}", fontSize = 12.sp, color = p.textSecondary)
                                    if (sess.title.isNotBlank()) Text(sess.title, fontSize = 12.sp, color = p.textMuted)
                                }
                                Icon(
                                    imageVector = if (sess.isActive) Icons.AutoMirrored.Filled.ArrowForward else Icons.Default.Download,
                                    contentDescription = null,
                                    tint = if (sess.isActive) p.primary else p.wood
                                )
                            }
                        }
                    }
                }
            }

            if (loggedInUser.isAdmin && selectedCompany != null && sessions.isNotEmpty()) {
                OutlinedButton(
                    onClick = { onSelectSession(selectedCompany, sessions.first(), 3) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("ورود مستقیم به تنظیمات ادمین")
                }
            }
        }
    }

    if (showQuickAddSession && selectedCompany != null) {
        var sNo by remember { mutableStateOf("") }
        var sDate by remember { mutableStateOf(JalaliDateUtil.todayShamsi()) }
        var sTitle by remember { mutableStateOf("") }
        var sActive by remember { mutableStateOf(true) }

        AlertDialog(
            onDismissRequest = { showQuickAddSession = false },
            containerColor = p.card,
            title = { Text("ایجاد شماره انبارگردانی جدید") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = sNo, onValueChange = { sNo = it }, label = { Text("شماره سند انبارگردانی (مثلاً 1405-01)") }, singleLine = true)
                    OutlinedTextField(value = sDate, onValueChange = { sDate = it }, label = { Text("تاریخ انبارگردانی") }, singleLine = true)
                    OutlinedTextField(value = sTitle, onValueChange = { sTitle = it }, label = { Text("شرح (اختیاری)") }, singleLine = true)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = sActive, onCheckedChange = { sActive = it })
                        Text("این شماره انبارگردانی فعال باشد")
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleanNo = XlsxHelper.normalizePersianDigits(sNo.trim())
                        if (cleanNo.isBlank()) {
                            Toast.makeText(context, "شماره انبارگردانی را وارد کنید", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        scope.launch(Dispatchers.IO) {
                            dao.upsertSession(
                                InventorySessionEntity(
                                    companyCode = selectedCompany.companyCode,
                                    sessionNo = cleanNo,
                                    sessionDate = sDate.trim().ifBlank { JalaliDateUtil.todayShamsi() },
                                    title = sTitle.trim(),
                                    isActive = sActive
                                )
                            )
                        }
                        showQuickAddSession = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = p.primary)
                ) { Text("ذخیره") }
            },
            dismissButton = { TextButton(onClick = { showQuickAddSession = false }) { Text("انصراف") } }
        )
    }
}
