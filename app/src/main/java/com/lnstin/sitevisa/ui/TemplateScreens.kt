@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.lnstin.sitevisa.ui

import android.widget.Toast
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lnstin.sitevisa.data.Dict
import com.lnstin.sitevisa.data.Repo

private val tmplListPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 92.dp)

private val ASPHALT_KEYWORDS = listOf("沥青", "铣刨", "透层", "粘层", "封层", "微表处", "灌缝", "防水粘结")

@Composable
fun ProjectTypePickerScreen(
    nav: Nav,
    projectId: String,
    initialTab: Int = 0,
    isNewProject: Boolean = false,
) {
    val project = Repo.project(projectId)
    if (project == null) {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val ctx = LocalContext.current
    var tab by remember { mutableIntStateOf(initialTab.coerceIn(0, 1)) }

    val visaTypes = Repo.visaTypes()
    val allProcesses = Repo.processes()

    // key = "$visaType\u0001$disease"
    val pickedDiseases = remember(projectId) {
        mutableStateMapOf<String, Boolean>().apply {
            val initMap = project.selectedDiseases.orEmpty()
            initMap.forEach { (vt, list) ->
                list.forEach { d -> put("$vt\u0001$d", true) }
            }
        }
    }
    val pickedProcesses = remember(projectId) {
        mutableStateMapOf<String, Boolean>().apply {
            project.selectedProcesses.orEmpty().forEach { p -> put(p, true) }
        }
    }

    var addingDiseaseForVt by remember { mutableStateOf<String?>(null) }
    var addingProcess by remember { mutableStateOf(false) }

    val selectedDisCount = pickedDiseases.count { it.value }
    val selectedProcCount = pickedProcesses.count { it.value }

    fun saveSelection() {
        val disMap = mutableMapOf<String, MutableList<String>>()
        for (vt in visaTypes) {
            val tList = Repo.diseasesFor(vt)
            val chosen = tList.filter { pickedDiseases["$vt\u0001$it"] == true }
            if (chosen.isNotEmpty()) disMap[vt] = chosen.toMutableList()
        }
        // 保留自定义不在当前模板列表中的已勾选项
        pickedDiseases.filter { it.value }.keys.forEach { k ->
            val parts = k.split("\u0001")
            if (parts.size == 2) {
                val list = disMap.getOrPut(parts[0]) { mutableListOf() }
                if (parts[1] !in list) list.add(parts[1])
            }
        }
        val procList = (allProcesses.filter { pickedProcesses[it] == true } +
            pickedProcesses.filter { it.value }.keys.filter { it !in allProcesses }).distinct()

        Repo.updateProjectTypes(projectId, disMap, procList)
        Toast.makeText(ctx, "已保存项目类型（病害 $selectedDisCount 项，工序 $selectedProcCount 项）", Toast.LENGTH_SHORT).show()
        if (isNewProject) {
            nav.openWorkspace(projectId)
        } else {
            nav.back()
        }
    }

    Scaffold(
        topBar = {
            AppBar(
                if (isNewProject) "选取本项目类型" else "调整项目类型",
                project.name,
                onBack = {
                    if (isNewProject) nav.openWorkspace(projectId) else nav.back()
                },
                actions = {
                    TextButton(
                        onClick = { nav.go(Screen.TemplateLibrary(tab)) },
                        colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF1565C0)),
                    ) { Text("管理模板库") }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 4.dp, shadowElevation = 6.dp) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "已选 $selectedDisCount 项病害 · $selectedProcCount 项工序",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "仅勾选的类型会在本项目中展示，随时可增减",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(onClick = { saveSelection() }) {
                        Text(if (isNewProject) "完成进入项目" else "保存配置")
                    }
                }
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("病害类型 ($selectedDisCount)") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("工序工艺 ($selectedProcCount)") })
            }

            if (tab == 0) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(visaTypes, key = { _, vt -> vt }) { _, vt ->
                        val diseases = Repo.diseasesFor(vt)
                        val groupPickedCount = diseases.count { pickedDiseases["$vt\u0001$it"] == true }
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "$vt ($groupPickedCount/${diseases.size})",
                                        Modifier.weight(1f),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    TextButton(onClick = {
                                        diseases.forEach { d -> pickedDiseases["$vt\u0001$d"] = true }
                                    }) { Text("全选") }
                                    TextButton(onClick = {
                                        diseases.forEach { d -> pickedDiseases["$vt\u0001$d"] = false }
                                    }) { Text("清空") }
                                }
                                if (diseases.isEmpty()) {
                                    Text("该分类暂无模板项", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                } else {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        diseases.forEach { d ->
                                            val key = "$vt\u0001$d"
                                            val checked = pickedDiseases[key] == true
                                            FilterChip(
                                                selected = checked,
                                                onClick = { pickedDiseases[key] = !checked },
                                                label = { Text("$d (${Repo.unitOf(d)})") },
                                            )
                                        }
                                    }
                                }
                                TextButton(onClick = { addingDiseaseForVt = vt }) {
                                    Icon(Icons.Filled.Add, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("新增「$vt」模板项并选用")
                                }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    item(key = "__proc_quick_bar__") {
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedButton(onClick = {
                                allProcesses.forEach { p ->
                                    if (ASPHALT_KEYWORDS.any { p.contains(it) }) pickedProcesses[p] = true
                                }
                            }) { Text("选沥青工序") }
                            OutlinedButton(onClick = {
                                allProcesses.forEach { pickedProcesses[it] = true }
                            }) { Text("全选") }
                            TextButton(onClick = {
                                allProcesses.forEach { pickedProcesses[it] = false }
                            }) { Text("清空") }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { addingProcess = true }) {
                                Icon(Icons.Filled.Add, null, Modifier.size(16.dp))
                                Text("新增模板")
                            }
                        }
                    }
                    itemsIndexed(allProcesses, key = { _, p -> p }) { idx, p ->
                        val checked = pickedProcesses[p] == true
                        Card(
                            Modifier.fillMaxWidth().clickable { pickedProcesses[p] = !checked },
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = checked, onCheckedChange = { pickedProcesses[p] = it })
                                Text("${idx + 1}. $p", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            }
        }
    }

    addingDiseaseForVt?.let { vt ->
        TemplateDiseaseEditDialog(
            initialName = null,
            initialLabel = "工程量",
            initialUnit = "㎡",
            onConfirm = { name, label, unit ->
                Repo.addDiseaseType(vt, name, label, unit)
                pickedDiseases["$vt\u0001$name"] = true
            },
            onDismiss = { addingDiseaseForVt = null },
        )
    }

    if (addingProcess) {
        TextInputDialog(
            title = "新增工序工艺模板",
            label = "工序名称",
            initial = "",
            onConfirm = { name ->
                val trimmed = name.trim()
                if (trimmed.isNotEmpty()) {
                    Repo.addProcessType(trimmed)
                    pickedProcesses[trimmed] = true
                }
            },
            onDismiss = { addingProcess = false },
        )
    }
}

@Composable
fun TemplateLibraryScreen(nav: Nav, initialTab: Int = 0) {
    val ctx = LocalContext.current
    var tab by remember { mutableIntStateOf(initialTab.coerceIn(0, 1)) }
    val visaTypes = Repo.visaTypes()
    var selectedVt by remember(visaTypes) {
        mutableStateOf(visaTypes.firstOrNull() ?: Dict.DEFAULT_VISA_TYPE)
    }
    if (selectedVt !in visaTypes && visaTypes.isNotEmpty()) {
        selectedVt = visaTypes.first()
    }

    var manageVisaCats by remember { mutableStateOf(false) }
    var manageVisaPhotoTypes by remember { mutableStateOf(false) }
    var addingDisease by remember { mutableStateOf(false) }
    var editingDisease by remember { mutableStateOf<String?>(null) }
    var deletingDisease by remember { mutableStateOf<String?>(null) }
    var editingMethodsFor by remember { mutableStateOf<String?>(null) }
    var confirmResetDiseases by remember { mutableStateOf(false) }

    var addingProcess by remember { mutableStateOf(false) }
    var renamingProcess by remember { mutableStateOf<String?>(null) }
    var deletingProcess by remember { mutableStateOf<String?>(null) }
    var manageProcPhotoTypes by remember { mutableStateOf(false) }
    var confirmResetProcs by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            AppBar(
                "全局模板库管理",
                "新建或调整项目时从此处选取",
                onBack = { nav.back() },
                actions = {
                    IconButton(onClick = {
                        if (tab == 0) manageVisaPhotoTypes = true else manageProcPhotoTypes = true
                    }) {
                        Icon(Icons.Filled.Settings, contentDescription = "照片类型模板", tint = Color(0xFF1E293B))
                    }
                    Box {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "更多", tint = Color(0xFF1E293B))
                        }
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            if (tab == 0) {
                                DropdownMenuItem(
                                    text = { Text("管理签证大类") },
                                    onClick = { showMenu = false; manageVisaCats = true },
                                )
                                DropdownMenuItem(
                                    text = { Text("管理签证照片类型") },
                                    onClick = { showMenu = false; manageVisaPhotoTypes = true },
                                )
                                DropdownMenuItem(
                                    text = { Text("恢复默认病害与工艺模板") },
                                    onClick = { showMenu = false; confirmResetDiseases = true },
                                )
                            } else {
                                DropdownMenuItem(
                                    text = { Text("管理工序照片类型") },
                                    onClick = { showMenu = false; manageProcPhotoTypes = true },
                                )
                                DropdownMenuItem(
                                    text = { Text("恢复默认工序模板（沥青优先）") },
                                    onClick = { showMenu = false; confirmResetProcs = true },
                                )
                            }
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { if (tab == 0) addingDisease = true else addingProcess = true },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text(if (tab == 0) "新增病害模板" else "新增工序模板") },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("病害与处置工艺") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("施工工序模板") })
            }

            if (tab == 0) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    visaTypes.forEach { vt ->
                        FilterChip(
                            selected = selectedVt == vt,
                            onClick = { selectedVt = vt },
                            label = { Text("$vt (${Repo.diseasesFor(vt).size})") },
                        )
                    }
                    OutlinedButton(onClick = { manageVisaCats = true }) { Text("管理大类") }
                }
                HorizontalDivider()

                val diseases = Repo.diseasesFor(selectedVt)
                if (diseases.isEmpty()) {
                    Box(Modifier.fillMaxSize()) {
                        EmptyHint("当前大类暂无病害模板，点击右下角新增")
                    }
                } else {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = tmplListPadding,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(diseases, key = { _, d -> d }) { idx, d ->
                            val methods = Repo.methodsFor(d)
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text("${idx + 1}. $d", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                            Text(
                                                "计量：${Repo.quantityLabel(d)}（${Repo.unitOf(d)}）",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        IconButton(onClick = { Repo.moveDiseaseType(selectedVt, idx, idx - 1) }, enabled = idx > 0, modifier = Modifier.size(32.dp)) {
                                            Icon(Icons.Filled.KeyboardArrowUp, "上移", modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(onClick = { Repo.moveDiseaseType(selectedVt, idx, idx + 1) }, enabled = idx < diseases.lastIndex, modifier = Modifier.size(32.dp)) {
                                            Icon(Icons.Filled.KeyboardArrowDown, "下移", modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(onClick = { editingDisease = d }, modifier = Modifier.size(32.dp)) {
                                            Icon(Icons.Filled.Edit, "编辑", modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(onClick = { deletingDisease = d }, modifier = Modifier.size(32.dp)) {
                                            Icon(Icons.Filled.Delete, "删除", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                    Row(
                                        Modifier.fillMaxWidth().clickable { editingMethodsFor = d }.padding(top = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            if (methods.isEmpty()) "处置工艺：点击添加预设处置方案"
                                            else "处置工艺（${methods.size}）：${methods.joinToString(" / ")}",
                                            Modifier.weight(1f),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        Text("配置工艺 >", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                val procs = Repo.processes()
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = tmplListPadding,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(procs, key = { _, p -> p }) { idx, p ->
                        Card(Modifier.fillMaxWidth()) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("${idx + 1}. $p", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                IconButton(onClick = { Repo.moveProcessType(p, -1) }, enabled = idx > 0, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Filled.KeyboardArrowUp, "上移", modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { Repo.moveProcessType(p, 1) }, enabled = idx < procs.lastIndex, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Filled.KeyboardArrowDown, "下移", modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { renamingProcess = p }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Filled.Edit, "改名", modifier = Modifier.size(18.dp))
                                }
                                IconButton(
                                    onClick = {
                                        if (procs.size <= 1) Toast.makeText(ctx, "至少保留 1 个工序模板", Toast.LENGTH_SHORT).show()
                                        else deletingProcess = p
                                    },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(Icons.Filled.Delete, "删除", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (manageVisaCats) {
        ManageListDialog(
            title = "管理签证大类模板",
            itemLabel = "签证大类",
            items = Repo.visaTypes(),
            minItems = 1,
            onAdd = { Repo.addVisaType(it) },
            onRename = { old, newVal ->
                Repo.renameVisaType(old, newVal)
                if (selectedVt == old) selectedVt = newVal.trim()
            },
            onDelete = { Repo.deleteVisaType(it) },
            onDismiss = { manageVisaCats = false },
        )
    }

    if (manageVisaPhotoTypes) {
        ManageListDialog(
            title = "管理签证照片类型模板",
            itemLabel = "照片类型",
            items = Repo.photoTypes(),
            minItems = 1,
            onAdd = { Repo.addPhotoType(it) },
            onRename = { old, newVal -> Repo.renamePhotoType(old, newVal) },
            onDelete = { Repo.deletePhotoType(it) },
            onMove = { from, to -> Repo.movePhotoType(from, to) },
            onReset = { Repo.resetPhotoTypes() },
            onDismiss = { manageVisaPhotoTypes = false },
        )
    }

    if (addingDisease) {
        TemplateDiseaseEditDialog(
            initialName = null,
            initialLabel = "工程量",
            initialUnit = "㎡",
            onConfirm = { name, label, unit -> Repo.addDiseaseType(selectedVt, name, label, unit) },
            onDismiss = { addingDisease = false },
        )
    }

    editingDisease?.let { oldName ->
        TemplateDiseaseEditDialog(
            initialName = oldName,
            initialLabel = Repo.quantityLabel(oldName),
            initialUnit = Repo.unitOf(oldName),
            onConfirm = { name, label, unit -> Repo.updateDiseaseType(selectedVt, oldName, name, label, unit) },
            onDismiss = { editingDisease = null },
        )
    }

    deletingDisease?.let { d ->
        ConfirmDialog(
            title = "删除病害模板",
            text = "确定从「$selectedVt」模板中移除「$d」？已创建的现场记录不会受影响。",
            onConfirm = { Repo.deleteDiseaseType(selectedVt, d) },
            onDismiss = { deletingDisease = null },
        )
    }

    editingMethodsFor?.let { d ->
        ManageListDialog(
            title = "「$d」处置工艺模板",
            itemLabel = "处置工艺",
            items = Repo.methodsFor(d),
            minItems = 0,
            onAdd = { Repo.addMethod(d, it) },
            onRename = { old, newVal -> Repo.renameMethod(d, old, newVal) },
            onDelete = { Repo.deleteMethod(d, it) },
            onMove = { from, to -> Repo.moveMethod(d, from, to) },
            onReset = { Repo.resetMethods(d) },
            onDismiss = { editingMethodsFor = null },
        )
    }

    if (confirmResetDiseases) {
        ConfirmDialog(
            title = "恢复默认病害模板",
            text = "确定恢复内置的 4 大类签证、病害及处置工艺模板？已有项目记录不受影响。",
            onConfirm = {
                Repo.resetDiseaseTemplates()
                Toast.makeText(ctx, "已恢复默认病害与工艺模板", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { confirmResetDiseases = false },
        )
    }

    if (addingProcess) {
        TextInputDialog(
            title = "新增工序工艺模板",
            label = "工序名称",
            initial = "",
            onConfirm = { Repo.addProcessType(it) },
            onDismiss = { addingProcess = false },
        )
    }

    renamingProcess?.let { oldName ->
        TextInputDialog(
            title = "修改工序模板名称",
            label = "工序名称",
            initial = oldName,
            onConfirm = { Repo.renameProcessType(oldName, it) },
            onDismiss = { renamingProcess = null },
        )
    }

    deletingProcess?.let { p ->
        ConfirmDialog(
            title = "删除工序模板",
            text = "确定从工序模板库中移除「$p」？已有的工序照片记录不会丢失。",
            onConfirm = { Repo.deleteProcessType(p) },
            onDismiss = { deletingProcess = null },
        )
    }

    if (manageProcPhotoTypes) {
        val types = Repo.processPhotoTypes()
        var newType by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { manageProcPhotoTypes = false },
            title = { Text("管理工序照片类型模板") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    types.forEachIndexed { idx, t ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(t, Modifier.weight(1f))
                            IconButton(onClick = { Repo.moveProcessPhotoType(t, -1) }, enabled = idx > 0) {
                                Icon(Icons.Filled.KeyboardArrowUp, "上移")
                            }
                            IconButton(onClick = { Repo.moveProcessPhotoType(t, 1) }, enabled = idx < types.lastIndex) {
                                Icon(Icons.Filled.KeyboardArrowDown, "下移")
                            }
                            IconButton(onClick = { Repo.deleteProcessPhotoType(t) }, enabled = types.size > 1) {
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
            confirmButton = { TextButton(onClick = { manageProcPhotoTypes = false }) { Text("完成") } },
        )
    }

    if (confirmResetProcs) {
        ConfirmDialog(
            title = "恢复默认工序模板",
            text = "确定恢复内置工序模板（沥青路面相关工序排前）？",
            onConfirm = {
                Repo.resetProcessTypes()
                Toast.makeText(ctx, "已恢复默认工序模板", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { confirmResetProcs = false },
        )
    }
}

@Composable
internal fun TemplateDiseaseEditDialog(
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
        title = { Text(if (initialName == null) "新增病害类型模板" else "编辑病害类型模板") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("病害/项目名称（必填）") },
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
