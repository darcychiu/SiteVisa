@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.lnstin.sitevisa.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.lnstin.sitevisa.data.Dict
import com.lnstin.sitevisa.data.Photo
import com.lnstin.sitevisa.data.ProcessRecord
import com.lnstin.sitevisa.data.Repo
import com.lnstin.sitevisa.export.DocxExporter
import com.lnstin.sitevisa.export.ExportResult
import com.lnstin.sitevisa.sync.SyncManager
import com.lnstin.sitevisa.util.Chainage
import com.lnstin.sitevisa.util.LocationHelper
import com.lnstin.sitevisa.util.S36Alignment
import com.lnstin.sitevisa.util.fmtTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private val procListPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 88.dp)

private fun fmtProcLocation(r: ProcessRecord): String {
    val s = r.startChainage.trim()
    val e = r.endChainage.trim()
    val fs = if (s.isNotEmpty()) Chainage.display(s) else ""
    val fe = if (e.isNotEmpty()) Chainage.display(e) else ""
    return when {
        fs.isNotEmpty() && fe.isNotEmpty() && fs != fe -> "$fs ~ $fe"
        fs.isNotEmpty() -> fs
        fe.isNotEmpty() -> fe
        else -> "未填桩号"
    }
}

@Composable
fun ProcessesScreen(nav: Nav, projectId: String) {
    val project = Repo.project(projectId)
    if (project == null) {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dictProcs = Repo.processes()
    val allRecs = Repo.processRecords(projectId)
    val extraProcs = allRecs.map { it.processName }.distinct().filter { it !in dictProcs }
    val itemsList = dictProcs + extraProcs

    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    var sortMode by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var showMultiExport by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var exportResult by remember { mutableStateOf<ExportResult?>(null) }

    Scaffold(
        topBar = {
            AppBar(
                "现场工序照片",
                project.name,
                onBack = { nav.back() },
                actions = {
                    if (allRecs.isNotEmpty()) {
                        TextButton(
                            onClick = { showMultiExport = true },
                            colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF1E293B)),
                        ) { Text("导出Word") }
                    }
                    TextButton(
                        onClick = { sortMode = !sortMode },
                        colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF1E293B)),
                    ) { Text(if (sortMode) "完成" else "排序") }
                    Box {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "更多", tint = Color(0xFF1E293B))
                        }
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("恢复默认工序列表（沥青优先）") },
                                onClick = {
                                    showMenu = false
                                    Repo.resetProcessTypes()
                                    Toast.makeText(ctx, "已恢复默认工序及排序", Toast.LENGTH_SHORT).show()
                                },
                            )
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { adding = true },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("新建工序") },
            )
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = procListPadding,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(itemsList, key = { _, p -> p }) { idx, p ->
                val recs = allRecs.filter { it.processName == p }
                val phCount = recs.sumOf { it.photos.count { ph -> ph.deletedAt == null } }
                if (sortMode && p in dictProcs) {
                    val dIdx = dictProcs.indexOf(p)
                    Card(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(p, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                                Text("${recs.size} 条 · $phCount 张照片", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { Repo.moveProcessType(p, -1) }, enabled = dIdx > 0) {
                                Icon(Icons.Filled.KeyboardArrowUp, "上移")
                            }
                            IconButton(onClick = { Repo.moveProcessType(p, 1) }, enabled = dIdx < dictProcs.lastIndex) {
                                Icon(Icons.Filled.KeyboardArrowDown, "下移")
                            }
                        }
                    }
                } else {
                    ItemCard(
                        title = "${idx + 1}. $p",
                        subtitle = if (recs.isEmpty()) "点击录入起止桩号与工序照片" else "照片 $phCount 张",
                        badge = "${recs.size} 条",
                        onClick = { nav.go(Screen.ProcessRecords(projectId, p)) },
                        onEdit = { editing = p },
                        onDelete = if (p in dictProcs) {
                            {
                                if (dictProcs.size <= 1) {
                                    Toast.makeText(ctx, "至少保留 1 个工序", Toast.LENGTH_SHORT).show()
                                } else {
                                    deleting = p
                                }
                            }
                        } else null,
                    )
                }
            }
        }
    }

    if (adding) {
        TextInputDialog(
            title = "新建施工工序",
            label = "工序名称",
            initial = "",
            onConfirm = { Repo.addProcessType(it) },
            onDismiss = { adding = false },
        )
    }

    editing?.let { oldName ->
        TextInputDialog(
            title = "重命名工序",
            label = "工序名称",
            initial = oldName,
            onConfirm = { Repo.renameProcessType(oldName, it) },
            onDismiss = { editing = null },
        )
    }

    deleting?.let { name ->
        ConfirmDialog(
            title = "删除工序",
            text = "确定从工序列表中删除「$name」？已有照片记录不会丢失。",
            onConfirm = { Repo.deleteProcessType(name) },
            onDismiss = { deleting = null },
        )
    }

    if (showMultiExport) {
        val present = itemsList.filter { p -> allRecs.any { it.processName == p } }
        val checked = remember(present) {
            mutableStateMapOf<String, Boolean>().apply { present.forEach { put(it, true) } }
        }
        var hideEmptyCols by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!exporting) showMultiExport = false },
            title = { Text("勾选要导出的工序") },
            text = {
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    present.forEach { p ->
                        val cnt = allRecs.count { it.processName == p }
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
                    enabled = !exporting && present.any { checked[it] == true },
                    onClick = {
                        val groups = present.filter { checked[it] == true }.map { p ->
                            p to Repo.processRecords(projectId, p)
                        }
                        exporting = true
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
                                exporting = false
                                showMultiExport = false
                                exportResult = res
                            }.onFailure { e ->
                                exporting = false
                                Toast.makeText(ctx, "导出失败：${e.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                ) {
                    Text(if (exporting) "同步照片并生成…" else "生成 Word")
                }
            },
            dismissButton = {
                TextButton(enabled = !exporting, onClick = { showMultiExport = false }) { Text("取消") }
            },
        )
    }

    exportResult?.let { res ->
        AlertDialog(
            onDismissRequest = { exportResult = null },
            title = { Text("导出成功") },
            text = { Text("已导出 ${res.count} 条工序记录到：\n${res.savedLocation}") },
            confirmButton = {
                Button(onClick = { DocxExporter.share(ctx, res.file) }) { Text("分享") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { DocxExporter.open(ctx, res.file) }) { Text("打开") }
                    TextButton(onClick = { exportResult = null }) { Text("关闭") }
                }
            },
        )
    }
}

@Composable
fun ProcessRecordsScreen(nav: Nav, projectId: String, processName: String) {
    val project = Repo.project(projectId)
    if (project == null) {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val records = Repo.processRecords(projectId, processName)
    var dirFilter by remember { mutableStateOf("全部") }
    var searchQuery by remember { mutableStateOf("") }
    val filteredRecords = remember(records, dirFilter, searchQuery) {
        val q = searchQuery.trim()
        records.filter { r ->
            (dirFilter == "全部" || r.direction == dirFilter) &&
                (q.isEmpty() ||
                    r.startChainage.contains(q, ignoreCase = true) ||
                    r.endChainage.contains(q, ignoreCase = true) ||
                    fmtProcLocation(r).contains(q, ignoreCase = true) ||
                    r.part.contains(q, ignoreCase = true) ||
                    r.workDate.contains(q, ignoreCase = true) ||
                    r.remark.contains(q, ignoreCase = true) ||
                    r.createdBy.contains(q, ignoreCase = true))
        }
    }
    var deleting by remember { mutableStateOf<ProcessRecord?>(null) }
    var exporting by remember { mutableStateOf(false) }
    var exportResult by remember { mutableStateOf<ExportResult?>(null) }

    Scaffold(
        topBar = {
            AppBar(
                processName,
                "${project.name} · ${records.size} 条",
                onBack = { nav.back() },
                actions = {
                    if (records.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                if (!exporting) {
                                    exporting = true
                                    scope.launch {
                                        runCatching {
                                            withContext(Dispatchers.IO) {
                                                records.forEach { r ->
                                                    r.photos.filter { it.deletedAt == null }.forEach { SyncManager.ensurePhotoFile(it) }
                                                }
                                                DocxExporter.exportProcessMulti(ctx, project, listOf(processName to records))
                                            }
                                        }.onSuccess { res ->
                                            exporting = false
                                            exportResult = res
                                        }.onFailure { e ->
                                            exporting = false
                                            Toast.makeText(ctx, "导出失败：${e.message}", Toast.LENGTH_LONG).show()
                                        }
                                    }
                                }
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF1E293B)),
                        ) { Text(if (exporting) "导出中…" else "导出Word") }
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    val rec = Repo.createProcessRecord(projectId, processName)
                    nav.go(Screen.EditProcessRecord(rec.id))
                },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("现场记录") },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (records.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("搜索桩号、日期、备注或创建人") },
                        singleLine = true,
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Filled.Close, "清除")
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("全部", "上行", "下行").forEach { d ->
                            val cnt = if (d == "全部") records.size else records.count { it.direction == d }
                            FilterChip(
                                selected = dirFilter == d,
                                onClick = { dirFilter = d },
                                label = { Text("$d ($cnt)") },
                            )
                        }
                    }
                }
            }
            if (filteredRecords.isEmpty()) {
                Box(Modifier.fillMaxSize()) {
                    EmptyHint(
                        if (records.isEmpty()) "暂无「$processName」记录\n点击右下角「现场记录」录入桩号与工序照片"
                        else "没有匹配的工序记录，请调整筛选条件",
                    )
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = procListPadding,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    itemsIndexed(filteredRecords, key = { _, r -> r.id }) { idx, r ->
                    val photos = r.photos.filter { it.deletedAt == null }.sortedBy { it.takenAt }
                    val canDel = SyncManager.canDelete(r.createdBy)
                    Card(
                        Modifier.fillMaxWidth().clickable { nav.go(Screen.EditProcessRecord(r.id)) },
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = RoundedCornerShape(6.dp),
                                ) {
                                    Text(
                                        "${idx + 1}",
                                        Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    listOf(r.direction.trim(), fmtProcLocation(r), r.part.trim()).filter { it.isNotEmpty() }.joinToString("  "),
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                if (canDel) {
                                    IconButton(onClick = { deleting = r }, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Filled.Delete, "删除", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                            Text(
                                buildString {
                                    append("施工日期：${r.workDate.ifBlank { fmtTime(r.createdAt).take(10) }}")
                                    append(" · 照片 ${photos.size} 张")
                                    if (r.remark.isNotBlank()) append(" · ${r.remark}")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (r.createdBy.isNotBlank()) {
                                Text(
                                    "${r.createdBy} 创建 · ${fmtTime(r.updatedAt)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (photos.isNotEmpty()) {
                                Row(
                                    Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    photos.forEach { ph ->
                                        val thumb = Repo.thumbFile(ph)
                                        val model: Any = if (thumb.exists()) thumb else Repo.photoFile(ph)
                                        Box(
                                            Modifier.size(64.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFFE5E7EB)),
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

    deleting?.let { r ->
        ConfirmDialog(
            title = "删除工序记录",
            text = "确定删除 ${r.direction} ${fmtProcLocation(r)} ？",
            onConfirm = { Repo.deleteProcessRecord(r.id) },
            onDismiss = { deleting = null },
        )
    }

    exportResult?.let { res ->
        AlertDialog(
            onDismissRequest = { exportResult = null },
            title = { Text("导出成功") },
            text = { Text("已导出 ${res.count} 条工序记录到：\n${res.savedLocation}") },
            confirmButton = { Button(onClick = { DocxExporter.share(ctx, res.file) }) { Text("分享") } },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { DocxExporter.open(ctx, res.file) }) { Text("打开") }
                    TextButton(onClick = { exportResult = null }) { Text("关闭") }
                }
            },
        )
    }
}

@Composable
fun EditProcessRecordScreen(nav: Nav, recordId: String) {
    val record = Repo.processRecord(recordId)
    if (record == null) {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val project = Repo.project(record.projectId)
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var direction by remember(recordId) { mutableStateOf(record.direction) }
    var startChainage by remember(recordId) { mutableStateOf(record.startChainage) }
    var endChainage by remember(recordId) { mutableStateOf(record.endChainage) }
    var part by remember(recordId) { mutableStateOf(record.part) }
    var workDate by remember(recordId) { mutableStateOf(record.workDate) }
    var remark by remember(recordId) { mutableStateOf(record.remark) }

    var gpsTarget by remember { mutableStateOf<String?>(null) } // "start" or "end"
    var locating by remember { mutableStateOf(false) }
    var showAddPhoto by remember { mutableStateOf(false) }
    var managePhotoTypes by remember { mutableStateOf(false) }
    var viewerPhoto by remember { mutableStateOf<Photo?>(null) }
    var pendingPickType by remember { mutableStateOf(Repo.processPhotoTypes().first()) }

    fun saveAndBack() {
        Repo.updateProcessRecord(recordId) {
            it.copy(
                direction = direction,
                startChainage = startChainage.trim(),
                endChainage = endChainage.trim(),
                part = part.trim(),
                workDate = workDate.trim(),
                remark = remark.trim(),
            )
        }
        Repo.discardBlankProcessRecord(recordId)
        nav.back()
    }

    BackHandler { saveAndBack() }

    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        Repo.finishCapture(ok)
    }
    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) {
            val pt = pendingPickType
            scope.launch {
                val names = withContext(Dispatchers.IO) { uris.mapNotNull { Repo.importPhoto(ctx, it) } }
                names.forEach { Repo.addPhoto(recordId, pt, it) }
            }
        }
    }

    fun launchCamera(type: String) {
        val uri = Repo.beginCapture(recordId, type)
        try {
            cameraLauncher.launch(uri)
        } catch (_: ActivityNotFoundException) {
            Repo.finishCapture(false)
            Toast.makeText(ctx, "未找到相机应用", Toast.LENGTH_SHORT).show()
        } catch (e: SecurityException) {
            Repo.finishCapture(false)
            Toast.makeText(ctx, "无法调用系统相机：${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    fun triggerGps(target: String) {
        val eng = S36Alignment.engineFor(project?.id)
        if (eng == null) {
            Toast.makeText(ctx, "当前项目未配置平曲线要素，请先在「GPS」页导入预设或自定义线元", Toast.LENGTH_LONG).show()
            return
        }
        val cal = project?.let { Repo.calibrationOf(it.id) }
        locating = true
        LocationHelper.requestOnce(
            ctx,
            onResult = { loc ->
                locating = false
                val res = eng.project(loc.latitude, loc.longitude, cal)
                val metersStr = String.format(Locale.US, "%.1f", res.chainageMeters)
                val ch = Chainage.parse(metersStr)?.let { Chainage.format(it) } ?: metersStr
                if (target == "start") startChainage = ch else endChainage = ch
                if (cal == null) {
                    Toast.makeText(ctx, "已填入未校准桩号（可在项目页「GPS」校准）", Toast.LENGTH_SHORT).show()
                }
            },
            onError = { msg ->
                locating = false
                Toast.makeText(ctx, "定位失败：$msg", Toast.LENGTH_SHORT).show()
            },
        )
    }

    val gpsPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        val ok = res[Manifest.permission.ACCESS_FINE_LOCATION] == true || res[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        val tgt = gpsTarget
        gpsTarget = null
        if (ok && tgt != null) triggerGps(tgt)
        else Toast.makeText(ctx, "需要定位权限才能获取桩号", Toast.LENGTH_SHORT).show()
    }

    val photos = record.photos.filter { it.deletedAt == null }.sortedBy { it.takenAt }
    LaunchedEffect(photos) {
        photos.forEach { ph -> SyncManager.ensurePhotoFile(ph) }
    }

    Scaffold(
        topBar = {
            AppBar(
                record.processName,
                project?.name.orEmpty(),
                onBack = { saveAndBack() },
                actions = {
                    TextButton(
                        onClick = { saveAndBack() },
                        colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF1E293B)),
                    ) { Text("保存") }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("方向（可选）", style = MaterialTheme.typography.labelLarge)
            DirectionSelector(direction, allowEmpty = true) { direction = it }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = startChainage,
                    onValueChange = { startChainage = it },
                    label = { Text("起点桩号（单点只填此项）") },
                    placeholder = { Text("如 K12+350 或 12350") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    enabled = !locating,
                    onClick = {
                        if (LocationHelper.hasPermission(ctx)) triggerGps("start")
                        else {
                            gpsTarget = "start"
                            gpsPermLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        }
                    },
                ) {
                    if (locating) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Filled.LocationOn, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("GPS")
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = endChainage,
                    onValueChange = { endChainage = it },
                    label = { Text("终点桩号（可选）") },
                    placeholder = { Text("如 K12+500，单点可留空") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    enabled = !locating,
                    onClick = {
                        if (LocationHelper.hasPermission(ctx)) triggerGps("end")
                        else {
                            gpsTarget = "end"
                            gpsPermLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        }
                    },
                ) {
                    Icon(Icons.Filled.LocationOn, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("GPS")
                }
            }

            OutlinedTextField(
                value = part,
                onValueChange = { part = it },
                label = { Text("部位（可选）") },
                placeholder = { Text("如 行车道 / 超车道 / 硬路肩 / 左幅桥面") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = workDate,
                onValueChange = { workDate = it },
                label = { Text("施工日期") },
                placeholder = { Text("yyyy-MM-dd") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = remark,
                onValueChange = { remark = it },
                label = { Text("备注") },
                placeholder = { Text("施工部位、材料规格或现场说明") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )

            HorizontalDivider()

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("工序照片 (${photos.size})", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                IconButton(onClick = { managePhotoTypes = true }) {
                    Icon(Icons.Filled.Settings, "管理照片类型")
                }
                Button(onClick = { showAddPhoto = true }) {
                    Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("拍照 / 选图")
                }
            }

            if (photos.isEmpty()) {
                Text("暂无照片，点击右上角「拍照 / 选图」添加施工前、施工中、施工后等工序照片。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    photos.forEach { ph ->
                        val thumb = Repo.thumbFile(ph)
                        val model: Any = if (thumb.exists()) thumb else Repo.photoFile(ph)
                        Box(
                            Modifier.size(104.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFFE5E7EB))
                                .clickable { viewerPhoto = ph },
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            AsyncImage(model = model, contentDescription = ph.type, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            Text(
                                if (ph.uploadedBy.isNotBlank()) "${ph.type}\n拍摄：${ph.uploadedBy}" else ph.type,
                                Modifier.fillMaxWidth().background(Color(0xAA000000)).padding(horizontal = 6.dp, vertical = 2.dp),
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 2,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddPhoto) {
        val types = Repo.processPhotoTypes()
        var chosenType by remember { mutableStateOf(if (pendingPickType in types) pendingPickType else types.first()) }
        AlertDialog(
            onDismissRequest = { showAddPhoto = false },
            title = { Text("添加工序照片") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("选择照片类型：", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        types.forEach { t ->
                            FilterChip(selected = chosenType == t, onClick = { chosenType = t }, label = { Text(t) })
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    pendingPickType = chosenType
                    showAddPhoto = false
                    launchCamera(chosenType)
                }) { Text("拍照") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        pendingPickType = chosenType
                        showAddPhoto = false
                        galleryLauncher.launch("image/*")
                    }) { Text("相册多选") }
                    TextButton(onClick = { showAddPhoto = false }) { Text("取消") }
                }
            },
        )
    }

    if (managePhotoTypes) {
        val types = Repo.processPhotoTypes()
        var newType by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { managePhotoTypes = false },
            title = { Text("管理工序照片类型") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    types.forEachIndexed { idx, t ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(t, Modifier.weight(1f))
                            IconButton(onClick = { Repo.moveProcessPhotoType(t, -1) }, enabled = idx > 0) {
                                Icon(Icons.Filled.KeyboardArrowUp, "上移")
                            }
                            IconButton(onClick = { Repo.moveProcessPhotoType(t, 1) }, enabled = idx < types.lastIndex) {
                                Icon(Icons.Filled.KeyboardArrowDown, "下移")
                            }
                            IconButton(
                                onClick = { Repo.deleteProcessPhotoType(t) },
                                enabled = types.size > 1,
                            ) {
                                Icon(Icons.Filled.Delete, "删除", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = newType,
                            onValueChange = { newType = it },
                            label = { Text("新增照片类型") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = {
                            if (newType.isNotBlank()) {
                                Repo.addProcessPhotoType(newType)
                                newType = ""
                            }
                        }) { Text("添加") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { managePhotoTypes = false }) { Text("完成") } },
        )
    }

    viewerPhoto?.let { ph ->
        val fullFile = Repo.photoFile(ph)
        val types = (Repo.processPhotoTypes() + ph.type).distinct()
        var selType by remember(ph.id) { mutableStateOf(ph.type) }
        Dialog(
            onDismissRequest = { viewerPhoto = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(Modifier.fillMaxSize().background(Color.Black).navigationBarsPadding()) {
                AsyncImage(
                    model = if (fullFile.exists()) fullFile else Repo.thumbFile(ph),
                    contentDescription = ph.type,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(bottom = 110.dp),
                )
                IconButton(
                    onClick = { viewerPhoto = null },
                    modifier = Modifier.align(Alignment.TopEnd).padding(16.dp).background(Color(0x88000000), CircleShape),
                ) {
                    Icon(Icons.Filled.Close, "关闭", tint = Color.White)
                }
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xCC111827)).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        types.forEach { t ->
                            FilterChip(
                                selected = selType == t,
                                onClick = {
                                    selType = t
                                    Repo.changePhotoType(recordId, ph.id, t)
                                },
                                label = { Text(t) },
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        val shooter = if (ph.uploadedBy.isNotBlank()) " · 拍摄人：${ph.uploadedBy}" else ""
                        Text("${fmtTime(ph.takenAt)}$shooter", Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.bodySmall)
                        if (SyncManager.canDelete(ph.uploadedBy)) {
                            TextButton(onClick = {
                                Repo.deletePhoto(recordId, ph.id)
                                viewerPhoto = null
                            }) {
                                Icon(Icons.Filled.Delete, null, tint = Color(0xFFF87171))
                                Spacer(Modifier.width(4.dp))
                                Text("删除", color = Color(0xFFF87171))
                            }
                        }
                    }
                }
            }
        }
    }
}
