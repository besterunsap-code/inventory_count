package ir.pakchoob.inventory.ui

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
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
fun LoginScreen(
    dao: InventoryDao,
    onLoginSuccess: (UserEntity) -> Unit
) {
    val scope = rememberCoroutineScope()
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf("") }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PakChoobCream)
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            elevation = CardDefaults.cardElevation(4.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(13.dp)
            ) {
                // Official Pak Choob PC Logo Badge
                Box(
                    modifier = Modifier
                        .size(84.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.White)
                        .border(2.dp, PakChoobSoft, RoundedCornerShape(20.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_pakchoob_logo),
                        contentDescription = "لوگوی گروه صنعتی پاک چوب",
                        modifier = Modifier.height(54.dp)
                    )
                }

                Text(
                    text = "اپلیکیشن انبارگردانی",
                    style = MaterialTheme.typography.headlineSmall,
                    color = PakChoobGreen
                )
                Text(
                    text = "گروه صنعتی پاک چوب",
                    style = MaterialTheme.typography.titleMedium,
                    color = PakChoobTeal,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "نسخه ۳.۰ • آفلاین، چندشرکتی و قفسه‌به‌قفسه",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.Gray
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp), color = Color(0xFFE2E8F0))

                OutlinedTextField(
                    value = username,
                    onValueChange = {
                        username = it
                        errorMsg = ""
                    },
                    label = { Text("نام کاربری (User)") },
                    leadingIcon = { Icon(Icons.Default.Person, contentDescription = null, tint = PakChoobTeal) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        errorMsg = ""
                    },
                    label = { Text("رمز عبور (Password)") },
                    leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null, tint = PakChoobTeal) },
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = null
                            )
                        }
                    },
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                if (errorMsg.isNotBlank()) {
                    Text(
                        text = errorMsg,
                        color = ConflictRed,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(ConflictRedBg)
                            .padding(10.dp),
                        textAlign = TextAlign.Center
                    )
                }

                Button(
                    onClick = {
                        val u = username.trim()
                        val p = XlsxHelper.normalizePersianDigits(password.trim())
                        if (u.isBlank() || p.isBlank()) {
                            errorMsg = "لطفاً نام کاربری و رمز عبور را وارد کنید."
                            return@Button
                        }
                        scope.launch {
                            val user = withContext(Dispatchers.IO) { dao.findUserByUsername(u) }
                            if (user != null && user.passwordHash == AppPrefs.sha256(p)) {
                                onLoginSuccess(user)
                            } else {
                                errorMsg = "نام کاربری یا رمز عبور اشتباه است."
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = PakChoobTeal)
                ) {
                    Text("ورود به سامانه", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }

                Text(
                    text = "نام کاربری پیش‌فرض مدیر: admin",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.Gray
                )
            }
        }
    }
}

@Composable
fun SessionSelectorScreen(
    loggedInUser: UserEntity,
    companies: List<CompanyEntity>,
    dao: InventoryDao,
    onSelectSession: (CompanyEntity, InventorySessionEntity, Int) -> Unit,
    onLogout: () -> Unit
) {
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
                    containerColor = PakChoobGreen,
                    titleContentColor = Color.White
                ),
                title = {
                    Column {
                        Text("انتخاب شرکت و شماره انبارگردانی", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            text = "کاربر: ${loggedInUser.fullName} (${loggedInUser.username})",
                            fontSize = 11.sp,
                            color = Color(0xFFD7F2EC)
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onLogout) {
                        Icon(Icons.Default.Logout, contentDescription = "خروج", tint = Color.White)
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(PakChoobCream)
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = PakChoobSoft),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("دسترسی‌های شما:", fontWeight = FontWeight.Bold, color = PakChoobGreen, fontSize = 12.sp)
                    Text(loggedInUser.permissionsSummary(), fontSize = 12.sp, color = PakChoobWood)
                }
            }

            Text("۱. انتخاب شرکت:", fontWeight = FontWeight.Bold, color = PakChoobGreen, fontSize = 15.sp)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                companies.forEach { comp ->
                    val isSelected = comp.companyCode == selectedCompany?.companyCode
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedCompanyCode = comp.companyCode }
                            .border(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) PakChoobTeal else Color(0xFFE2E8F0),
                                shape = RoundedCornerShape(12.dp)
                            ),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = if (isSelected) PakChoobSoft else Color.White)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Business, contentDescription = null, tint = PakChoobTeal)
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(comp.name, fontWeight = FontWeight.Bold)
                                    Text("کد شرکت: ${comp.companyCode}", fontSize = 12.sp, color = Color.DarkGray)
                                }
                            }
                            if (isSelected) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = PakChoobTeal)
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("۲. انتخاب شماره سند انبارگردانی:", fontWeight = FontWeight.Bold, color = PakChoobGreen, fontSize = 15.sp)
                if (loggedInUser.isAdmin && selectedCompany != null) {
                    TextButton(onClick = { showQuickAddSession = true }) {
                        Text("+ شماره جدید")
                    }
                }
            }

            if (sessions.isEmpty()) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp).fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "هیچ شماره انبارگردانی برای شرکت ${selectedCompany?.companyCode ?: ""} ثبت نشده است.",
                            color = Color.Gray,
                            textAlign = TextAlign.Center
                        )
                        if (loggedInUser.isAdmin && selectedCompany != null) {
                            Button(
                                onClick = { showQuickAddSession = true },
                                colors = ButtonDefaults.buttonColors(containerColor = PakChoobTeal)
                            ) {
                                Text("ایجاد اولین شماره انبارگردانی")
                            }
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
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            elevation = CardDefaults.cardElevation(2.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            text = "سند: ${sess.sessionNo}",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp,
                                            color = PakChoobGreen
                                        )
                                        Text(
                                            text = if (sess.isActive) "فعال" else "غیرفعال (فقط دانلود)",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (sess.isActive) OkGreen else ConflictRed,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(if (sess.isActive) OkGreenBg else ConflictRedBg)
                                                .padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                    Text("تاریخ انبارگردانی: ${sess.sessionDate}", fontSize = 12.sp, color = Color.DarkGray)
                                    if (sess.title.isNotBlank()) {
                                        Text(sess.title, fontSize = 12.sp, color = Color.Gray)
                                    }
                                }
                                Icon(
                                    imageVector = if (sess.isActive) Icons.Default.ArrowForward else Icons.Default.Download,
                                    contentDescription = null,
                                    tint = if (sess.isActive) PakChoobTeal else PakChoobWood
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
                    colors = ButtonDefaults.buttonColors(containerColor = PakChoobTeal)
                ) { Text("ذخیره") }
            },
            dismissButton = { TextButton(onClick = { showQuickAddSession = false }) { Text("انصراف") } }
        )
    }
}
