package com.freshstart.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

data class AppItem(val label: String, val pkg: String)

class MainActivity : ComponentActivity() {
    private var shizukuReady by mutableStateOf(false)
    private val onPermission = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh() }
    private val onBinder = Shizuku.OnBinderReceivedListener { refresh() }
    private val onDead = Shizuku.OnBinderDeadListener { shizukuReady = false }

    private fun refresh() { shizukuReady = Shell.ready() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Shizuku.addRequestPermissionResultListener(onPermission)
        Shizuku.addBinderReceivedListenerSticky(onBinder)
        Shizuku.addBinderDeadListener(onDead)
        setContent {
            Theme {
                var page by remember { mutableStateOf(0) }
                BackHandler(enabled = page != 0) { page = 0 }
                when (page) {
                    1 -> IdsScreen(shizukuReady, onBack = { page = 0 }, onAskPermission = { askPermission() })
                    2 -> NetScreen(shizukuReady, onBack = { page = 0 }, onAskPermission = { askPermission() })
                    else -> Screen(shizukuReady, { askPermission() }, onIds = { page = 1 }, onNet = { page = 2 })
                }
            }
        }
    }

    override fun onResume() { super.onResume(); refresh() }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(onPermission)
        Shizuku.removeBinderReceivedListener(onBinder)
        Shizuku.removeBinderDeadListener(onDead)
        super.onDestroy()
    }

    private fun askPermission() {
        if (Shizuku.pingBinder()) Shizuku.requestPermission(1)
        else android.widget.Toast.makeText(this, "شغّل Shizuku الأول", android.widget.Toast.LENGTH_LONG).show()
    }
}

@Composable
fun Theme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme())
        darkColorScheme(primary = Color(0xFF0A84FF), background = Color.Black, surface = Color(0xFF1C1C1E), error = Color(0xFFFF453A))
    else
        lightColorScheme(primary = Color(0xFF007AFF), background = Color(0xFFF2F2F7), surface = Color.White, error = Color(0xFFFF3B30))
    MaterialTheme(colorScheme = colors, content = content)
}

private fun loadApps(context: Context): List<AppItem> {
    val pm = context.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(launcher, 0)
        .filter { it.activityInfo.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0 }
        .map { AppItem(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
        .filter { it.pkg != context.packageName && it.pkg != "moe.shizuku.privileged.api" }
        .distinctBy { it.pkg }
        .sortedBy { it.label.lowercase() }
}

private fun openAdsSettings(context: Context): Boolean {
    val actions = listOf(
        "com.google.android.gms.settings.ADS_PRIVACY",
        "com.google.android.gms.ads.settings.AD_SETTINGS"
    )
    for (a in actions) {
        val ok = runCatching {
            context.startActivity(Intent(a).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        if (ok) return true
    }
    return runCatching {
        context.startActivity(
            Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.isSuccess
}

@Composable
private fun ToggleRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
        Text(text, Modifier.weight(1f), fontSize = 14.sp)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
fun Screen(ready: Boolean, askPermission: () -> Unit, onIds: () -> Unit, onNet: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val apps = remember { loadApps(context) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<AppItem?>(null) }
    var leftovers by remember { mutableStateOf(false) }
    var permissions by remember { mutableStateOf(true) }
    var reinstall by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }

    fun work(task: () -> String) = scope.launch {
        busy = true
        status = withContext(Dispatchers.IO) { task() }
        busy = false
    }

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(Modifier.padding(padding).padding(horizontal = 16.dp)) {
            Text("بداية جديدة", fontSize = 34.sp, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.padding(vertical = 8.dp))
            if (!ready) Button(onClick = askPermission, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("اسمح بصلاحية Shizuku", fontSize = 17.sp)
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(enabled = ready && !busy, onClick = { work { Shell.newIp() } }) { Text("إعادة الاتصال (IP)") }
                TextButton(onClick = onNet) { Text("الشبكة") }
                TextButton(onClick = {
                    if (!openAdsSettings(context)) status = "افتح: الإعدادات ← Google ← الإعلانات"
                }) { Text("معرّف الإعلانات") }
                TextButton(onClick = onIds) { Text("المعرّفات") }
            }
            OutlinedTextField(query, { query = it }, placeholder = { Text("ابحث عن تطبيق") },
                singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            if (status.isNotEmpty()) Text(status, color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(top = 8.dp))
            Spacer(Modifier.height(12.dp))
            val shown = apps.filter { it.label.contains(query, true) || it.pkg.contains(query, true) }
            LazyColumn(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface)) {
                items(shown, key = { it.pkg }) { app ->
                    Column(Modifier.fillMaxWidth()
                        .clickable(enabled = ready && !busy) { selected = app }
                        .padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(app.label, fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurface)
                        Text(app.pkg, fontSize = 13.sp, color = Color.Gray)
                    }
                    HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp)
                }
            }
        }
    }

    selected?.let { app ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text("تصفير ${app.label}؟") },
            text = {
                Column {
                    Text("هيتمسح الحساب والإعدادات وكل بيانات التطبيق، ومفيش رجوع.")
                    ToggleRow("احذف كمان ملفاته على الذاكرة (صور/نسخ احتياطية)", leftovers) { leftovers = it }
                    ToggleRow("ألغي أذوناته", permissions) { permissions = it }
                    ToggleRow("إعادة تثبيت نظيفة (يمسحه ويثبّته من جديد)", reinstall) { reinstall = it }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val pkg = app.pkg
                    val options = Shell.Options(leftovers, permissions, reinstall)
                    selected = null
                    work { Shell.reset(pkg, options) }
                }) { Text("تصفير", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { selected = null }) { Text("إلغاء") } }
        )
    }
}

@Composable
fun IdsScreen(ready: Boolean, onBack: () -> Unit, onAskPermission: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<Identifiers.Item>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }

    fun reload() { items = Identifiers.all(context) }

    LaunchedEffect(Unit) { reload() }

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(Modifier.padding(padding).padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("رجوع") }
                Text("المعرّفات", fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground)
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(onClick = {
                    if (!openAdsSettings(context)) status = "افتح: الإعدادات ← Google ← الإعلانات"
                }) { Text("إعادة تعيين معرّف الإعلانات") }
                TextButton(enabled = ready && !busy, onClick = { renaming = true }) { Text("تغيير اسم الجهاز") }
                TextButton(onClick = { reload() }) { Text("تحديث") }
            }
            if (!ready) TextButton(onClick = onAskPermission) { Text("اسمح بصلاحية Shizuku") }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
            if (status.isNotEmpty()) Text(status, fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.padding(vertical = 6.dp))
            Spacer(Modifier.height(8.dp))
            items.forEach { item ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                    Text(item.label, fontSize = 13.sp, color = Color.Gray, modifier = Modifier.weight(1f))
                    if (item.locked) Text("يحتاج روت", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                }
                Text(item.value, fontSize = 15.sp, color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(top = 2.dp))
                HorizontalDivider(Modifier.padding(top = 10.dp), thickness = 0.5.dp)
            }
            Spacer(Modifier.height(16.dp))
            Text("Android ID وGSF وIMEI والسيريال مش بيتغيروا غير بروت. اللي التطبيق ده بيغيّره: بيانات التطبيقات، الأذونات، الـ IP، واسم الجهاز.",
                fontSize = 12.sp, color = Color.Gray)
            Spacer(Modifier.height(24.dp))
        }
    }

    if (renaming) {
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("اسم الجهاز") },
            text = {
                OutlinedTextField(newName, { newName = it }, singleLine = true,
                    label = { Text("الاسم الجديد") }, shape = RoundedCornerShape(12.dp))
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = newName
                    renaming = false
                    scope.launch {
                        busy = true
                        status = withContext(Dispatchers.IO) { Shell.setDeviceName(name) }
                        busy = false
                        reload()
                    }
                }) { Text("حفظ") }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("إلغاء") } }
        )
    }
}

@Composable
fun NetScreen(ready: Boolean, onBack: () -> Unit, onAskPermission: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var ip by remember { mutableStateOf<String?>(null) }
    var dns by remember { mutableStateOf("—") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var dnsOpen by remember { mutableStateOf(false) }
    var host by remember { mutableStateOf("") }

    fun reload() = scope.launch {
        busy = true
        val publicIp = withContext(Dispatchers.IO) { Net.publicIp() }
        val dnsState = if (ready) withContext(Dispatchers.IO) { Shell.privateDnsState() } else "يحتاج Shizuku"
        ip = publicIp
        dns = dnsState
        busy = false
    }

    fun applyDns(mode: String, server: String) = scope.launch {
        busy = true
        status = withContext(Dispatchers.IO) { Shell.setPrivateDns(mode, server) }
        busy = false
        reload()
    }

    LaunchedEffect(ready) { reload() }

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(Modifier.padding(padding).padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("رجوع") }
                Text("الشبكة", fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground)
            }
            Text("الـ IP الحالي", fontSize = 13.sp, color = Color.Gray)
            Text(ip ?: "…", fontSize = 24.sp, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.padding(vertical = 4.dp))
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(enabled = ready && !busy, onClick = {
                    scope.launch {
                        busy = true
                        status = withContext(Dispatchers.IO) { Shell.newIp() }
                        busy = false
                        reload()
                    }
                }) { Text("غيّر الـ IP") }
                TextButton(enabled = ready, onClick = { dnsOpen = true }) { Text("DNS خاص") }
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(android.provider.Settings.ACTION_VPN_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }) { Text("VPN") }
            }
            if (!ready) TextButton(onClick = onAskPermission) { Text("اسمح بصلاحية Shizuku") }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
            if (status.isNotEmpty()) Text(status, fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.padding(vertical = 6.dp))
            Text("DNS الخاص: $dns", fontSize = 14.sp, color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(top = 8.dp))
            Spacer(Modifier.height(16.dp))
            Text("إعادة الاتصال بتغيّر الـ IP على بيانات الموبايل. على الواي فاي محتاج VPN.",
                fontSize = 12.sp, color = Color.Gray)
            Spacer(Modifier.height(24.dp))
        }
    }

    if (dnsOpen) {
        AlertDialog(
            onDismissRequest = { dnsOpen = false },
            title = { Text("DNS خاص") },
            text = {
                Column {
                    TextButton(onClick = { dnsOpen = false; applyDns("off", "") }) { Text("مقفول") }
                    TextButton(onClick = { dnsOpen = false; applyDns("auto", "") }) { Text("تلقائي") }
                    OutlinedTextField(host, { host = it }, singleLine = true,
                        label = { Text("سيرفر مخصص مثل dns.google") }, shape = RoundedCornerShape(12.dp))
                    TextButton(onClick = { dnsOpen = false; applyDns("host", host) }) { Text("استخدم السيرفر") }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { dnsOpen = false }) { Text("إلغاء") } }
        )
    }
}
