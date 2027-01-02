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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.lnstin.sitevisa.data.Dict
import com.lnstin.sitevisa.data.Photo
import com.lnstin.sitevisa.data.Record
import com.lnstin.sitevisa.data.Repo
import com.lnstin.sitevisa.export.DocxExporter
import com.lnstin.sitevisa.export.ExportResult
import com.lnstin.sitevisa.sync.SyncManager
import com.lnstin.sitevisa.util.Chainage
import com.lnstin.sitevisa.util.LocationHelper
import com.lnstin.sitevisa.util.S36Alignment
import com.lnstin.sitevisa.util.fmtNum
import com.lnstin.sitevisa.util.fmtTime
import com.lnstin.sitevisa.util.totalQuantity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs

// ======================= 段落/部位记录页（顶部病害芯片筛选 + 连续采集 + 导出 Word） =======================
@Composable
fun SectionRecordsScreen(nav: Nav, sectionId: String, visaType: String, initialDisease: String = "") {
    val section = Repo.section(sectionId)
    val project = section?.let { Repo.project(it.projectId) }
    if (section == null || project == null) {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val diseases = Repo.diseasesForSection(sectionId, visaType)
    val allRecs = Repo.recordsOfSection(sectionId, visaType)

    var selectedDisease by rememberSaveable(sectionId, visaType) { mutableStateOf(initialDisease) }
    var lastUsedDisease by rememberSaveable(sectionId, visaType) {
        mutableStateOf(initialDisease.ifBlank { diseases.firstOrNull().orEmpty() })
    }
    if (selectedDisease.isNotBlank() && selectedDisease !in diseases) {
        selectedDisease = ""
    }
    var searchQuery by remember { mutableStateOf("") }

    val filteredRecords = remember(allRecs, selectedDisease, searchQuery) {
        val q = searchQuery.trim()
        allRecs.filter { r ->
            (selectedDisease.isBlank() || r.diseaseType == selectedDisease) &&
                (q.isEmpty() ||
                    r.chainage.contains(q, ignoreCase = true) ||
                    Chainage.display(r.chainage).contains(q, ignoreCase = true) ||
                    r.part.contains(q, ignoreCase = true) ||
                    r.diseaseType.contains(q, ignoreCase = true) ||
                    r.method.contains(q, ignoreCase = true) ||
                    r.remark.contains(q, ignoreCase = true) ||
                    r.createdBy.contains(q, ignoreCase = true))
        }
    }

    var showMultiExport by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var exportResult by remember { mutableStateOf<ExportResult?>(null) }
    var deleting by remember { mutableStateOf<Record?>(null) }

    fun doSingleExport(dis: String) {
        val valid = Repo.recordsOf(sectionId, visaType, dis)
            .filter { Chainage.parse(it.chainage) != null || Repo.activePhotos(it).isNotEmpty() }
        if (valid.isEmpty()) {
            Toast.makeText(ctx, "当前病害下没有可导出的有效记录", Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch {
            exporting = true
            try {
                exportResult = withContext(Dispatchers.IO) {
                    valid.forEach { r ->
                        Repo.activePhotos(r).forEach { SyncManager.ensurePhotoFile(it) }
                    }
                    DocxExporter.export(ctx, project, section, visaType, dis, valid)
                }
            } catch (e: Exception) {
                Toast.makeText(ctx, "生成失败：${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                exporting = false
            }
        }
    }

    Scaffold(
        topBar = {
            AppBar(
                section.title,
                "$visaType · ${project.name}",
                onBack = { nav.back() },
                actions = {
                    TextButton(
                        onClick = { nav.go(Screen.ProjectTypePicker(project.id, 0)) },
                        colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF1565C0)),
                    ) { Text("选取病害") }
                    if (allRecs.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                if (selectedDisease.isNotBlank()) doSingleExport(selectedDisease)
                                else showMultiExport = true
                            },
                            enabled = !exporting,
                            colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF1E293B)),
                        ) { Text("导出Word") }
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    if (diseases.isEmpty()) {
                        Toast.makeText(ctx, "请先从模板库选取本项目涉及的病害类型", Toast.LENGTH_SHORT).show()
                        nav.go(Screen.ProjectTypePicker(project.id, 0))
                    } else {
                        val targetDis = when {
                            selectedDisease.isNotBlank() -> selectedDisease
                            lastUsedDisease in diseases -> lastUsedDisease
                            else -> diseases.first()
                        }
                        lastUsedDisease = targetDis
                        val initDir = section.direction.ifBlank { Dict.directions.first() }
                        val id = Repo.createRecord(sectionId, visaType, targetDis, initDir)
                        nav.go(Screen.EditRecord(id))
                    }
                },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("现场记录") },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (diseases.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("本分类暂未选取病害类型", style = MaterialTheme.typography.titleMedium)
                        Button(onClick = { nav.go(Screen.ProjectTypePicker(project.id, 0)) }) {
                            Text("从模板库选取病害类型")
                        }
                    }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = selectedDisease.isBlank(),
                        onClick = { selectedDisease = "" },
                        label = { Text("全部 (${allRecs.size})") },
                    )
                    diseases.forEach { d ->
                        val cnt = allRecs.count { it.diseaseType == d }
                        FilterChip(
                            selected = selectedDisease == d,
                            onClick = {
                                selectedDisease = d
                                lastUsedDisease = d
                            },
                            label = { Text("$d ($cnt)") },
                        )
                    }
                }

                if (allRecs.isNotEmpty()) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("搜索桩号、病害、处置工艺或创建人") },
                        singleLine = true,
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) { Icon(Icons.Filled.Close, "清除") }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }

                Surface(color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
                    val summaryText = if (selectedDisease.isNotBlank()) {
                        val sub = allRecs.filter { it.diseaseType == selectedDisease }
                        val total = totalQuantity(sub)
                        "「$selectedDisease」共 ${sub.size} 条" +
                            (if (total != null) "　合计${Repo.quantityLabel(selectedDisease)} ${fmtNum(total)} ${Repo.unitOf(selectedDisease)}" else "")
                    } else {
                        "全部病害共 ${allRecs.size} 条记录（支持顺桩连续录入不同病害）"
                    }
                    Text(
                        summaryText,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                if (filteredRecords.isEmpty()) {
                    EmptyHint(
                        if (allRecs.isEmpty()) "暂无现场记录\n点击右下角「现场记录」开始连续采集"
                        else "当前筛选下暂无记录",
                    )
                } else {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(filteredRecords, key = { _, r -> r.id }) { i, r ->
                            RecordCard(i + 1, r, onClick = { nav.go(Screen.EditRecord(r.id)) }, onDelete = { deleting = r })
                        }
                    }
                }
            }
        }
    }

    if (showMultiExport) {
        MultiDiseaseExportDialog(
            sectionId = sectionId,
            visaType = visaType,
            diseases = diseases,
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
    deleting?.let { r ->
        ConfirmDialog(
            "删除记录",
            "确定删除 ${r.direction} ${Chainage.display(r.chainage)}（${r.diseaseType}）的记录及其照片？",
            onConfirm = { Repo.deleteRecord(r.id) },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
private fun RecordCard(index: Int, r: Record, onClick: () -> Unit, onDelete: () -> Unit) {
    val activePhotos = Repo.activePhotos(r)
    val allTypes = Repo.photoTypes()
    val extraTypes = (allTypes + activePhotos.map { it.type })
        .distinct()
        .filter { it !in Dict.corePhotoTypes && activePhotos.any { p -> p.type == it } }
    val pendingUpload = SyncManager.isLoggedIn && (r.dirty || activePhotos.any { !it.uploaded })

    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(32.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) { Text("$index", color = Color.White, style = MaterialTheme.typography.labelLarge) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (r.diseaseType.isNotBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(4.dp),
                        ) {
                            Text(
                                r.diseaseType,
                                Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    Text(
                        listOf(r.direction.trim(), Chainage.display(r.chainage), r.part.trim()).filter { it.isNotEmpty() }.joinToString(" "),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    if (pendingUpload) {
                        Text("待上传", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
                val detail = listOf(
                    if (r.quantity.isNotBlank()) "${Repo.quantityLabel(r.diseaseType)} ${r.quantity}${Repo.unitOf(r.diseaseType)}" else "",
                    r.method,
                ).filter { it.isNotBlank() }.joinToString(" · ")
                if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodyMedium)
                val attr = buildList {
                    if (r.createdBy.isNotBlank()) add("${r.createdBy} 创建")
                    if (r.updatedBy.isNotBlank() && r.updatedBy != r.createdBy) add("${r.updatedBy} 修改")
                }.joinToString(" · ")
                if (attr.isNotEmpty()) {
                    Text(attr, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Dict.corePhotoTypes.forEach { t ->
                        val n = activePhotos.count { it.type == t }
                        Text(
                            "$t $n",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (n == 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    extraTypes.forEach { t ->
                        val n = activePhotos.count { it.type == t }
                        Text("$t $n", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            if (SyncManager.canDelete(r.createdBy)) {
                IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, contentDescription = "删除") }
            }
        }
    }
}

// ======================= 新建 / 编辑记录 =======================
@Composable
fun EditRecordScreen(nav: Nav, recordId: String) {
    val record = Repo.record(recordId)
    if (record == null) {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val section = Repo.section(record.sectionId)
    val disease = record.diseaseType
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    val photoTypes = Repo.photoTypes()
    val methods = Repo.methodsFor(disease)

    var chainage by remember(recordId) { mutableStateOf(record.chainage) }
    var part by remember(recordId) { mutableStateOf(record.part) }
    var quantity by remember(recordId) { mutableStateOf(record.quantity) }
    var method by remember(recordId) { mutableStateOf(record.method) }
    var remark by remember(recordId) { mutableStateOf(record.remark) }
    var chainageError by remember(recordId) { mutableStateOf(false) }

    var showAdd by remember { mutableStateOf(false) }
    var managingPhotoTypes by remember { mutableStateOf(false) }
    var addingMethod by remember { mutableStateOf(false) }
    var managingMethods by remember { mutableStateOf(false) }
    var viewingPhotoId by remember { mutableStateOf<String?>(null) }
    var deletingPhoto by remember { mutableStateOf<Photo?>(null) }
    var importing by remember { mutableStateOf(false) }
    var galleryType by rememberSaveable { mutableStateOf(photoTypes.first()) }

    var locating by remember { mutableStateOf(false) }
    var cancelLocate by remember { mutableStateOf<(() -> Unit)?>(null) }
    var gpsBanner by remember(recordId) { mutableStateOf<String?>(null) }
    var gpsWarning by remember(recordId) { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose { cancelLocate?.invoke() }
    }

    val exit: () -> Unit = {
        if (Repo.record(recordId)?.isBlank() == true) Repo.discardBlankRecord(recordId)
        nav.back()
    }
    BackHandler { exit() }

    fun startGpsLocate() {
        val cal = section?.let { Repo.calibrationOf(it.projectId) }
        locating = true
        cancelLocate = LocationHelper.requestOnce(
            ctx,
            onResult = { loc ->
                locating = false
                cancelLocate = null
                val eng = S36Alignment.engineFor(section?.projectId)
                if (eng == null) {
                    Toast.makeText(ctx, "当前项目未配置平曲线要素，请先在项目页「GPS」中导入或自定义", Toast.LENGTH_LONG).show()
                    return@requestOnce
                }
                val res = eng.project(loc.latitude, loc.longitude, cal)
                val metersStr = String.format(Locale.US, "%.1f", res.chainageMeters)
                chainage = metersStr
                chainageError = false
                Repo.updateRecord(recordId) { it.copy(chainage = metersStr, direction = res.direction) }

                val formatted = Chainage.parse(metersStr)?.let { Chainage.format(it) } ?: metersStr
                val offStr = if (res.offsetMeters >= 0.0) {
                    "右偏 ${fmtNum(abs(res.offsetMeters))}m"
                } else {
                    "左偏 ${fmtNum(abs(res.offsetMeters))}m"
                }
                val note = when {
                    res.outOfLine -> "\n注意：当前距线路中线超过 50m，请核对位置"
                    cal == null -> "\n提示：当前未校准，可在项目页「GPS」中做单点校准"
                    else -> ""
                }
                gpsWarning = res.outOfLine
                gpsBanner = "GPS：${res.direction} $formatted · $offStr · 精度 ±${fmtNum(loc.accuracy.toDouble())}m$note"
            },
            onError = { err ->
                locating = false
                cancelLocate = null
                Toast.makeText(ctx, err, Toast.LENGTH_LONG).show()
            },
        )
    }

    val locPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        val granted = res[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            res[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            startGpsLocate()
        } else {
            Toast.makeText(ctx, "未授予位置权限，无法自动获取桩号", Toast.LENGTH_SHORT).show()
        }
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        Repo.finishCapture(ok)
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) {
            val type = galleryType
            scope.launch {
                importing = true
                val names = withContext(Dispatchers.IO) { uris.mapNotNull { Repo.importPhoto(ctx, it) } }
                names.forEach { Repo.addPhoto(recordId, type, it) }
                importing = false
            }
        }
    }

    fun save(next: Boolean) {
        if (Chainage.parse(chainage) == null) {
            chainageError = true
            Toast.makeText(ctx, "请输入正确的里程桩号", Toast.LENGTH_SHORT).show()
            return
        }
        val r = Repo.record(recordId) ?: return
        val activePhotos = Repo.activePhotos(r)
        val missing = Dict.corePhotoTypes.filter { t -> activePhotos.none { it.type == t } }
        if (missing.isNotEmpty()) {
            Toast.makeText(ctx, "已保存。提示：缺少「${missing.joinToString("、")}」照片", Toast.LENGTH_SHORT).show()
        }
        if (next) {
            val id = Repo.createRecord(r.sectionId, r.visaType, r.diseaseType, r.direction)
            nav.replace(Screen.EditRecord(id))
        } else {
            nav.back()
        }
    }

    val parsed = Chainage.parse(chainage)
    val outOfRange = parsed != null && section != null && !Chainage.inSection(parsed, section)
    val activePhotos = Repo.activePhotos(record)
    val displayPhotoTypes = remember(photoTypes, activePhotos) {
        (photoTypes + activePhotos.map { it.type }).distinct()
    }

    Scaffold(
        modifier = Modifier.imePadding(),
        topBar = {
            AppBar(
                if (record.chainage.isBlank()) "新建记录" else "编辑记录",
                "$disease · ${section?.title ?: ""}",
                onBack = exit,
            )
        },
        bottomBar = {
            Surface(shadowElevation = 8.dp) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(onClick = { save(true) }, modifier = Modifier.weight(1f)) { Text("保存并新建下一条") }
                    Button(onClick = { save(false) }, modifier = Modifier.weight(1f)) { Text("保存") }
                }
            }
        },
    ) { pad ->
        val selectableDiseases = remember(record.sectionId, record.visaType, disease) {
            (Repo.diseasesForSection(record.sectionId, record.visaType) + listOfNotNull(disease.takeIf { it.isNotBlank() })).distinct()
        }
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("病害类型", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                section?.let { sec ->
                    TextButton(onClick = { nav.go(Screen.ProjectTypePicker(sec.projectId, 0)) }) {
                        Text("选取更多")
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                selectableDiseases.forEach { d ->
                    FilterChip(
                        selected = disease == d,
                        onClick = {
                            if (disease != d) {
                                Repo.updateRecord(recordId) { it.copy(diseaseType = d) }
                            }
                        },
                        label = { Text(d) },
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("线路方向", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                OutlinedButton(
                    enabled = !locating,
                    onClick = {
                        if (LocationHelper.hasPermission(ctx)) {
                            startGpsLocate()
                        } else {
                            locPermLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                )
                            )
                        }
                    },
                ) {
                    Icon(Icons.Filled.LocationOn, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("GPS 定位桩号")
                }
            }
            DirectionSelector(record.direction, allowEmpty = true) { d -> Repo.updateRecord(recordId) { it.copy(direction = d) } }

            OutlinedTextField(
                value = chainage,
                onValueChange = { v ->
                    chainage = v
                    chainageError = false
                    Repo.updateRecord(recordId) { it.copy(chainage = v.trim()) }
                },
                label = { Text("里程桩号（米）") },
                placeholder = { Text("如 14052.089 或点上方 GPS 定位") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                isError = chainageError || (chainage.isNotBlank() && parsed == null),
                supportingText = {
                    when {
                        chainage.isBlank() -> Text(if (chainageError) "请输入桩号" else "输入米数，自动转换为 K 桩号")
                        parsed == null -> Text("格式不正确")
                        else -> Text(
                            "→ ${listOf(record.direction.trim(), Chainage.format(parsed)).filter { it.isNotEmpty() }.joinToString(" ")}" +
                                (if (outOfRange) "（不在本段落 ${section?.title} 范围内）" else ""),
                            color = if (outOfRange) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = part,
                onValueChange = { v ->
                    part = v
                    Repo.updateRecord(recordId) { it.copy(part = v.trim()) }
                },
                label = { Text("部位（可选）") },
                placeholder = { Text("如 行车道 / 超车道 / 硬路肩 / 左幅桥面") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            gpsBanner?.let { banner ->
                Surface(
                    color = if (gpsWarning) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        banner,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (gpsWarning) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            OutlinedTextField(
                value = quantity,
                onValueChange = { v ->
                    quantity = v
                    Repo.updateRecord(recordId) { it.copy(quantity = v.trim()) }
                },
                label = { Text("${Repo.quantityLabel(disease)}（${Repo.unitOf(disease)}，可选）") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = method,
                onValueChange = { v ->
                    method = v
                    Repo.updateRecord(recordId) { it.copy(method = v.trim()) }
                },
                label = { Text("处置方式（可选）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                methods.forEach { m ->
                    AssistChip(onClick = {
                        method = m
                        Repo.updateRecord(recordId) { it.copy(method = m) }
                    }, label = { Text(m) })
                }
                AssistChip(
                    onClick = { addingMethod = true },
                    leadingIcon = { Icon(Icons.Filled.Add, null, modifier = Modifier.size(16.dp)) },
                    label = { Text("自定义") },
                )
                AssistChip(
                    onClick = { managingMethods = true },
                    leadingIcon = { Icon(Icons.Filled.Settings, null, modifier = Modifier.size(16.dp)) },
                    label = { Text("管理") },
                )
            }

            OutlinedTextField(
                value = remark,
                onValueChange = { v ->
                    remark = v
                    Repo.updateRecord(recordId) { it.copy(remark = v) }
                },
                label = { Text("备注（可选）") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )

            HorizontalDivider()

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "现场照片（${activePhotos.size}）",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { managingPhotoTypes = true }) { Text("类型管理") }
                Button(onClick = { showAdd = true }) {
                    Icon(Icons.Filled.Add, null)
                    Spacer(Modifier.width(4.dp))
                    Text("添加照片")
                }
            }

            displayPhotoTypes.forEach { t ->
                val list = activePhotos.filter { it.type == t }
                val isCoreMissing = t in Dict.corePhotoTypes && list.isEmpty()
                Text(
                    "${t}照片（${list.size}）",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isCoreMissing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
                if (list.isEmpty()) {
                    Text("暂无", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        list.forEach { p ->
                            PhotoThumb(p, onClick = { viewingPhotoId = p.id }, onDelete = { deletingPhoto = p })
                        }
                    }
                }
            }

            Text(
                "记录时间：${fmtTime(record.createdAt)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (showAdd) {
        val default = photoTypes.firstOrNull { t -> activePhotos.none { it.type == t } }
            ?: photoTypes.first()
        AddPhotoDialog(
            photoTypes = photoTypes,
            defaultType = default,
            onManageTypes = {
                showAdd = false
                managingPhotoTypes = true
            },
            onCamera = { type ->
                galleryType = type
                val uri = Repo.beginCapture(recordId, type)
                try {
                    camera.launch(uri)
                } catch (e: ActivityNotFoundException) {
                    Repo.finishCapture(false)
                    Toast.makeText(ctx, "未找到相机应用", Toast.LENGTH_SHORT).show()
                } catch (e: SecurityException) {
                    Repo.finishCapture(false)
                    Toast.makeText(ctx, "无法调用系统相机：${e.message}", Toast.LENGTH_SHORT).show()
                }
            },
            onGallery = { type ->
                galleryType = type
                gallery.launch("image/*")
            },
            onDismiss = { showAdd = false },
        )
    }

    if (managingPhotoTypes) {
        ManageListDialog(
            title = "管理照片类型",
            itemLabel = "照片类型",
            items = photoTypes,
            minItems = 1,
            onAdd = { Repo.addPhotoType(it) },
            onRename = { old, newVal ->
                Repo.renamePhotoType(old, newVal)
                if (galleryType == old) galleryType = newVal
            },
            onDelete = { Repo.deletePhotoType(it) },
            onMove = { f, t -> Repo.movePhotoType(f, t) },
            onReset = { Repo.resetPhotoTypes() },
            onDismiss = { managingPhotoTypes = false },
        )
    }

    if (addingMethod) {
        TextInputDialog(
            title = "自定义处置方式",
            label = "处置方式名称",
            initial = "",
            onConfirm = { m ->
                Repo.addMethod(disease, m)
                method = m
                Repo.updateRecord(recordId) { it.copy(method = m) }
            },
            onDismiss = { addingMethod = false },
        )
    }

    if (managingMethods) {
        ManageListDialog(
            title = "管理处置方式（$disease）",
            itemLabel = "处置方式",
            items = methods,
            minItems = 0,
            onAdd = { Repo.addMethod(disease, it) },
            onRename = { old, newVal ->
                Repo.renameMethod(disease, old, newVal)
                if (method == old) {
                    method = newVal
                    Repo.updateRecord(recordId) { it.copy(method = newVal) }
                }
            },
            onDelete = { Repo.deleteMethod(disease, it) },
            onMove = { f, t -> Repo.moveMethod(disease, f, t) },
            onReset = { Repo.resetMethods(disease) },
            onDismiss = { managingMethods = false },
        )
    }

    if (locating) {
        BusyDialog("正在获取 GPS 卫星定位…", onCancel = {
            cancelLocate?.invoke()
            cancelLocate = null
            locating = false
        })
    }
    if (importing) BusyDialog("正在导入照片…")

    val viewingPhoto = viewingPhotoId?.let { id -> activePhotos.find { it.id == id } }
    viewingPhoto?.let { p ->
        PhotoViewer(
            photo = p,
            photoTypes = (photoTypes + p.type).distinct(),
            onChangeType = { newType -> Repo.changePhotoType(recordId, p.id, newType) },
            onDismiss = { viewingPhotoId = null },
        )
    }

    deletingPhoto?.let { p ->
        ConfirmDialog(
            "删除照片",
            "确定删除这张「${p.type}」照片？",
            onConfirm = { Repo.deletePhoto(recordId, p.id) },
            onDismiss = { deletingPhoto = null },
        )
    }
}

@Composable
private fun AddPhotoDialog(
    photoTypes: List<String>,
    defaultType: String,
    onManageTypes: () -> Unit,
    onCamera: (String) -> Unit,
    onGallery: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var type by remember(photoTypes, defaultType) { mutableStateOf(defaultType) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("选择照片类型", modifier = Modifier.weight(1f))
                TextButton(onClick = onManageTypes) { Text("管理类型") }
            }
        },
        text = {
            Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                photoTypes.forEach { t ->
                    Row(
                        Modifier.fillMaxWidth().clickable { type = t }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = type == t, onClick = { type = t })
                        Text("${t}照片", style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onDismiss(); onCamera(type) }) { Text("拍照") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text("取消") }
                TextButton(onClick = { onDismiss(); onGallery(type) }) { Text("从相册选") }
            }
        },
    )
}

@Composable
private fun PhotoThumb(p: Photo, onClick: () -> Unit, onDelete: () -> Unit) {
    Box(Modifier.size(104.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick)) {
        AsyncImage(
            model = Repo.displayPhotoFile(p),
            contentDescription = p.type,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().background(Color(0xFFE0E0E0)),
        )
        if (SyncManager.canDelete(p.uploadedBy)) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(4.dp).size(28.dp).clip(CircleShape)
                    .background(Color(0x99000000)).clickable(onClick = onDelete),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Close, contentDescription = "删除", tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
        if (p.uploadedBy.isNotBlank()) {
            Text(
                "拍摄：${p.uploadedBy}",
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Color(0xAA000000)).padding(horizontal = 4.dp, vertical = 2.dp),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PhotoViewer(
    photo: Photo,
    photoTypes: List<String>,
    onChangeType: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var pickingType by remember { mutableStateOf(false) }
    var loadingFull by remember { mutableStateOf(false) }
    var reloadTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(photo.id) {
        if (!Repo.photoFile(photo).exists() && SyncManager.isLoggedIn) {
            loadingFull = true
            SyncManager.ensurePhotoFile(photo)
            loadingFull = false
            reloadTick++
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val imgFile = remember(photo.id, reloadTick) { Repo.displayPhotoFile(photo) }
            AsyncImage(
                model = imgFile,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().clickable(onClick = onDismiss),
            )
            if (loadingFull) {
                CircularProgressIndicator(
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            Column(
                Modifier.align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color(0xB3000000))
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val upText = if (photo.uploadedBy.isNotBlank()) " · 拍摄人：${photo.uploadedBy}" else ""
                Text("${photo.type}照片　${fmtTime(photo.takenAt)}$upText", color = Color.White)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(
                        onClick = { pickingType = true },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    ) {
                        Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("修改类型")
                    }
                    Button(onClick = onDismiss) { Text("关闭") }
                }
            }
        }
    }

    if (pickingType) {
        var selected by remember(photo.type) { mutableStateOf(photo.type) }
        AlertDialog(
            onDismissRequest = { pickingType = false },
            title = { Text("修改照片类型") },
            text = {
                Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                    photoTypes.forEach { t ->
                        Row(
                            Modifier.fillMaxWidth().clickable { selected = t }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected == t, onClick = { selected = t })
                            Text("${t}照片", style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    onChangeType(selected)
                    pickingType = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { pickingType = false }) { Text("取消") } },
        )
    }
}
