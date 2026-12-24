package ir.pakchoob.inventory.ui

import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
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

@Composable
fun SettingsScreen(
    companies: List<CompanyEntity>,
    sessions: List<InventorySessionEntity>,
    users: List<UserEntity>,
    activeCompanyCode: String,
    activeSession: InventorySessionEntity,
    activeUser: UserEntity,
    isDarkMode: Boolean,
    abnormalQtyThreshold: Double,
    prefs: AppPrefs,
    dao: InventoryDao,
    onToggleDarkMode: (Boolean) -> Unit,
    onUpdateThreshold: (Double) -> Unit,
    onShowAbout: () -> Unit,
    onSelectCompany: (String) -> Unit,
    onSelectSession: (InventorySessionEntity) -> Unit,
    onSaveFullBackup: () -> Unit,
    onShareFullBackup: () -> Unit
) {
    val p = LocalAppPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var macInput by remember { mutableStateOf(prefs.customDeviceMac) }
    var thresholdInput by remember(abnormalQtyThreshold) { mutableStateOf(abnormalQtyThreshold.toLong().toString()) }
    val detectedMac = remember(macInput) { prefs.getEffectiveDeviceMac() }
    val deviceUid = remember { prefs.getDeviceUid() }

    var showAddCompany by remember { mutableStateOf(false) }
    var editingCompany by remember { mutableStateOf<CompanyEntity?>(null) }
    var companyPendingDelete by remember { mutableStateOf<CompanyEntity?>(null) }
    var companyDeleteBlockedMsg by remember { mutableStateOf<String?>(null) }

    var showAddSession by remember { mutableStateOf(false) }
    var editingSession by remember { mutableStateOf<InventorySessionEntity?>(null) }

    var showAddUser by remember { mutableStateOf(false) }
    var editingUser by remember { mutableStateOf<UserEntity?>(null) }
    var userPendingDelete by remember { mutableStateOf<UserEntity?>(null) }

    var showResetDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.canvas)
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 0. Appearance (Dark Mode) + Abnormal Qty Guard Threshold + About/Version
        Card(colors = CardDefaults.cardColors(containerColor = p.card), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("ظاهر برنامه، هشدار عدد غیرعادی و نسخه", fontWeight = FontWeight.Bold, color = p.primary, fontSize = 15.sp)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(if (isDarkMode) Icons.Default.DarkMode else Icons.Default.LightMode, contentDescription = null, tint = p.primary)
                        Column {
                            Text("حالت شب انبار (Dark Mode)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = p.textPrimary)
                            Text("مناسب راهروهای کم‌نور و صرفه‌جویی در باتری", fontSize = 11.sp, color = p.textMuted)
                        }
                    }
                    Switch(checked = isDarkMode, onCheckedChange = onToggleDarkMode)
                }

                HorizontalDivider(color = p.divider)

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = thresholdInput,
                        onValueChange = { thresholdInput = it },
                        label = { Text("سقف هشدار عدد غیرعادی", fontSize = 12.sp) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            val d = XlsxHelper.normalizePersianDigits(thresholdInput.trim()).toDoubleOrNull()
                            if (d != null && d >= 1.0) {
                                onUpdateThreshold(d)
                                Toast.makeText(context, "سقف هشدار ذخیره شد ✅", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, "عدد معتبر وارد کنید", Toast.LENGTH_SHORT).show()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = p.primary)
                    ) { Text("ذخیره") }
                }

                OutlinedButton(
                    onClick = onShowAbout,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("نسخه برنامه (v${AppVersionInfo.VERSION_NAME}) و توسعه‌دهندگان", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        }

        // 1. Companies Management
        Card(colors = CardDefaults.cardColors(containerColor = p.card), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("مدیریت شرکت‌ها (چندشرکتی)", fontWeight = FontWeight.Bold, color = p.primary, fontSize = 15.sp)
                    TextButton(onClick = { showAddCompany = true }) { Text("+ افزودن شرکت") }
                }
                companies.forEach { comp ->
                    val selected = comp.companyCode == activeCompanyCode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) p.okGreenBg else p.sand)
                            .clickable { onSelectCompany(comp.companyCode) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${comp.companyCode} - ${comp.name}", fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, fontSize = 13.sp, color = p.textPrimary)
                            if (selected) Text("شرکت فعال فعلی ✓", fontSize = 10.sp, color = p.okGreen)
                        }
                        Row {
                            IconButton(onClick = { editingCompany = comp }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Default.Edit, contentDescription = "ویرایش شرح", tint = p.primaryAccent, modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = {
                                    scope.launch {
                                        val linkedCount = withContext(Dispatchers.IO) { dao.countCompanyLinkedData(comp.companyCode) }
                                        if (linkedCount > 0) {
                                            companyDeleteBlockedMsg = "امکان حذف شرکت «${comp.name} (${comp.companyCode})» وجود ندارد؛ چون $linkedCount رکورد داده برای این شرکت در سیستم ثبت شده است."
                                        } else if (companies.size <= 1) {
                                            companyDeleteBlockedMsg = "حداقل یک شرکت باید در سیستم باقی بماند."
                                        } else {
                                            companyPendingDelete = comp
                                        }
                                    }
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "حذف شرکت", tint = p.conflictRed, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        // 2. Inventory Sessions Management
        Card(colors = CardDefaults.cardColors(containerColor = p.card), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("شماره‌های انبارگردانی ($activeCompanyCode)", fontWeight = FontWeight.Bold, color = p.primary, fontSize = 15.sp)
                    TextButton(onClick = { showAddSession = true }) { Text("+ شماره جدید") }
                }

                sessions.forEach { sess ->
                    val isCurrent = sess.id == activeSession.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isCurrent) p.okGreenBg else p.sand)
                            .clickable { onSelectSession(sess) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("سند: ${sess.sessionNo}", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = p.primary)
                                Text(if (sess.isActive) "فعال" else "غیرفعال", fontSize = 10.sp, color = if (sess.isActive) p.okGreen else p.conflictRed, fontWeight = FontWeight.Bold)
                            }
                            Text("تاریخ: ${sess.sessionDate}${if (sess.title.isNotBlank()) " • ${sess.title}" else ""}", fontSize = 11.sp, color = p.textSecondary)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(
                                checked = sess.isActive,
                                onCheckedChange = { checked ->
                                    val updated = sess.copy(isActive = checked)
                                    scope.launch(Dispatchers.IO) { dao.updateSession(updated) }
                                    if (isCurrent) onSelectSession(updated)
                                }
                            )
                            IconButton(onClick = { editingSession = sess }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Default.Edit, contentDescription = "ویرایش سند", tint = p.primaryAccent, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        // 3. Users & Checkbox Permissions
        Card(colors = CardDefaults.cardColors(containerColor = p.card), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("کاربران و سطح دسترسی", fontWeight = FontWeight.Bold, color = p.primary, fontSize = 15.sp)
                    TextButton(onClick = { showAddUser = true }) { Text("+ تعریف کاربر") }
                }

                users.forEach { usr ->
                    val isMe = usr.id == activeUser.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isMe) p.okGreenBg else p.sand)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${usr.fullName} (${usr.username})${if (isMe) " • شما" else ""}", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = p.textPrimary)
                            Text(usr.permissionsSummary(), fontSize = 11.sp, color = p.textSecondary)
                        }
                        Row {
                            IconButton(onClick = { editingUser = usr }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Default.Edit, contentDescription = "ویرایش کاربر", tint = p.primaryAccent, modifier = Modifier.size(18.dp))
                            }
                            if (!isMe) {
                                IconButton(onClick = { userPendingDelete = usr }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Default.Delete, contentDescription = "حذف کاربر", tint = p.conflictRed, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. Device MAC / Identifier
        Card(colors = CardDefaults.cardColors(containerColor = p.card), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("شناسه دستگاه (تطبیق چنددستگاهی)", fontWeight = FontWeight.Bold, color = p.primary, fontSize = 14.sp)
                OutlinedTextField(
                    value = macInput, onValueChange = { macInput = it },
                    label = { Text("برچسب / MAC دستی دستگاه (اختیاری)") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true
                )
                Text("شناسه فعال در خروجی اکسل: $detectedMac | UID: $deviceUid", fontSize = 11.sp, color = p.textSecondary)
                Button(
                    onClick = {
                        prefs.customDeviceMac = macInput.trim()
                        Toast.makeText(context, "شناسه دستگاه ذخیره شد", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = p.primaryAccent)
                ) { Text("ذخیره شناسه دستگاه") }
            }
        }

        // 5. Full Company Backup
        Card(colors = CardDefaults.cardColors(containerColor = p.sand), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("پشتیبان‌گیری یکجا از کل شمارش‌های شرکت ($activeCompanyCode)", fontWeight = FontWeight.Bold, color = p.primary, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = onSaveFullBackup, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = p.primary)) {
                        Icon(Icons.Default.Backup, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("ذخیره بکاپ", fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = onShareFullBackup, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("ارسال بکاپ", fontSize = 12.sp)
                    }
                }
            }
        }

        // 6. Admin Reset
        Card(colors = CardDefaults.cardColors(containerColor = p.conflictRedBg), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ریست داده‌های دیتابیس (فقط ادمین)", fontWeight = FontWeight.Bold, color = p.conflictRed)
                Text("برای ریست کردن شمارش‌ها یا کل داده‌ها، وارد کردن رمز ادمین الزامی است.", fontSize = 12.sp, color = p.textSecondary)
                Button(
                    onClick = { showResetDialog = true },
                    colors = ButtonDefaults.buttonColors(containerColor = p.conflictRed),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("ریست داده‌ها با رمز ادمین")
                }
            }
        }
    }

    // --- Dialogs ---
    if (showAddCompany) {
        var code by remember { mutableStateOf("") }
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddCompany = false },
            containerColor = p.card,
            title = { Text("افزودن شرکت جدید") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text("کد شرکت (مثلاً CO02)") }, singleLine = true)
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("نام / شرح شرکت") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleanCode = XlsxHelper.normalizePersianDigits(code.trim()).uppercase(Locale.US)
                        if (cleanCode.isBlank()) {
                            Toast.makeText(context, "کد شرکت را وارد کنید", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        scope.launch(Dispatchers.IO) { dao.upsertCompany(CompanyEntity(cleanCode, name.trim().ifBlank { cleanCode }, true)) }
                        showAddCompany = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = p.primary)
                ) { Text("ذخیره") }
            },
            dismissButton = { TextButton(onClick = { showAddCompany = false }) { Text("انصراف") } }
        )
    }

    if (editingCompany != null) {
        val comp = editingCompany!!
        var name by remember(comp.companyCode) { mutableStateOf(comp.name) }
        AlertDialog(
            onDismissRequest = { editingCompany = null },
            containerColor = p.card,
            title = { Text("ویرایش شرح شرکت (${comp.companyCode})") },
            text = {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("نام / شرح جدید شرکت") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (name.isBlank()) {
                            Toast.makeText(context, "شرح شرکت نمی‌تواند خالی باشد", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        scope.launch(Dispatchers.IO) { dao.upsertCompany(comp.copy(name = name.trim())) }
                        Toast.makeText(context, "شرح شرکت بروزرسانی شد ✅", Toast.LENGTH_SHORT).show()
                        editingCompany = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = p.primary)
                ) { Text("ذخیره تغییرات") }
            },
            dismissButton = { TextButton(onClick = { editingCompany = null }) { Text("انصراف") } }
        )
    }

    if (companyDeleteBlockedMsg != null) {
        AlertDialog(
            onDismissRequest = { companyDeleteBlockedMsg = null },
            containerColor = p.card,
            title = { Text("امکان حذف وجود ندارد", color = p.conflictRed) },
            text = { Text(companyDeleteBlockedMsg!!) },
            confirmButton = { TextButton(onClick = { companyDeleteBlockedMsg = null }) { Text("متوجه شدم") } }
        )
    }

    if (companyPendingDelete != null) {
        val comp = companyPendingDelete!!
        AlertDialog(
            onDismissRequest = { companyPendingDelete = null },
            containerColor = p.card,
            title = { Text("تأیید حذف شرکت", color = p.conflictRed) },
            text = { Text("هیچ داده‌ای برای شرکت «${comp.name} (${comp.companyCode})» ثبت نشده است. آیا از حذف آن مطمئن هستید؟") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = p.conflictRed),
                    onClick = {
                        scope.launch(Dispatchers.IO) { dao.deleteCompany(comp) }
                        if (activeCompanyCode == comp.companyCode) {
                            companies.firstOrNull { it.companyCode != comp.companyCode }?.let { onSelectCompany(it.companyCode) }
                        }
                        Toast.makeText(context, "شرکت حذف شد", Toast.LENGTH_SHORT).show()
                        companyPendingDelete = null
                    }
                ) { Text("بله، حذف شود") }
            },
            dismissButton = { TextButton(onClick = { companyPendingDelete = null }) { Text("انصراف") } }
        )
    }

    if (showAddSession || editingSession != null) {
        val editTarget = editingSession
        var sNo by remember(editTarget) { mutableStateOf(editTarget?.sessionNo ?: "") }
        var sDate by remember(editTarget) { mutableStateOf(editTarget?.sessionDate ?: JalaliDateUtil.todayShamsi()) }
        var sTitle by remember(editTarget) { mutableStateOf(editTarget?.title ?: "") }
        var sActive by remember(editTarget) { mutableStateOf(editTarget?.isActive ?: true) }

        AlertDialog(
            onDismissRequest = { showAddSession = false; editingSession = null },
            containerColor = p.card,
            title = { Text(if (editTarget == null) "تعریف شماره انبارگردانی جدید" else "ویرایش شماره انبارگردانی") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = sNo, onValueChange = { sNo = it }, enabled = editTarget == null, label = { Text("شماره سند انبارگردانی") }, singleLine = true)
                    OutlinedTextField(value = sDate, onValueChange = { sDate = it }, label = { Text("تاریخ انبارگردانی") }, singleLine = true)
                    OutlinedTextField(value = sTitle, onValueChange = { sTitle = it }, label = { Text("شرح (اختیاری)") }, singleLine = true)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = sActive, onCheckedChange = { sActive = it })
                        Text("فعال برای شمارش (غیرفعال = فقط دانلود/ادغام)", fontSize = 12.sp)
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
                            if (editTarget == null) {
                                dao.upsertSession(InventorySessionEntity(companyCode = activeCompanyCode, sessionNo = cleanNo, sessionDate = sDate.trim().ifBlank { JalaliDateUtil.todayShamsi() }, title = sTitle.trim(), isActive = sActive))
                            } else {
                                val updated = editTarget.copy(sessionDate = sDate.trim().ifBlank { editTarget.sessionDate }, title = sTitle.trim(), isActive = sActive)
                                dao.updateSession(updated)
                                if (updated.id == activeSession.id) withContext(Dispatchers.Main) { onSelectSession(updated) }
                            }
                        }
                        showAddSession = false
                        editingSession = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = p.primary)
                ) { Text("ذخیره") }
            },
            dismissButton = { TextButton(onClick = { showAddSession = false; editingSession = null }) { Text("انصراف") } }
        )
    }

    if (showAddUser || editingUser != null) {
        val editTarget = editingUser
        var username by remember(editTarget) { mutableStateOf(editTarget?.username ?: "") }
        var fullName by remember(editTarget) { mutableStateOf(editTarget?.fullName ?: "") }
        var password by remember(editTarget) { mutableStateOf("") }
        var canCount by remember(editTarget) { mutableStateOf(editTarget?.canCount ?: true) }
        var canEditLoc by remember(editTarget) { mutableStateOf(editTarget?.canEditLocation ?: false) }
        var canImport by remember(editTarget) { mutableStateOf(editTarget?.canImportExcel ?: false) }
        var canExport by remember(editTarget) { mutableStateOf(editTarget?.canExportExcel ?: true) }
        var isAdmin by remember(editTarget) { mutableStateOf(editTarget?.isAdmin ?: false) }

        AlertDialog(
            onDismissRequest = { showAddUser = false; editingUser = null },
            containerColor = p.card,
            title = { Text(if (editTarget == null) "تعریف کاربر جدید" else "ویرایش کاربر و دسترسی‌ها") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text("نام کاربری (User)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = fullName, onValueChange = { fullName = it }, label = { Text("نام و نام خانوادگی") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        value = password, onValueChange = { password = it },
                        label = { Text(if (editTarget == null) "رمز عبور (Password)" else "رمز عبور جدید (خالی = بدون تغییر)") },
                        visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(4.dp))
                    Text("دسترسی‌های کاربر (انتخاب چندتایی):", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = p.primary)
                    PermissionCheckRow("ثبت تعداد شمارش", canCount) { canCount = it }
                    PermissionCheckRow("اصلاح محل قرارگیری", canEditLoc) { canEditLoc = it }
                    PermissionCheckRow("آپلود فایل اکسل", canImport) { canImport = it }
                    PermissionCheckRow("دانلود و اشتراک‌گذاری اکسل", canExport) { canExport = it }
                    PermissionCheckRow("دسترسی ادمین (مشاهده تنظیمات)", isAdmin) { isAdmin = it }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val u = username.trim()
                        val fn = fullName.trim().ifBlank { u }
                        val rawPass = XlsxHelper.normalizePersianDigits(password.trim())
                        if (u.isBlank()) {
                            Toast.makeText(context, "نام کاربری الزامی است", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        if (editTarget == null && rawPass.isBlank()) {
                            Toast.makeText(context, "برای کاربر جدید رمز عبور وارد کنید", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    if (editTarget == null) {
                                        dao.insertUser(UserEntity(username = u, fullName = fn, passwordHash = AppPrefs.sha256(rawPass), canCount = canCount, canEditLocation = canEditLoc, canImportExcel = canImport, canExportExcel = canExport, isAdmin = isAdmin))
                                    } else {
                                        val finalAdmin = if (editTarget.isAdmin && !isAdmin && dao.countAdmins() <= 1) true else isAdmin
                                        val finalHash = if (rawPass.isNotBlank()) AppPrefs.sha256(rawPass) else editTarget.passwordHash
                                        dao.updateUser(editTarget.copy(username = u, fullName = fn, passwordHash = finalHash, canCount = canCount, canEditLocation = canEditLoc, canImportExcel = canImport, canExportExcel = canExport, isAdmin = finalAdmin))
                                    }
                                }
                                Toast.makeText(context, "اطلاعات کاربر ذخیره شد ✅", Toast.LENGTH_SHORT).show()
                                showAddUser = false
                                editingUser = null
                            } catch (_: Exception) {
                                Toast.makeText(context, "نام کاربری تکراری است", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = p.primary)
                ) { Text("ذخیره") }
            },
            dismissButton = { TextButton(onClick = { showAddUser = false; editingUser = null }) { Text("انصراف") } }
        )
    }

    if (userPendingDelete != null) {
        val target = userPendingDelete!!
        AlertDialog(
            onDismissRequest = { userPendingDelete = null },
            containerColor = p.card,
            title = { Text("حذف کاربر", color = p.conflictRed) },
            text = { Text("آیا از حذف کاربر «${target.fullName} (${target.username})» مطمئن هستید؟") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = p.conflictRed),
                    onClick = {
                        scope.launch {
                            val blocked = withContext(Dispatchers.IO) {
                                if (target.isAdmin && dao.countAdmins() <= 1) true
                                else { dao.deleteUser(target); false }
                            }
                            Toast.makeText(context, if (blocked) "آخرین ادمین سیستم را نمی‌توان حذف کرد" else "کاربر حذف شد", Toast.LENGTH_LONG).show()
                            userPendingDelete = null
                        }
                    }
                ) { Text("حذف") }
            },
            dismissButton = { TextButton(onClick = { userPendingDelete = null }) { Text("انصراف") } }
        )
    }

    if (showResetDialog) {
        var pin by remember { mutableStateOf("") }
        var resetMode by remember { mutableIntStateOf(0) }

        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            containerColor = p.card,
            title = { Text("تأیید ریست داده‌ها", color = p.conflictRed) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = pin, onValueChange = { pin = it },
                        label = { Text("رمز ادمین") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp)
                    )
                    PermissionCheckRow("فقط شمارش‌های سند فعلی (${activeSession.sessionNo})", resetMode == 0) { if (it) resetMode = 0 }
                    PermissionCheckRow("کل شمارش‌های همه اسناد", resetMode == 1) { if (it) resetMode = 1 }
                    PermissionCheckRow("پاکسازی کامل (کالاها + موجودی اسناد + محل‌ها + شمارش‌ها)", resetMode == 2) { if (it) resetMode = 2 }
                }
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = p.conflictRed),
                    onClick = {
                        val norm = XlsxHelper.normalizePersianDigits(pin.trim())
                        if (AppPrefs.sha256(norm) == SecurityConfig.ADMIN_RESET_SHA256) {
                            scope.launch(Dispatchers.IO) {
                                when (resetMode) {
                                    0 -> dao.resetSessionCountLogs(activeCompanyCode, activeSession.sessionNo)
                                    1 -> dao.resetAllCountLogs()
                                    2 -> {
                                        dao.resetAllCountLogs()
                                        dao.resetAllSessionStocks()
                                        dao.resetAllMasterItems()
                                        dao.resetAllLocations()
                                    }
                                }
                            }
                            Toast.makeText(context, "ریست داده‌ها انجام شد ✅", Toast.LENGTH_LONG).show()
                            showResetDialog = false
                        } else {
                            Toast.makeText(context, "رمز ادمین اشتباه است!", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) { Text("اجرای ریست") }
            },
            dismissButton = { TextButton(onClick = { showResetDialog = false }) { Text("انصراف") } }
        )
    }
}

@Composable
private fun PermissionCheckRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable { onCheckedChange(!checked) }.padding(vertical = 2.dp)
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Text(label, fontSize = 13.sp)
    }
}
