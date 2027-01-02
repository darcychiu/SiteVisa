@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.lnstin.sitevisa.ui

import android.Manifest
import android.location.Location
import android.location.LocationManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.lnstin.sitevisa.data.CurveElement
import com.lnstin.sitevisa.data.Dict
import com.lnstin.sitevisa.data.Photo
import com.lnstin.sitevisa.data.ProcessRecord
import com.lnstin.sitevisa.data.Project
import com.lnstin.sitevisa.data.ProjectAlignment
import com.lnstin.sitevisa.data.Record
import com.lnstin.sitevisa.data.Repo
import com.lnstin.sitevisa.data.Section
import com.lnstin.sitevisa.export.DocxExporter
import com.lnstin.sitevisa.export.ExportResult
import com.lnstin.sitevisa.sync.StorageStats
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
import java.util.Calendar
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
                "筑迹 · 项目管理",
                "点击项目进入工作台 · v$currentVer",
                onBack = if (nav.canGoBack) ({ nav.back() }) else null,
                actions = {
                    TextButton(
                        onClick = { nav.go(Screen.TemplateLibrary()) },
                        colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF1E293B)),
                    ) { Text("模板库") }
                    TextButton(
                        onClick = { nav.go(Screen.SyncSettings) },
                        colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF1565C0)),
                    ) {
                        Icon(Icons.Filled.Person, contentDescription = null)
                        Spacer(Modifier.width(2.dp))
                        Text(if (SyncManager.isLoggedIn) "云同步" else "登录")
                    }
                    TextButton(
                        onClick = { manualCheckUpdate() },
                        enabled = !checkingUpdate,
                        colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF1E293B)),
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
                        val procCnt = Repo.processRecords(p.id).size
                        ItemCard(
                            title = p.name,
                            subtitle = "段落/部位 ${Repo.sectionsOf(p.id).size} 个 · 签证 ${Repo.countRecordsInProject(p.id)} 条 · 工序 $procCnt 条",
                            onClick = { nav.openWorkspace(p.id) },
                            onEdit = { editing = p },
                            onDelete = if (SyncManager.canDelete(p.createdBy)) { { deleting = p } } else null,
                        )
                    }
                }
            }
        }
    }

    if (adding) {
        TextInputDialog(
            "新建工程项目",
            "项目名称",
            "",
            onConfirm = { name ->
                val p = Repo.addProject(name, typesConfigured = true)
                nav.go(Screen.ProjectTypePicker(p.id, initialTab = 0, isNewProject = true))
            },
            onDismiss = { adding = false },
        )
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

// ======================= 项目工作台（三 Tab：现场签证 | 工序留痕 | 今日/最近） =======================
private data class RecentEntry(
    val id: String,
    val isProcess: Boolean,
    val tag: String,
    val location: String,
    val detail: String,
    val createdBy: String,
    val updatedAt: Long,
    val pendingSync: Boolean,
    val photos: List<Photo>,
)

@Composable
fun ProjectWorkspaceScreen(nav: Nav, projectId: String, initialTab: Int = 0) {
    val project = Repo.project(projectId)
    if (project == null) {
        LaunchedEffect(projectId) {
            val fallback = Repo.defaultOpenProjectId()
            if (fallback != null && fallback != projectId) nav.openWorkspace(fallback)
            else nav.resetToProjects()
        }
        return
    }
    LaunchedEffect(projectId) { Repo.setLastProjectId(projectId) }

    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentVer = remember { AppUpdater.currentVersion(ctx) }

    var tab by remember(projectId) { mutableIntStateOf(initialTab.coerceIn(0, 2)) }
    var showProjectSwitcher by remember { mutableStateOf(false) }
    var showQuickCapture by remember { mutableStateOf(false) }
    var addingProject by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var checkingUpdate by remember { mutableStateOf(false) }
    var availableRelease by remember { mutableStateOf<ReleaseInfo?>(null) }

    var showProcExport by remember { mutableStateOf(false) }
    var exportingProc by remember { mutableStateOf(false) }
    var procExportResult by remember { mutableStateOf<ExportResult?>(null) }

    var recentRange by remember { mutableStateOf("今日") }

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
                if (found != null) availableRelease = found
                else Toast.makeText(ctx, "当前已是最新版本 (v$currentVer)", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(ctx, "检查更新失败：${e.message ?: "请检查网络"}", Toast.LENGTH_LONG).show()
            } finally {
                checkingUpdate = false
            }
        }
    }

    val visaItems = Repo.visaTypesForProject(projectId)
    val procItems = Repo.processesForProject(projectId)
    val allProcRecs = Repo.processRecords(projectId)

    Scaffold(
        topBar = {
            AppBar(
                project.name,
                "筑迹 v$currentVer · ${if (SyncManager.isLoggedIn) SyncManager.account.userName else "单机模式"}",
                actions = {
                    TextButton(
                        onClick = { showProjectSwitcher = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF1565C0)),
                    ) { Text("切换项目") }
                    TextButton(
                        onClick = { nav.go(Screen.GpsTools(projectId)) },
                        colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF1E293B)),
                    ) {
                        Icon(Icons.Filled.LocationOn, contentDescription = null)
                        Spacer(Modifier.width(2.dp))
                        Text("GPS")
                    }
                    Box {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "更多", tint = Color(0xFF1E293B))
                        }
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("选取本项目类型（病害/工序）") },
                                onClick = {
                                    showMenu = false
                                    nav.go(Screen.ProjectTypePicker(projectId, tab.coerceIn(0, 1)))
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("全局模板库管理") },
                                onClick = {
                                    showMenu = false
                                    nav.go(Screen.TemplateLibrary(tab.coerceIn(0, 1)))
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(if (SyncManager.isLoggedIn) "团队云同步（已登录）" else "登录团队云同步") },
                                onClick = {
                                    showMenu = false
                                    nav.go(Screen.SyncSettings)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("项目管理（新建/改名/删除）") },
                                onClick = {
                                    showMenu = false
                                    nav.go(Screen.Projects)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("检查应用更新") },
                                onClick = {
                                    showMenu = false
                                    manualCheckUpdate()
                                },
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            Box(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(26.dp),
                    color = Color.White,
                    shadowElevation = 6.dp,
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        val navItemColor: (Boolean) -> Color = { active ->
                            if (active) Color(0xFF1565C0) else Color(0xFF64748B)
                        }
                        @Composable
                        fun DockTab(label: String, active: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(if (active) Color(0xFFE8F0FE) else Color.Transparent)
                                    .clickable(onClick = onClick)
                                    .padding(vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Icon(icon, contentDescription = label, tint = navItemColor(active), modifier = Modifier.size(20.dp))
                                Text(
                                    label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = navItemColor(active),
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                )
                            }
                        }

                        DockTab("签证", tab == 0, Icons.Filled.Edit) { tab = 0 }
                        DockTab("工序", tab == 1, Icons.Filled.Build) { tab = 1 }
                        Box(
                            Modifier
                                .padding(horizontal = 6.dp)
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF1E293B))
                                .clickable { showQuickCapture = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = "速拍", tint = Color.White, modifier = Modifier.size(26.dp))
                        }
                        DockTab("动态", tab == 2, Icons.Filled.DateRange) { tab = 2 }
                        DockTab("同步", false, Icons.Filled.Refresh) { nav.go(Screen.SyncSettings) }
                    }
                }
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            Surface(
                onClick = { nav.go(Screen.SyncSettings) },
                color = if (SyncManager.isLoggedIn) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            SyncManager.statusSummary(Repo.data),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                        )
                        SyncManager.lastError?.let { err ->
                            Text("同步提示：$err", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Text("设置 >", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }

            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("现场签证") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("工序留痕") })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("今日 / 最近") })
            }

            when (tab) {
                0 -> {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (project.typesConfigured) "本项目已选 ${visaItems.size} 类签证"
                                else "展示默认签证类型（可按需精简）",
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedButton(onClick = { nav.go(Screen.ProjectTypePicker(projectId, 0)) }) {
                                Text("选取病害类型")
                            }
                        }
                        if (visaItems.isEmpty()) {
                            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text("本项目暂未选取签证与病害类型", style = MaterialTheme.typography.titleMedium)
                                    Text("从模板库勾选本项目涉及的病害类型后，界面只展示所选项", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Button(onClick = { nav.go(Screen.ProjectTypePicker(projectId, 0)) }) {
                                        Text("从模板库选取病害类型")
                                    }
                                }
                            }
                        } else {
                            LazyColumn(
                                Modifier.fillMaxSize(),
                                contentPadding = listPadding,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(visaItems, key = { it }) { v ->
                                    val disCount = Repo.diseasesForProject(projectId, v).size
                                    ItemCard(
                                        title = v,
                                        subtitle = "段落/部位 ${Repo.sectionsOf(projectId, v).size} 个 · 启用病害 $disCount 项",
                                        badge = "${Repo.countRecordsInProject(projectId, v)} 条",
                                        onClick = { nav.go(Screen.Sections(projectId, v)) },
                                    )
                                }
                            }
                        }
                    }
                }

                1 -> {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (project.typesConfigured) "本项目已选 ${procItems.size} 项工序"
                                else "展示默认工序（可按需精简）",
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (allProcRecs.isNotEmpty()) {
                                OutlinedButton(onClick = { showProcExport = true }) { Text("导出Word") }
                            }
                            OutlinedButton(onClick = { nav.go(Screen.ProjectTypePicker(projectId, 1)) }) {
                                Text("选取工序")
                            }
                        }
                        if (procItems.isEmpty()) {
                            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text("本项目暂未选取施工工序", style = MaterialTheme.typography.titleMedium)
                                    Text("从工序工艺模板库勾选本项目需要的工序，避免无关工序干扰", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Button(onClick = { nav.go(Screen.ProjectTypePicker(projectId, 1)) }) {
                                        Text("从模板库选取工序工艺")
                                    }
                                }
                            }
                        } else {
                            LazyColumn(
                                Modifier.fillMaxSize(),
                                contentPadding = listPadding,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(procItems, key = { it }) { p ->
                                    val recs = allProcRecs.filter { it.processName == p }
                                    val phCount = recs.sumOf { r -> r.photos.count { it.deletedAt == null } }
                                    ItemCard(
                                        title = p,
                                        subtitle = if (recs.isEmpty()) "点击录入起止桩号与工序照片" else "照片 $phCount 张",
                                        badge = "${recs.size} 条",
                                        onClick = { nav.go(Screen.ProcessRecords(projectId, p)) },
                                    )
                                }
                            }
                        }
                    }
                }

                2 -> {
                    val startOfToday = remember {
                        Calendar.getInstance().apply {
                            set(Calendar.HOUR_OF_DAY, 0)
                            set(Calendar.MINUTE, 0)
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }.timeInMillis
                    }
                    val cutoff = when (recentRange) {
                        "今日" -> startOfToday
                        "近7天" -> startOfToday - 6L * 86_400_000L
                        else -> 0L
                    }
                    val secById = Repo.data.sections
                        .filter { it.deletedAt == null && it.projectId == projectId }
                        .associateBy { it.id }
                    val visaEntries = Repo.data.records
                        .filter { it.deletedAt == null && secById.containsKey(it.sectionId) && it.updatedAt >= cutoff }
                        .map { r ->
                            val phs = Repo.activePhotos(r)
                            val secTitle = secById[r.sectionId]?.title.orEmpty()
                            val qty = if (r.quantity.isNotBlank()) "${Repo.quantityLabel(r.diseaseType)} ${r.quantity}${Repo.unitOf(r.diseaseType)}" else ""
                            RecentEntry(
                                id = r.id,
                                isProcess = false,
                                tag = "签证 · ${r.diseaseType.ifBlank { r.visaType }}",
                                location = listOf(secTitle, "${r.direction} ${Chainage.display(r.chainage)}").filter { it.isNotBlank() }.joinToString(" · "),
                                detail = listOf(qty, r.method, r.remark).filter { it.isNotBlank() }.joinToString(" · "),
                                createdBy = r.createdBy,
                                updatedAt = r.updatedAt,
                                pendingSync = SyncManager.isLoggedIn && (r.dirty || phs.any { !it.uploaded }),
                                photos = phs,
                            )
                        }
                    val procEntries = allProcRecs
                        .filter { it.updatedAt >= cutoff }
                        .map { pr ->
                            val phs = pr.photos.filter { it.deletedAt == null }.sortedBy { it.takenAt }
                            val s = pr.startChainage.trim()
                            val e = pr.endChainage.trim()
                            val fs = if (s.isNotEmpty()) Chainage.display(s) else ""
                            val fe = if (e.isNotEmpty()) Chainage.display(e) else ""
                            val loc = when {
                                fs.isNotEmpty() && fe.isNotEmpty() && fs != fe -> "$fs ~ $fe"
                                fs.isNotEmpty() -> fs
                                fe.isNotEmpty() -> fe
                                else -> "未填桩号"
                            }
                            RecentEntry(
                                id = pr.id,
                                isProcess = true,
                                tag = "工序 · ${pr.processName}",
                                location = "${pr.direction} $loc",
                                detail = listOf("施工日期 ${pr.workDate}", pr.remark).filter { it.isNotBlank() }.joinToString(" · "),
                                createdBy = pr.createdBy,
                                updatedAt = pr.updatedAt,
                                pendingSync = SyncManager.isLoggedIn && (pr.dirty || phs.any { !it.uploaded }),
                                photos = phs,
                            )
                        }
                    val combined = (visaEntries + procEntries).sortedByDescending { it.updatedAt }
                    val pendingCnt = combined.count { it.pendingSync }

                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            listOf("今日", "近7天", "全部").forEach { r ->
                                FilterChip(
                                    selected = recentRange == r,
                                    onClick = { recentRange = r },
                                    label = { Text(r) },
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            Text(
                                "共 ${combined.size} 条" + (if (pendingCnt > 0) " · 待传 $pendingCnt" else ""),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (combined.isEmpty()) {
                            Box(Modifier.fillMaxSize()) {
                                EmptyHint("${recentRange}暂无现场签证或工序照片记录")
                            }
                        } else {
                            LazyColumn(
                                Modifier.fillMaxSize(),
                                contentPadding = listPadding,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(combined, key = { "${it.isProcess}_${it.id}" }) { item ->
                                    Card(
                                        onClick = {
                                            if (item.isProcess) nav.go(Screen.EditProcessRecord(item.id))
                                            else nav.go(Screen.EditRecord(item.id))
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Surface(
                                                    color = if (item.isProcess) Color(0xFFE0F2F1) else MaterialTheme.colorScheme.primaryContainer,
                                                    shape = RoundedCornerShape(6.dp),
                                                ) {
                                                    Text(
                                                        item.tag,
                                                        Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                                        style = MaterialTheme.typography.labelMedium,
                                                        fontWeight = FontWeight.Bold,
                                                    )
                                                }
                                                Spacer(Modifier.weight(1f))
                                                if (item.pendingSync) {
                                                    Text("待上传", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                                                }
                                                Text(fmtTime(item.updatedAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            Text(item.location, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                            if (item.detail.isNotBlank()) {
                                                Text(item.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            Text(
                                                listOf(
                                                    if (item.createdBy.isNotBlank()) "${item.createdBy} 记录" else "",
                                                    "照片 ${item.photos.size} 张",
                                                ).filter { it.isNotBlank() }.joinToString(" · "),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            if (item.photos.isNotEmpty()) {
                                                Row(
                                                    Modifier.horizontalScroll(rememberScrollState()),
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    item.photos.forEach { ph ->
                                                        val thumb = Repo.thumbFile(ph)
                                                        val model: Any = if (thumb.exists()) thumb else Repo.photoFile(ph)
                                                        Box(
                                                            Modifier.size(56.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFFE5E7EB)),
                                                            contentAlignment = Alignment.BottomCenter,
                                                        ) {
                                                            AsyncImage(model = model, contentDescription = ph.type, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                                            Text(
                                                                ph.type,
                                                                Modifier.fillMaxWidth().background(Color(0x99000000)).padding(vertical = 1.dp),
                                                                color = Color.White,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                maxLines = 1,
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showQuickCapture) {
        AlertDialog(
            onDismissRequest = { showQuickCapture = false },
            title = { Text("快速采集") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "选择要录入的现场记录类型：",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = {
                            showQuickCapture = false
                            val firstVisa = visaItems.firstOrNull()
                            if (firstVisa != null) nav.go(Screen.Sections(projectId, firstVisa))
                            else nav.go(Screen.ProjectTypePicker(projectId, 0))
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("拍现场签证 / 病害记录") }
                    OutlinedButton(
                        onClick = {
                            showQuickCapture = false
                            val firstProc = procItems.firstOrNull()
                            if (firstProc != null) nav.go(Screen.ProcessRecords(projectId, firstProc))
                            else nav.go(Screen.ProjectTypePicker(projectId, 1))
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("拍施工工序留痕照片") }
                }
            },
            confirmButton = {
                TextButton(onClick = { showQuickCapture = false }) { Text("取消") }
            },
        )
    }

    if (showProjectSwitcher) {
        val projects = Repo.activeProjects()
        AlertDialog(
            onDismissRequest = { showProjectSwitcher = false },
            title = { Text("切换工程项目") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    projects.forEach { p ->
                        val active = p.id == projectId
                        Surface(
                            onClick = {
                                showProjectSwitcher = false
                                if (!active) nav.openWorkspace(p.id)
                            },
                            color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                p.name + (if (active) "（当前）" else ""),
                                Modifier.padding(12.dp),
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    showProjectSwitcher = false
                    addingProject = true
                }) { Text("+ 新建项目") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        showProjectSwitcher = false
                        nav.go(Screen.Projects)
                    }) { Text("项目管理") }
                    TextButton(onClick = { showProjectSwitcher = false }) { Text("关闭") }
                }
            },
        )
    }

    if (addingProject) {
        TextInputDialog(
            title = "新建工程项目",
            label = "项目名称",
            initial = "",
            onConfirm = { name ->
                val p = Repo.addProject(name, typesConfigured = true)
                nav.go(Screen.ProjectTypePicker(p.id, initialTab = 0, isNewProject = true))
            },
            onDismiss = { addingProject = false },
        )
    }

    if (showProcExport) {
        val present = procItems.filter { p -> allProcRecs.any { it.processName == p } }
        val checked = remember(present) {
            mutableStateMapOf<String, Boolean>().apply { present.forEach { put(it, true) } }
        }
        var hideEmptyCols by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!exportingProc) showProcExport = false },
            title = { Text("勾选要导出的工序") },
            text = {
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    present.forEach { p ->
                        val cnt = allProcRecs.count { it.processName == p }
                        Row(
                            Modifier.fillMaxWidth().clickable { checked[p] = !(checked[p] ?: false) }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = checked[p] ?: false, onCheckedChange = { checked[p] = it })
                            Text(p, Modifier.weight(1f))
                            Text("$cnt 条", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 6.dp))
                    Row(
                        Modifier.fillMaxWidth().clickable { hideEmptyCols = !hideEmptyCols }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = hideEmptyCols, onCheckedChange = { hideEmptyCols = it })
                        Text("仅导出已有照片列（隐藏空白列）", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !exportingProc && present.any { checked[it] == true },
                    onClick = {
                        val groups = present.filter { checked[it] == true }.map { p ->
                            p to Repo.processRecords(projectId, p)
                        }
                        exportingProc = true
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    groups.forEach { (_, recs) ->
                                        recs.forEach { r ->
                                            r.photos.filter { it.deletedAt == null }.forEach { SyncManager.ensurePhotoFile(it) }
                                        }
                                    }
                                    DocxExporter.exportProcessMulti(ctx, project, groups, hideEmptyCols)
                                }
                            }.onSuccess { res ->
                                exportingProc = false
                                showProcExport = false
                                procExportResult = res
                            }.onFailure { e ->
                                exportingProc = false
                                Toast.makeText(ctx, "导出失败：${e.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                ) { Text(if (exportingProc) "同步照片并生成…" else "生成 Word") }
            },
            dismissButton = {
                TextButton(enabled = !exportingProc, onClick = { showProcExport = false }) { Text("取消") }
            },
        )
    }

    procExportResult?.let { ExportResultDialog(it) { procExportResult = null } }
    if (checkingUpdate) BusyDialog("正在检查新版本…")
    availableRelease?.let { rel -> UpdateDialog(currentVer, rel) { availableRelease = null } }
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
                "选择段落 / 部位",
                "$visaType · ${project.name}",
                onBack = { nav.back() },
                actions = {
                    TextButton(
                        onClick = { nav.go(Screen.GpsTools(projectId)) },
                        colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF1565C0)),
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
                text = { Text("新建段落/部位") },
            )
        },
    ) { pad ->
        if (sections.isEmpty()) {
            Column(Modifier.padding(pad)) { EmptyHint("暂无段落或施工部位\n点击右下角新建（如：1#大桥左幅、收费广场 或 上行 K14~K16）") }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(pad),
                contentPadding = listPadding,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(sections, key = { it.id }) { s ->
                    val subParts = buildList {
                        add("记录 ${Repo.countRecords(s.id, visaType)} 条")
                        if (s.remark.isNotBlank() && s.remark.trim() != s.title) add(s.remark)
                    }
                    ItemCard(
                        title = s.title,
                        subtitle = subParts.joinToString(" · "),
                        onClick = { nav.go(Screen.SectionRecords(s.id, visaType)) },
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
    val customAlign = Repo.alignmentOf(projectId)
    val engine = S36Alignment.engineFor(projectId)

    var lastLoc by remember { mutableStateOf<Location?>(null) }
    var lastMeasuredAt by remember { mutableLongStateOf(0L) }
    var refInput by remember { mutableStateOf("") }
    var offsetInput by remember { mutableStateOf("5.5") }
    var pendingAction by remember { mutableStateOf<String?>(null) }
    var locating by remember { mutableStateOf(false) }
    var cancelLocate by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showAlignEditor by remember { mutableStateOf(false) }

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
                val eng = S36Alignment.engineFor(projectId)
                if (eng == null) {
                    Toast.makeText(ctx, "请先为本项目配置平面曲线要素", Toast.LENGTH_LONG).show()
                    return@requestOnce
                }
                val newCal = eng.computeCalibration(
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
    val measResult = remember(lastLoc, cal, engine) {
        if (lastLoc != null && engine != null) engine.project(lastLoc!!.latitude, lastLoc!!.longitude, cal) else null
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
            // ---------- 卡片 0：本项目平面曲线要素 ----------
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("本项目平面曲线要素", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    val alignSummary = when {
                        customAlign != null && customAlign.elements.isNotEmpty() -> {
                            val eng = engine
                            val range = if (eng != null) "K%.0f~K%.0f".format(eng.minChainage / 1000.0, eng.maxChainage / 1000.0) else ""
                            "已自定义：${customAlign.name.ifBlank { "项目曲线" }}（${customAlign.elements.size} 个线元 $range）"
                        }
                        engine != null -> "当前使用内置预设：S36 亭枫高速（28 个线元，上海 2000 坐标系）"
                        else -> "未配置平面曲线要素（非 S36 项目请导入或自定义线元后使用 GPS 算桩号）"
                    }
                    Text(alignSummary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { showAlignEditor = true }) { Text("编辑线元") }
                        OutlinedButton(onClick = {
                            Repo.saveAlignment(projectId, S36Alignment.preset())
                            Toast.makeText(ctx, "已导入 S36 平曲线预设", Toast.LENGTH_SHORT).show()
                        }) { Text("导入 S36 预设") }
                        if (customAlign != null) {
                            TextButton(onClick = {
                                Repo.clearAlignment(projectId)
                                Toast.makeText(ctx, "已清除本项目自定义曲线", Toast.LENGTH_SHORT).show()
                            }) { Text("清除", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }

            // ---------- 卡片 1：单次桩位测量 ----------
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("单次桩位测量", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "点击按钮读取当前手机 GPS 坐标，结合本项目平曲线实时换算当前方向、桩号与偏距。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        enabled = !locating && engine != null,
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

    if (showAlignEditor) {
        AlignmentEditDialog(
            initial = customAlign ?: S36Alignment.preset().copy(name = "${project.name}曲线"),
            onSave = {
                Repo.saveAlignment(projectId, it)
                Toast.makeText(ctx, "已保存本项目平面曲线要素（${it.elements.size} 个线元）", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showAlignEditor = false },
        )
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
        title = { Text(if (initial == null) "新建段落 / 部位" else "编辑段落 / 部位") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = remark,
                    onValueChange = { remark = it },
                    label = { Text("部位名称 / 备注（如：1#大桥左幅、收费广场）") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("线路方向（公路工程可选）", style = MaterialTheme.typography.labelLarge)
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
                    "显示名称：$previewTitle",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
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
                            contentColor = Color(0xFF1E293B),
                            disabledContentColor = Color(0xFF1E293B).copy(alpha = 0.4f),
                        ),
                    ) { Text("排序") }
                    TextButton(
                        onClick = { showMultiExport = true },
                        enabled = totalInSection > 0 && !exporting,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = Color(0xFF1565C0),
                            disabledContentColor = Color(0xFF1565C0).copy(alpha = 0.4f),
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
                        onClick = { nav.go(Screen.SectionRecords(sectionId, visaType, d)) },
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
internal fun MultiDiseaseExportDialog(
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
    var storage by remember { mutableStateOf<StorageStats?>(null) }
    var storageLoading by remember { mutableStateOf(false) }

    fun loadStorage() {
        if (!acc.isLoggedIn) return
        scope.launch {
            storageLoading = true
            val res = SyncManager.fetchStorageStats()
            storageLoading = false
            res.onSuccess { storage = it }
        }
    }

    LaunchedEffect(acc.isLoggedIn, acc.serverUrl) {
        if (acc.isLoggedIn) loadStorage()
    }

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

                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("服务器硬盘空间", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            TextButton(enabled = !storageLoading, onClick = { loadStorage() }) {
                                Text(if (storageLoading) "查询中…" else "刷新")
                            }
                        }
                        val st = storage
                        if (st == null) {
                            Text(
                                if (storageLoading) "正在获取服务器空间信息…" else "点击刷新查看应用占用与可用空间",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            val usedPct = if (st.diskTotalBytes > 0L) (st.diskUsedBytes.toFloat() / st.diskTotalBytes.toFloat()).coerceIn(0f, 1f) else 0f
                            Text(
                                "应用占用：${fmtBytes(st.appUsedBytes)}（原图 ${st.photoCount} 张 / ${fmtBytes(st.photoBytes)} · 缩略图 ${fmtBytes(st.thumbBytes)} · 数据库 ${fmtBytes(st.dbBytes)}）",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                "服务器可用：${fmtBytes(st.diskFreeBytes)} / 总共 ${fmtBytes(st.diskTotalBytes)}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            LinearProgressIndicator(progress = { usedPct }, modifier = Modifier.fillMaxWidth())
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

private fun fmtBytes(bytes: Long): String {
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
        bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
        bytes >= kb -> String.format(Locale.US, "%.1f KB", bytes / kb)
        else -> "$bytes B"
    }
}

@Composable
private fun AlignmentEditDialog(
    initial: ProjectAlignment,
    onSave: (ProjectAlignment) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(initial.name) }
    var centralMeridian by remember { mutableStateOf(initial.centralMeridianDeg.toString()) }
    var originLat by remember { mutableStateOf(initial.originLatDeg.toString()) }
    var originLon by remember { mutableStateOf(initial.originLonDeg.toString()) }
    var scaleFactor by remember { mutableStateOf(initial.scaleFactor.toString()) }
    var anchor1 by remember { mutableStateOf("${initial.anchorS1},${initial.anchorX1},${initial.anchorY1}") }
    var anchor2 by remember { mutableStateOf("${initial.anchorS2},${initial.anchorX2},${initial.anchorY2}") }
    var elemsText by remember {
        mutableStateOf(
            initial.elements.joinToString("\n") { "${it.ks},${it.ke},${it.rs},${it.re},${it.dir}" }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑项目平面曲线要素") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("曲线名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = centralMeridian, onValueChange = { centralMeridian = it }, label = { Text("中央子午线(°)") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = scaleFactor, onValueChange = { scaleFactor = it }, label = { Text("尺度因子") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = originLat, onValueChange = { originLat = it }, label = { Text("原点纬度(°)") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = originLon, onValueChange = { originLon = it }, label = { Text("原点经度(°)") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(value = anchor1, onValueChange = { anchor1 = it }, label = { Text("控制点1 (桩号,X,Y)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = anchor2, onValueChange = { anchor2 = it }, label = { Text("控制点2 (桩号,X,Y)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = elemsText,
                    onValueChange = { elemsText = it },
                    label = { Text("线元表（每行: 起点,终点,起点半径,终点半径,方向）") },
                    placeholder = { Text("方向: -1左转 0直线 1右转，直线半径填0") },
                    minLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                try {
                    val a1 = anchor1.split(",").map { it.trim().toDouble() }
                    val a2 = anchor2.split(",").map { it.trim().toDouble() }
                    val elems = elemsText.lines()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .map { line ->
                            val p = line.split(Regex("[,，\\s]+")).map { it.trim() }
                            require(p.size >= 5) { "线元格式错误：$line" }
                            CurveElement(p[0].toDouble(), p[1].toDouble(), p[2].toDouble(), p[3].toDouble(), p[4].toInt())
                        }
                    require(elems.isNotEmpty()) { "请至少填写 1 个线元" }
                    onSave(
                        ProjectAlignment(
                            name = name.trim().ifBlank { "项目曲线" },
                            centralMeridianDeg = centralMeridian.toDouble(),
                            originLatDeg = originLat.toDouble(),
                            originLonDeg = originLon.toDouble(),
                            scaleFactor = scaleFactor.toDouble(),
                            anchorS1 = a1[0], anchorX1 = a1[1], anchorY1 = a1[2],
                            anchorS2 = a2[0], anchorX2 = a2[1], anchorY2 = a2[2],
                            elements = elems,
                        )
                    )
                    onDismiss()
                } catch (e: Exception) {
                    Toast.makeText(ctx, "参数格式错误：${e.message}", Toast.LENGTH_LONG).show()
                }
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
