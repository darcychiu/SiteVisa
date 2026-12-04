@file:OptIn(ExperimentalMaterial3Api::class)

package com.lnstin.sitevisa.ui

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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.lnstin.sitevisa.util.Chainage
import com.lnstin.sitevisa.util.fmtNum
import com.lnstin.sitevisa.util.fmtTime
import com.lnstin.sitevisa.util.totalQuantity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ======================= 记录列表 + 生成 Word =======================
@Composable
fun RecordsScreen(nav: Nav, sectionId: String, visaType: String, disease: String) {
    val section = Repo.section(sectionId)
    val project = section?.let { Repo.project(it.projectId) }
    if (section == null || project == null) {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val records = Repo.recordsOf(sectionId, visaType, disease)
    var exporting by remember { mutableStateOf(false) }
    var exportResult by remember { mutableStateOf<ExportResult?>(null) }
    var deleting by remember { mutableStateOf<Record?>(null) }

    fun doExport() {
        val valid = records.filter { Chainage.parse(it.chainage) != null || it.photos.isNotEmpty() }
        if (valid.isEmpty()) {
            Toast.makeText(ctx, "没有可导出的记录", Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch {
            exporting = true
            try {
                exportResult = withContext(Dispatchers.IO) {
                    DocxExporter.export(ctx, project, section, visaType, disease, valid)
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
            AppBar(disease, "${section.title} · $visaType", onBack = { nav.back() }, actions = {
                TextButton(
                    onClick = { doExport() },
                    enabled = records.isNotEmpty() && !exporting,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = Color.White,
                        disabledContentColor = Color.White.copy(alpha = 0.5f),
                    ),
                ) { Text("生成Word") }
            })
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    val id = Repo.createRecord(sectionId, visaType, disease, section.direction)
                    nav.go(Screen.EditRecord(id))
                },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("新建记录") },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            val total = totalQuantity(records)
            Surface(color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
                Text(
                    "共 ${records.size} 条" +
                        (if (total != null) "　合计${Dict.quantityLabel(disease)} ${fmtNum(total)} ${Dict.unitOf(disease)}" else ""),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (records.isEmpty()) {
                EmptyHint("暂无记录\n点击右下角「新建记录」开始录入")
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(records, key = { _, r -> r.id }) { i, r ->
                        RecordCard(i + 1, r, onClick = { nav.go(Screen.EditRecord(r.id)) }, onDelete = { deleting = r })
                    }
                }
            }
        }
    }

    if (exporting) BusyDialog("正在生成 Word 文档…")
    exportResult?.let { ExportResultDialog(it) { exportResult = null } }
    deleting?.let { r ->
        ConfirmDialog(
            "删除记录",
            "确定删除 ${r.direction} ${Chainage.display(r.chainage)} 的记录及其照片？",
            onConfirm = { Repo.deleteRecord(r.id) },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
private fun RecordCard(index: Int, r: Record, onClick: () -> Unit, onDelete: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 12.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(32.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) { Text("$index", color = Color.White, style = MaterialTheme.typography.labelLarge) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "${r.direction} ${Chainage.display(r.chainage)}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                val detail = listOf(
                    if (r.quantity.isNotBlank()) "${Dict.quantityLabel(r.diseaseType)} ${r.quantity}${Dict.unitOf(r.diseaseType)}" else "",
                    r.method,
                ).filter { it.isNotBlank() }.joinToString(" · ")
                if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Dict.photoTypes.forEach { t ->
                        val n = r.photos.count { it.type == t }
                        Text(
                            "$t $n",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (n == 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, contentDescription = "删除") }
        }
    }
}

@Composable
private fun ExportResultDialog(r: ExportResult, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Word 已生成") },
        text = { Text("共 ${r.count} 条记录，已保存到：\n${r.savedLocation}") },
        confirmButton = { TextButton(onClick = { DocxExporter.share(ctx, r.file) }) { Text("分享") } },
        dismissButton = {
            Row {
                TextButton(onClick = { DocxExporter.open(ctx, r.file) }) { Text("打开") }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        },
    )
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

    var chainage by remember(recordId) { mutableStateOf(record.chainage) }
    var quantity by remember(recordId) { mutableStateOf(record.quantity) }
    var method by remember(recordId) { mutableStateOf(record.method) }
    var remark by remember(recordId) { mutableStateOf(record.remark) }
    var chainageError by remember(recordId) { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<Photo?>(null) }
    var deletingPhoto by remember { mutableStateOf<Photo?>(null) }
    var importing by remember { mutableStateOf(false) }
    var galleryType by rememberSaveable { mutableStateOf(Dict.photoTypes[0]) }

    val exit: () -> Unit = {
        if (Repo.record(recordId)?.isBlank() == true) Repo.deleteRecord(recordId)
        nav.back()
    }
    BackHandler { exit() }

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
        val missing = Dict.photoTypes.filter { t -> r.photos.none { it.type == t } }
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
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("线路方向", style = MaterialTheme.typography.labelLarge)
            DirectionSelector(record.direction) { d -> Repo.updateRecord(recordId) { it.copy(direction = d) } }

            OutlinedTextField(
                value = chainage,
                onValueChange = { v ->
                    chainage = v
                    chainageError = false
                    Repo.updateRecord(recordId) { it.copy(chainage = v.trim()) }
                },
                label = { Text("里程桩号（米）") },
                placeholder = { Text("如 14052.089") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                isError = chainageError || (chainage.isNotBlank() && parsed == null),
                supportingText = {
                    when {
                        chainage.isBlank() -> Text(if (chainageError) "请输入桩号" else "输入米数，自动转换为 K 桩号")
                        parsed == null -> Text("格式不正确")
                        else -> Text(
                            "→ ${record.direction} ${Chainage.format(parsed)}" +
                                (if (outOfRange) "（不在本段落 ${section?.title} 范围内）" else ""),
                            color = if (outOfRange) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = quantity,
                onValueChange = { v ->
                    quantity = v
                    Repo.updateRecord(recordId) { it.copy(quantity = v.trim()) }
                },
                label = { Text("${Dict.quantityLabel(disease)}（${Dict.unitOf(disease)}，可选）") },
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
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Dict.methods(disease).forEach { m ->
                    AssistChip(onClick = {
                        method = m
                        Repo.updateRecord(recordId) { it.copy(method = m) }
                    }, label = { Text(m) })
                }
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
                    "现场照片（${record.photos.size}）",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = { showAdd = true }) {
                    Icon(Icons.Filled.Add, null)
                    Spacer(Modifier.width(4.dp))
                    Text("添加照片")
                }
            }

            Dict.photoTypes.forEach { t ->
                val list = record.photos.filter { it.type == t }
                Text(
                    "${t}照片（${list.size}）",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (list.isEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
                if (list.isEmpty()) {
                    Text("暂无", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        list.forEach { p ->
                            PhotoThumb(p, onClick = { viewing = p }, onDelete = { deletingPhoto = p })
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
        val default = Dict.photoTypes.firstOrNull { t -> record.photos.none { it.type == t } } ?: galleryType
        AddPhotoDialog(
            defaultType = default,
            onCamera = { type ->
                galleryType = type
                val uri = Repo.beginCapture(recordId, type)
                try {
                    camera.launch(uri)
                } catch (e: ActivityNotFoundException) {
                    Repo.finishCapture(false)
                    Toast.makeText(ctx, "未找到相机应用", Toast.LENGTH_SHORT).show()
                }
            },
            onGallery = { type ->
                galleryType = type
                gallery.launch("image/*")
            },
            onDismiss = { showAdd = false },
        )
    }
    if (importing) BusyDialog("正在导入照片…")
    viewing?.let { PhotoViewer(it) { viewing = null } }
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
    defaultType: String,
    onCamera: (String) -> Unit,
    onGallery: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var type by remember { mutableStateOf(defaultType) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择照片类型") },
        text = {
            Column {
                Dict.photoTypes.forEach { t ->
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
            model = Repo.photoFile(p),
            contentDescription = p.type,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().background(Color(0xFFE0E0E0)),
        )
        Box(
            Modifier.align(Alignment.TopEnd).padding(4.dp).size(28.dp).clip(CircleShape)
                .background(Color(0x99000000)).clickable(onClick = onDelete),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Close, contentDescription = "删除", tint = Color.White, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun PhotoViewer(p: Photo, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black).clickable(onClick = onDismiss)) {
            AsyncImage(
                model = Repo.photoFile(p),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
            Text(
                "${p.type}照片　${fmtTime(p.takenAt)}　（点击关闭）",
                color = Color.White,
                modifier = Modifier.align(Alignment.BottomCenter).padding(32.dp),
            )
        }
    }
}
