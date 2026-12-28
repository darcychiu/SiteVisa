@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.lnstin.sitevisa.ui

import android.Manifest
import android.location.Location
import android.location.LocationManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.lnstin.sitevisa.data.Dict
import com.lnstin.sitevisa.data.Project
import com.lnstin.sitevisa.data.Record
import com.lnstin.sitevisa.data.Repo
import com.lnstin.sitevisa.data.Section
import com.lnstin.sitevisa.export.DocxExporter
import com.lnstin.sitevisa.export.ExportResult
import com.lnstin.sitevisa.sync.SyncManager
import com.lnstin.sitevisa.util.AppUpdater
import com.lnstin.sitevisa.util.Chainage
import com.lnstin.sitevisa.util.LocationHelper
import com.lnstin.sitevisa.util.ReleaseInfo
import com.lnstin.sitevisa.util.S36Alignment
import com.lnstin.sitevisa.util.fmtNum
import com.lnstin.sitevisa.util.fmtTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

private val listPadding = PaddingValues(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 96.dp)

// ======================= 项目列表 =======================
@Composable
fun ProjectsScreen(nav: Nav) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentVer = remember { AppUpdater.currentVersion(ctx) }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Project?>(null) }
    var deleting by remember { mutableStateOf<Project?>(null) }
    var checkingUpdate by remember { mutableStateOf(false) }
    var availableRelease by remember { mutableStateOf<ReleaseInfo?>(null) }
    val projects = Repo.activeProjects()

    LaunchedEffect(Unit) {
        if (!AppUpdater.autoCheckedThisSession) {
            AppUpdater.autoCheckedThisSession = true
            val found = runCatching { withContext(Dispatchers.IO) { AppUpdater.checkLatest(ctx) } }.getOrNull()
            if (found != null) availableRelease = found
        }
    }

    fun manualCheckUpdate() {
        scope.launch {
            checkingUpdate = true
            try {
                val found = withContext(Dispatchers.IO) { AppUpdater.checkLatest(ctx) }
                if (found != null) {
                    availableRelease = found
                } else {
                    Toast.makeText(ctx, "当前已是最新版本 (v$currentVer)", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(ctx, "检查更新失败：${e.message ?: "请检查网络"}", Toast.LENGTH_LONG).show()
            } finally {
                checkingUpdate = false
            }
        }
    }

    Scaffold(
        topBar = {
            AppBar(
                "现场签证记录",
                "请选择项目 · v$currentVer",
                actions = {
                    TextButton(
                        onClick = { nav.go(Screen.SyncSettings) },
                        colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
                    ) {
                        Icon(Icons.Filled.Person, contentDescription = null)
                        Spacer(Modifier.width(2.dp))
                        Text(if (SyncManager.isLoggedIn) "云同步" else "登录")
                    }
                    TextButton(
                        onClick = { manualCheckUpdate() },
                        enabled = !checkingUpdate,
                        colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null)
                        Spacer(Modifier.width(2.dp))
                        Text("更新")
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { adding = true },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("新建项目") },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            Surface(
                onClick = { nav.go(Screen.SyncSettings) },
                color = if (SyncManager.isLoggedIn) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text(
                        SyncManager.statusSummary(Repo.data),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                    )
                    SyncManager.lastError?.let { err ->
                        Text(
                            "同步提示：$err",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
            if (projects.isEmpty()) {
                EmptyHint("暂无项目，点击右下角新建")
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = listPadding,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(projects, key = { it.id }) { p ->
                        ItemCard(
                            title = p.name,
                            subtitle = "段落 ${Repo.sectionsOf(p.id).size} 个 · 记录 ${Repo.countRecordsInProject(p.id)} 条",
                            onClick = { nav.go(Screen.VisaTypes(p.id)) },
                            onEdit = { editing = p },
                            onDelete = if (SyncManager.canDelete(p.createdBy)) { { deleting = p } } else null,
                        )
                    }
                }
            }
        }
    }

    if (adding) {
        TextInputDialog("新建项目", "项目名称", "", onConfirm = { Repo.addProject(it) }, onDismiss = { adding = false })
    }
    editing?.let { p ->
        TextInputDialog("编辑项目", "项目名称", p.name, onConfirm = { Repo.renameProject(p.id, it) }, onDismiss = { editing = null })
    }
    deleting?.let { p ->
        ConfirmDialog(
            "删除项目",
            "确定删除「${p.name}」及其下所有段落、记录和照片？此操作不可恢复。",
            onConfirm = { Repo.deleteProject(p.id) },
            onDismiss = { deleting = null },
        )
    }
    if (checkingUpdate) BusyDialog("正在检查新版本…")
    availableRelease?.let { rel ->
        UpdateDialog(currentVer, rel) { availableRelease = null }
    }
}

@Composable
private fun UpdateDialog(currentVersion: String, info: ReleaseInfo, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    var downloading by remember(info.tagName) { mutableStateOf(false) }
    var downloadedFile by remember(info.tagName) { mutableStateOf<File?>(null) }
    var bytesDown by remember(info.tagName) { mutableLongStateOf(0L) }
    var bytesTotal by remember(info.tagName) { mutableLongStateOf(info.apkSize) }
    var errorMsg by remember(info.tagName) { mutableStateOf<String?>(null) }
    var needInstallPerm by remember(info.tagName) { mutableStateOf(false) }
    val cancelFlag = remember(info.tagName) { AtomicBoolean(false) }

    DisposableEffect(info.tagName) {
        onDispose { cancelFlag.set(true) }
    }

    fun tryInstall(file: File) {
        if (AppUpdater.canInstallPackages(ctx)) {
            needInstallPerm = false
            runCatching { AppUpdater.installApk(ctx, file) }.onFailure {
                errorMsg = "无法调起安装：${it.message}"
            }
        } else {
            needInstallPerm = true
        }
    }

    fun startDownload() {
        cancelFlag.set(false)
        downloading = true
        errorMsg = null
        bytesDown = 0L
        bytesTotal = info.apkSize
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    AppUpdater.downloadApk(ctx, info, cancelFlag) { d, t ->
                        mainHandler.post {
                            bytesDown = d
                            if (t > 0L) bytesTotal = t
                        }
                    }
                }
                downloadedFile = file
                downloading = false
                tryInstall(file)
            } catch (_: CancellationException) {
                downloading = false
            } catch (e: Exception) {
                downloading = false
                errorMsg = e.message ?: "下载失败"
            }
        }
    }

    fun fmtMb(bytes: Long): String = String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))

    AlertDialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        title = { Text("发现新版本 v${info.version}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "当前版本：v$currentVersion → 最新版本：v${info.version}" +
                        (if (info.apkSize > 0L) "（${fmtMb(info.apkSize)}）" else ""),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                )
                if (info.notes.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp),
                    ) {
                        Text(
                            info.notes.trim(),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.verticalScroll(rememberScrollState()).padding(10.dp),
                        )
                    }
                }
                if (downloading) {
                    if (bytesTotal > 0L) {
                        val frac = (bytesDown.toFloat() / bytesTotal.toFloat()).coerceIn(0f, 1f)
                        LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                        Text(
                            "正在下载：${fmtMb(bytesDown)} / ${fmtMb(bytesTotal)} (${(frac * 100).toInt()}%)",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("正在下载：${fmtMb(bytesDown)}", style = MaterialTheme.typography.bodySmall)
                    }
                }
                downloadedFile?.let {
                    Text(
                        if (needInstallPerm) {
                            "安装包已下载。请先允许本应用「安装未知应用」权限，授权返回后点「立即安装」。"
                        } else {
                            "安装包已下载完成，请在系统弹窗中确认覆盖安装（原有数据不会丢失）。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                errorMsg?.let { msg ->
                    Text(
                        "提示：$msg（若国内访问 GitHub 较慢，可尝试「浏览器打开」）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            when {
                downloading -> TextButton(onClick = { cancelFlag.set(true) }) { Text("取消下载") }
                downloadedFile != null -> {
                    val file = downloadedFile!!
                    if (needInstallPerm) {
                        Button(onClick = {
                            AppUpdater.openInstallPermissionSettings(ctx)
                            needInstallPerm = false
                        }) { Text("去开启安装权限") }
                    } else {
                        Button(onClick = { tryInstall(file) }) { Text("立即安装") }
                    }
                }
                else -> Button(onClick = { startDownload() }) { Text("立即更新") }
            }
        },
        dismissButton = {
            if (!downloading) {
                Row {
                    if (downloadedFile != null && needInstallPerm) {
                        TextButton(onClick = { tryInstall(downloadedFile!!) }) { Text("立即安装") }
                    } else if (info.htmlUrl.isNotBlank() && downloadedFile == null) {
                        OutlinedButton(onClick = { AppUpdater.openInBrowser(ctx, info.htmlUrl) }) { Text("浏览器打开") }
                    }
                    TextButton(onClick = onDismiss) { Text(if (downloadedFile != null) "关闭" else "暂不更新") }
                }
            }
        },
    )
}

// ======================= 签证类型（项目之后、段落之前） =======================
@Composable
fun VisaTypesScreen(nav: Nav, projectId: String) {
    val project = Repo.project(projectId)
    if (project == null) {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val ctx = LocalContext.current
    val dictTypes = Repo.visaTypes()
    val itemsList = Repo.visaTypesForProject(projectId)
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            AppBar(
                "选择签证类型",
                project.name,
                onBack = { nav.back() },
                actions = {
                    TextButton(
                        onClick = { nav.go(Screen.GpsTools(projectId)) },
                        colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
                    ) {
                        Icon(Icons.Filled.LocationOn, contentDescription = null)
                        Spacer(Modifier.width(2.dp))
                        Text("GPS测量")
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { adding = true },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("新建签证类型") },
            )
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = listPadding,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "__process_entry__") {
                val procRecCount = Repo.processRecords(projectId).size
                ItemCard(
                    title = "现场工序照片记录",
                    subtitle = "按施工工序录入起止桩号及施工前/中/后照片",
                    badge = "$procRecCount 条",
                    onClick = { nav.go(Screen.Processes(projectId)) },
                )
            }
            items(itemsList, key = { it }) { v ->
                ItemCard(
                    title = v,
                    subtitle = "段落 ${Repo.sectionsOf(projectId, v).size} 个",
                    badge = "${Repo.countRecordsInProject(projectId, v)} 条",
                    onClick = { nav.go(Screen.Sections(projectId, v)) },
                    onEdit = { editing = v },
                    onDelete = if (v in dictTypes) {
                        {
                            if (dictTypes.size <= 1) {
                                Toast.makeText(ctx, "至少保留 1 个签证类型", Toast.LENGTH_SHORT).show()
                            } else {
                                deleting = v
                            }
                        }
                    } else null,
                )
            }
        }
    }

    if (adding) {
        TextInputDialog(
            title = "新建签证类型",
            label = "签证类型名称",
            initial = "",
            onConfirm = { Repo.addVisaType(it) },
            onDismiss = { adding = false },
        )
    }
    editing?.let { old ->
        TextInputDialog(
            title = "编辑签证类型",
            label = "签证类型名称",
            initial = old,
            onConfirm = { newName -> Repo.renameVisaType(old, newName) },
            onDismiss = { editing = null },
        )
    }
    deleting?.let { v ->
        ConfirmDialog(
            title = "移除签证类型",
            text = "确定将「$v」从签证类型列表中移除？（已录入的历史记录不会丢失）",
            confirmText = "移除",
            onConfirm = { Repo.deleteVisaType(v) },
            onDismiss = { deleting = null },
        )
    }
}

// ======================= 段落列表（签证类型之后） =======================
@Composable
fun SectionsScreen(nav: Nav, projectId: String, visaType: String) {
    val project = Repo.project(projectId)
    if (project == null) {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Section?>(null) }
    var deleting by remember { mutableStateOf<Section?>(null) }
    val sections = Repo.sectionsOf(projectId, visaType)

    Scaffold(
        topBar = {
            AppBar(
                "选择段落",
                "$visaType · ${project.name}",
                onBack = { nav.back() },
                actions = {
                    TextButton(
                        onClick = { nav.go(Screen.GpsTools(projectId)) },
                        colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
                    ) {
                        Icon(Icons.Filled.LocationOn, contentDescription = null)
                        Spacer(Modifier.width(2.dp))
                        Text("GPS测量")
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { adding = true },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("新建段落") },
            )
        },
    ) { pad ->
        if (sections.isEmpty()) {
            Column(Modifier.padding(pad)) { EmptyHint("暂无段落\n点击右下角「新建段落」，例如：上行 K14 ~ K16") }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(pad),
                contentPadding = listPadding,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(sections, key = { it.id }) { s ->
                    ItemCard(
                        title = s.title,
                        subtitle = listOf("记录 ${Repo.countRecords(s.id, visaType)} 条", s.remark)
                            .filter { it.isNotBlank() }.joinToString(" · "),
                        onClick = { nav.go(Screen.Diseases(s.id, visaType)) },
                        onEdit = { editing = s },
                        onDelete = if (SyncManager.canDelete(s.createdBy)) { { deleting = s } } else null,
                    )
                }
            }
        }
    }

    if (adding) SectionDialog(projectId, visaType, null) { adding = false }
    editing?.let { s -> SectionDialog(projectId, visaType, s) { editing = null } }
    deleting?.let { s ->
        ConfirmDialog(
            "删除段落",
            "确定删除段落「${s.title}」及其下所有记录和照片？此操作不可恢复。",
            onConfirm = { Repo.deleteSection(s.id) },
            onDismiss = { deleting = null },
        )
    }
}

// ======================= GPS 桩位测量与单点校准页面 =======================
@Composable
fun GpsToolsScreen(nav: Nav, projectId: String) {
    val project = Repo.project(projectId)
    if (project == null) {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val cal = Repo.calibrationOf(projectId)

    var lastLoc by remember { mutableStateOf<Location?>(null) }
    var lastMeasuredAt by remember { mutableLongStateOf(0L) }
    var refInput by remember { mutableStateOf("") }
    var offsetInput by remember { mutableStateOf("5.5") }
    var pendingAction by remember { mutableStateOf<String?>(null) }
    var locating by remember { mutableStateOf(false) }
    var cancelLocate by remember { mutableStateOf<(() -> Unit)?>(null) }

    DisposableEffect(Unit) {
        onDispose { cancelLocate?.invoke() }
    }

    fun startMeasure() {
        locating = true
        cancelLocate = LocationHelper.requestOnce(
            ctx,
            onResult = { loc ->
                locating = false
                cancelLocate = null
                lastLoc = loc
                lastMeasuredAt = System.currentTimeMillis()
            },
            onError = { err ->
                locating = false
                cancelLocate = null
                Toast.makeText(ctx, err, Toast.LENGTH_LONG).show()
            },
        )
    }

    fun startCalibrate() {
        val meters = Chainage.parse(refInput)
        val off = offsetInput.trim().toDoubleOrNull()
        if (meters == null) {
            Toast.makeText(ctx, "请先输入当前站立的已知桩号", Toast.LENGTH_SHORT).show()
            return
        }
        if (off == null) {
            Toast.makeText(ctx, "请输入正确的站立位置横距", Toast.LENGTH_SHORT).show()
            return
        }
        locating = true
        cancelLocate = LocationHelper.requestOnce(
            ctx,
            onResult = { loc ->
                locating = false
                cancelLocate = null
                val newCal = S36Alignment.computeCalibration(
                    loc.latitude,
                    loc.longitude,
                    meters.toDouble(),
                    off,
                )
                Repo.saveCalibration(projectId, newCal)
                lastLoc = loc
                lastMeasuredAt = System.currentTimeMillis()
                Toast.makeText(ctx, "校准成功（定位精度 ±${fmtNum(loc.accuracy.toDouble())}m）", Toast.LENGTH_LONG).show()
            },
            onError = { err ->
                locating = false
                cancelLocate = null
                Toast.makeText(ctx, err, Toast.LENGTH_LONG).show()
            },
        )
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        val granted = res[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            res[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        val act = pendingAction
        pendingAction = null
        if (!granted) {
            Toast.makeText(ctx, "未授予位置权限，无法使用 GPS 功能", Toast.LENGTH_SHORT).show()
        } else if (act == "measure") {
            startMeasure()
        } else if (act == "calibrate") {
            startCalibrate()
        }
    }

    fun launchWithPerm(action: String, block: () -> Unit) {
        if (LocationHelper.hasPermission(ctx)) {
            block()
        } else {
            pendingAction = action
            permLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                )
            )
        }
    }

    val parsed = Chainage.parse(refInput)
    val parsedOffset = offsetInput.trim().toDoubleOrNull()
    val measResult = remember(lastLoc, cal) {
        lastLoc?.let { S36Alignment.project(it.latitude, it.longitude, cal) }
    }
    val laneOptions = listOf(
        "上行硬路肩边 (+12.25m)" to "12.25",
        "上行行车道 (+5.5m)" to "5.5",
        "道路中线 (0m)" to "0",
        "下行行车道 (-5.5m)" to "-5.5",
        "下行硬路肩边 (-12.25m)" to "-12.25",
    )

    Scaffold(
        topBar = { AppBar("GPS 桩位测量与校准", project.name, onBack = { nav.back() }) },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // ---------- 卡片 1：单次桩位测量 ----------
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("单次桩位测量", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "点击按钮读取当前手机 GPS 坐标，结合 S36 平曲线实时换算当前方向、桩号与偏距。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        enabled = !locating,
                        onClick = { launchWithPerm("measure") { startMeasure() } },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.LocationOn, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("测一次当前桩位")
                    }

                    if (measResult != null && lastLoc != null) {
                        val loc = lastLoc!!
                        val metersStr = String.format(Locale.US, "%.1f", measResult.chainageMeters)
                        val kStr = Chainage.parse(metersStr)?.let { Chainage.format(it) } ?: metersStr
                        val fullLabel = "${measResult.direction} $kStr"
                        val offStr = if (measResult.offsetMeters >= 0.0) {
                            "右偏 ${fmtNum(abs(measResult.offsetMeters))} m（上行幅）"
                        } else {
                            "左偏 ${fmtNum(abs(measResult.offsetMeters))} m（下行幅）"
                        }
                        val src = if (loc.provider == LocationManager.GPS_PROVIDER) "卫星定位" else "网络定位"

                        HorizontalDivider()
                        Text(
                            fullLabel,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text("中线偏距：$offStr", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "定位精度：±${fmtNum(loc.accuracy.toDouble())} m · $src · ${fmtTime(lastMeasuredAt)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "WGS-84：${String.format(Locale.US, "%.6f", loc.latitude)}, ${String.format(Locale.US, "%.6f", loc.longitude)}\n" +
                                "上海2000：X=${String.format(Locale.US, "%.3f", measResult.shanghaiX)}, Y=${String.format(Locale.US, "%.3f", measResult.shanghaiY)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (measResult.outOfLine) {
                            Text(
                                "提示：当前距 S36 线路中线超过 50m，可能不在主线上。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(fullLabel))
                                Toast.makeText(ctx, "已复制：$fullLabel", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("复制桩号") }
                    }
                }
            }

            // ---------- 卡片 2：现场单点校准 ----------
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("现场单点校准", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            if (cal != null) {
                                "已校准：参考 ${cal.refChainage}（横距 ${cal.refOffset}m）\n" +
                                    "修正量 dN=${fmtNum(cal.dx)}m, dE=${fmtNum(cal.dy)}m\n" +
                                    "校准时间：${fmtTime(cal.calibratedAt)}"
                            } else {
                                "当前未校准（默认按上海2000公开原点参数计算）。建议在现场站在已知公里桩/百米桩旁点一次校准，可消除十几米的固定原点平移误差。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp),
                        )
                    }

                    OutlinedTextField(
                        value = refInput,
                        onValueChange = { refInput = it.trim() },
                        label = { Text("当前已知桩号（米或K+m）") },
                        placeholder = { Text("如 14000 或 K14+000") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        supportingText = {
                            if (parsed != null) {
                                Text("→ ${Chainage.format(parsed)}", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                            } else if (refInput.isNotBlank()) {
                                Text("格式不正确", color = MaterialTheme.colorScheme.error)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    OutlinedTextField(
                        value = offsetInput,
                        onValueChange = { offsetInput = it },
                        label = { Text("站立位置横距（米，上行/右为正，下行/左为负）") },
                        placeholder = { Text("如 12.25、5.5、0、-12.25") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                        isError = offsetInput.isNotBlank() && parsedOffset == null,
                        supportingText = {
                            when {
                                parsedOffset == null -> Text("请输入有效数字（如 12.25 或 -12.25）", color = MaterialTheme.colorScheme.error)
                                parsedOffset > 0.0 -> Text("→ 右偏（上行幅） ${fmtNum(parsedOffset)} m", color = MaterialTheme.colorScheme.primary)
                                parsedOffset < 0.0 -> Text("→ 左偏（下行幅） ${fmtNum(abs(parsedOffset))} m", color = MaterialTheme.colorScheme.primary)
                                else -> Text("→ 道路中线（0 m）", color = MaterialTheme.colorScheme.primary)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        laneOptions.forEach { (label, valStr) ->
                            FilterChip(
                                selected = parsedOffset != null && valStr.toDoubleOrNull() == parsedOffset,
                                onClick = { offsetInput = valStr },
                                label = { Text(label) },
                            )
                        }
                    }

                    Button(
                        enabled = parsed != null && parsedOffset != null && !locating,
                        onClick = { launchWithPerm("calibrate") { startCalibrate() } },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.LocationOn, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("获取当前 GPS 并校准")
                    }

                    if (cal != null) {
                        TextButton(
                            onClick = {
                                Repo.clearCalibration(projectId)
                                Toast.makeText(ctx, "已清除校准", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.align(Alignment.End),
                        ) { Text("清除校准", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }

    if (locating) {
        BusyDialog("正在获取 GPS 卫星定位…", onCancel = {
            cancelLocate?.invoke()
            cancelLocate = null
            locating = false
        })
    }
}

@Composable
fun SectionDialog(projectId: String, visaType: String, initial: Section?, onDismiss: () -> Unit) {
    var direction by remember { mutableStateOf(initial?.direction ?: "") }
    var start by remember { mutableStateOf(initial?.startKm ?: "") }
    var end by remember { mutableStateOf(initial?.endKm ?: "") }
    var remark by remember { mutableStateOf(initial?.remark ?: "") }
    val startOk = start.isBlank() || start.toDoubleOrNull() != null
    val endOk = end.isBlank() || end.toDoubleOrNull() != null
    val hasAny = direction.isNotBlank() || start.isNotBlank() || end.isNotBlank() || remark.isNotBlank()
    val valid = startOk && endOk && hasAny
    val previewTitle = Section(direction = direction, startKm = start, endKm = end, remark = remark).title

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新建段落" else "编辑段落") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("线路方向（可选）", style = MaterialTheme.typography.labelLarge)
                DirectionSelector(direction, allowEmpty = true) { direction = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = start,
                        onValueChange = { start = it.trim() },
                        label = { Text("起点 K（可选）") },
                        placeholder = { Text("14") },
                        isError = !startOk,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                    Text("  ~  ")
                    OutlinedTextField(
                        value = end,
                        onValueChange = { end = it.trim() },
                        label = { Text("终点 K（可选）") },
                        placeholder = { Text("16") },
                        isError = !endOk,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    "段落名称：$previewTitle",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                OutlinedTextField(
                    value = remark,
                    onValueChange = { remark = it },
                    label = { Text("备注（可选，如：铣刨加铺）") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                if (initial == null) {
                    Repo.addSection(
                        Section(
                            projectId = projectId,
                            visaType = visaType,
                            direction = direction,
                            startKm = start,
                            endKm = end,
                            remark = remark.trim(),
                        )
                    )
                } else {
                    Repo.updateSection(initial.copy(direction = direction, startKm = start, endKm = end, remark = remark.trim()))
                }
                onDismiss()
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

// ======================= 病害类型（支持自定义 + 多病害汇总导出 Word） =======================
@Composable
fun DiseasesScreen(nav: Nav, sectionId: String, visaType: String) {
    val section = Repo.section(sectionId)
    val project = section?.let { Repo.project(it.projectId) }
    if (section == null || project == null) {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dictDiseases = Repo.diseasesFor(visaType)
    val itemsList = Repo.diseasesForSection(sectionId, visaType)
    val totalInSection = Repo.countRecords(sectionId, visaType)
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    var sorting by remember { mutableStateOf(false) }
    var showMultiExport by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var exportResult by remember { mutableStateOf<ExportResult?>(null) }

    Scaffold(
        topBar = {
            AppBar(
                "病害/子类型",
                "${section.title} · $visaType",
                onBack = { nav.back() },
                actions = {
                    TextButton(
                        onClick = { sorting = true },
                        enabled = dictDiseases.size > 1,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = Color.White,
                            disabledContentColor = Color.White.copy(alpha = 0.5f),
                        ),
                    ) { Text("排序") }
                    TextButton(
                        onClick = { showMultiExport = true },
                        enabled = totalInSection > 0 && !exporting,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = Color.White,
                            disabledContentColor = Color.White.copy(alpha = 0.5f),
                        ),
                    ) { Text("汇总Word") }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { adding = true },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("新建类型") },
            )
        },
    ) { pad ->
        if (itemsList.isEmpty()) {
            Column(Modifier.padding(pad)) { EmptyHint("暂无病害/子类型\n点击右下角「新建类型」添加") }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(pad),
                contentPadding = listPadding,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(itemsList, key = { it }) { d ->
                    ItemCard(
                        title = d,
                        subtitle = "${Repo.quantityLabel(d)}（${Repo.unitOf(d)}）",
                        badge = "${Repo.countRecords(sectionId, visaType, d)} 条",
                        onClick = { nav.go(Screen.Records(sectionId, visaType, d)) },
                        onEdit = { editing = d },
                        onDelete = if (d in dictDiseases) {
                            { deleting = d }
                        } else null,
                    )
                }
            }
        }
    }

    if (adding) {
        DiseaseTypeDialog(
            initialName = null,
            initialLabel = "工程量",
            initialUnit = "㎡",
            onConfirm = { name, label, unit -> Repo.addDiseaseType(visaType, name, label, unit) },
            onDismiss = { adding = false },
        )
    }
    editing?.let { old ->
        DiseaseTypeDialog(
            initialName = old,
            initialLabel = Repo.quantityLabel(old),
            initialUnit = Repo.unitOf(old),
            onConfirm = { newName, label, unit -> Repo.updateDiseaseType(visaType, old, newName, label, unit) },
            onDismiss = { editing = null },
        )
    }
    deleting?.let { d ->
        ConfirmDialog(
            title = "移除类型",
            text = "确定将「$d」从列表中移除？（已录入的历史记录不会丢失）",
            confirmText = "移除",
            onConfirm = { Repo.deleteDiseaseType(visaType, d) },
            onDismiss = { deleting = null },
        )
    }

    if (sorting) {
        ReorderDialog(
            title = "病害类型排序",
            items = dictDiseases,
            onMove = { f, t -> Repo.moveDiseaseType(visaType, f, t) },
            onDismiss = { sorting = false },
        )
    }

    if (showMultiExport) {
        MultiDiseaseExportDialog(
            sectionId = sectionId,
            visaType = visaType,
            diseases = itemsList,
            onExport = { groups ->
                showMultiExport = false
                scope.launch {
                    exporting = true
                    try {
                        exportResult = withContext(Dispatchers.IO) {
                            groups.forEach { (_, recs) ->
                                recs.forEach { r ->
                                    Repo.activePhotos(r).forEach { SyncManager.ensurePhotoFile(it) }
                                }
                            }
                            DocxExporter.exportMulti(ctx, project, section, visaType, groups)
                        }
                    } catch (e: Exception) {
                        Toast.makeText(ctx, "生成失败：${e.message}", Toast.LENGTH_LONG).show()
                    } finally {
                        exporting = false
                    }
                }
            },
            onDismiss = { showMultiExport = false },
        )
    }
    if (exporting) BusyDialog("正在同步照片并生成 Word…")
    exportResult?.let { ExportResultDialog(it) { exportResult = null } }
}

@Composable
private fun DiseaseTypeDialog(
    initialName: String?,
    initialLabel: String,
    initialUnit: String,
    onConfirm: (name: String, label: String, unit: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(initialName ?: "") }
    var label by remember { mutableStateOf(initialLabel) }
    var unit by remember { mutableStateOf(initialUnit) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialName == null) "新建类型" else "编辑类型") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("类型名称（必填）") },
                    placeholder = { Text("如 伸缩缝修补 / 桥面铺装") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("工程量名称") },
                    placeholder = { Text("如 面积 / 长度 / 工程量") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = unit,
                    onValueChange = { unit = it },
                    label = { Text("计量单位") },
                    placeholder = { Text("如 ㎡ / m / m³") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Dict.commonUnits.forEach { u ->
                        FilterChip(
                            selected = unit.trim() == u,
                            onClick = { unit = u },
                            label = { Text(u) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = {
                    onConfirm(name.trim(), label.trim().ifEmpty { "工程量" }, unit.trim().ifEmpty { "㎡" })
                    onDismiss()
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun MultiDiseaseExportDialog(
    sectionId: String,
    visaType: String,
    diseases: List<String>,
    onExport: (List<Pair<String, List<Record>>>) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val groupsMap = remember(sectionId, visaType, diseases) {
        diseases.associateWith { d ->
            Repo.recordsOf(sectionId, visaType, d).filter { Chainage.parse(it.chainage) != null || Repo.activePhotos(it).isNotEmpty() }
        }
    }
    val checked = remember(sectionId, visaType, diseases) {
        mutableStateMapOf<String, Boolean>().apply {
            diseases.forEach { d -> put(d, (groupsMap[d]?.size ?: 0) > 0) }
        }
    }
    val selectedGroups = diseases.mapNotNull { d ->
        val list = groupsMap[d].orEmpty()
        if (checked[d] == true && list.isNotEmpty()) d to list else null
    }
    val selectedCount = selectedGroups.sumOf { it.second.size }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("勾选要汇总的类型") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("已选 ${selectedGroups.size} 类，共 $selectedCount 条", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        diseases.forEach { d -> checked[d] = (groupsMap[d]?.size ?: 0) > 0 }
                    }) { Text("全选有记录") }
                }
                Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                    diseases.forEach { d ->
                        val n = groupsMap[d]?.size ?: 0
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(enabled = n > 0) { checked[d] = !(checked[d] ?: false) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked[d] == true,
                                enabled = n > 0,
                                onCheckedChange = { checked[d] = it },
                            )
                            Text(
                                d,
                                modifier = Modifier.weight(1f),
                                color = if (n > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                "$n 条",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (n > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = selectedCount > 0,
                onClick = {
                    if (selectedGroups.isEmpty()) {
                        Toast.makeText(ctx, "请至少勾选一类有记录的类型", Toast.LENGTH_SHORT).show()
                    } else {
                        onExport(selectedGroups)
                    }
                },
            ) { Text("生成Word") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

// ======================= 团队云同步设置与登录 =======================
@Composable
fun SyncSettingsScreen(nav: Nav) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val acc = SyncManager.account

    var serverUrl by remember(acc.serverUrl) {
        mutableStateOf(acc.serverUrl.ifBlank { "https://srbg.lnstin.com:8443" })
    }
    var userName by remember(acc.userName) { mutableStateOf(acc.userName) }
    var passcode by remember { mutableStateOf("") }
    var busyMsg by remember { mutableStateOf<String?>(null) }
    var confirmUploadAll by remember { mutableStateOf(false) }

    Scaffold(
        topBar = { AppBar("团队云同步", if (acc.isLoggedIn) acc.userName else "未登录", onBack = { nav.back() }) },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (!acc.isLoggedIn) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("登录团队服务器", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "登录后支持离线记录、联网自动实时上传，以及多人协作实时查看、电脑网页端汇总导出 Word。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = serverUrl,
                            onValueChange = { serverUrl = it },
                            label = { Text("服务器地址") },
                            placeholder = { Text("https://your-server:8443") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = userName,
                            onValueChange = { userName = it },
                            label = { Text("您的姓名") },
                            placeholder = { Text("请输入姓名（记录将显示归属人）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = passcode,
                            onValueChange = { passcode = it },
                            label = { Text("口令") },
                            placeholder = { Text("请输入团队口令或管理员口令") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            enabled = serverUrl.isNotBlank() && passcode.isNotBlank() && busyMsg == null,
                            onClick = {
                                scope.launch {
                                    busyMsg = "正在登录并同步数据…"
                                    val res = SyncManager.login(serverUrl, userName, passcode)
                                    busyMsg = null
                                    res.onSuccess {
                                        passcode = ""
                                        Toast.makeText(ctx, "登录成功：${it.userName}", Toast.LENGTH_SHORT).show()
                                    }.onFailure { err ->
                                        Toast.makeText(ctx, err.message ?: "登录失败", Toast.LENGTH_LONG).show()
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("登录并开启实时同步")
                        }
                    }
                }
            } else {
                val pending = SyncManager.pendingCount(Repo.data)
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("当前同步状态", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("服务器：${acc.serverUrl}", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "当前成员：${acc.userName}（${if (acc.isAdmin) "管理员" else "普通成员"}）",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            "实时通道：${if (SyncManager.wsConnected) "已连接（有变更秒级自动同步）" else "等待重连"}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (SyncManager.wsConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "待上传项：$pending 项",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (pending > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                        SyncManager.lastError?.let { err ->
                            Text("最近提示：$err", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }

                Button(
                    enabled = busyMsg == null && !SyncManager.syncing,
                    onClick = {
                        scope.launch {
                            busyMsg = "正在同步…"
                            SyncManager.syncNow()
                            busyMsg = null
                            if (SyncManager.lastError == null) {
                                Toast.makeText(ctx, "同步完成", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(ctx, SyncManager.lastError, Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("立即同步") }

                OutlinedButton(
                    enabled = busyMsg == null && !SyncManager.syncing,
                    onClick = { confirmUploadAll = true },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("将本地已有数据全部上传到云端") }

                TextButton(
                    onClick = {
                        SyncManager.logout()
                        Toast.makeText(ctx, "已退出登录，切换为单机模式", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.align(Alignment.End),
                ) { Text("退出登录（切换为单机模式）", color = MaterialTheme.colorScheme.error) }
            }
        }
    }

    busyMsg?.let { BusyDialog(it) }

    if (confirmUploadAll) {
        ConfirmDialog(
            title = "上传本地数据",
            text = "将把当前手机上所有未同步的项目、段落、记录与照片上传到服务器，确认继续？",
            confirmText = "立即上传",
            onConfirm = {
                scope.launch {
                    busyMsg = "正在上传本地数据与照片…"
                    SyncManager.uploadAllLocalData()
                    busyMsg = null
                    Toast.makeText(ctx, SyncManager.lastError ?: "本地数据已全部上传", Toast.LENGTH_LONG).show()
                }
            },
            onDismiss = { confirmUploadAll = false },
        )
    }
}
