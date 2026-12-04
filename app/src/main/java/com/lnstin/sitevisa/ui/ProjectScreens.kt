@file:OptIn(ExperimentalMaterial3Api::class)

package com.lnstin.sitevisa.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.lnstin.sitevisa.data.Dict
import com.lnstin.sitevisa.data.Project
import com.lnstin.sitevisa.data.Repo
import com.lnstin.sitevisa.data.Section

private val listPadding = PaddingValues(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 96.dp)

// ======================= 项目列表 =======================
@Composable
fun ProjectsScreen(nav: Nav) {
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Project?>(null) }
    var deleting by remember { mutableStateOf<Project?>(null) }
    val projects = Repo.data.projects

    Scaffold(
        topBar = { AppBar("现场签证记录", "请选择项目") },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { adding = true },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("新建项目") },
            )
        },
    ) { pad ->
        if (projects.isEmpty()) {
            Column(Modifier.padding(pad)) { EmptyHint("暂无项目，点击右下角新建") }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(pad),
                contentPadding = listPadding,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(projects, key = { it.id }) { p ->
                    ItemCard(
                        title = p.name,
                        subtitle = "段落 ${Repo.sectionsOf(p.id).size} 个",
                        onClick = { nav.go(Screen.Sections(p.id)) },
                        onEdit = { editing = p },
                        onDelete = { deleting = p },
                    )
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
}

// ======================= 段落列表 =======================
@Composable
fun SectionsScreen(nav: Nav, projectId: String) {
    val project = Repo.project(projectId)
    if (project == null) {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Section?>(null) }
    var deleting by remember { mutableStateOf<Section?>(null) }
    val sections = Repo.sectionsOf(projectId)

    Scaffold(
        topBar = { AppBar("选择段落", project.name, onBack = { nav.back() }) },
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
                        subtitle = listOf("记录 ${Repo.countRecords(s.id)} 条", s.remark)
                            .filter { it.isNotBlank() }.joinToString(" · "),
                        onClick = { nav.go(Screen.VisaTypes(s.id)) },
                        onEdit = { editing = s },
                        onDelete = { deleting = s },
                    )
                }
            }
        }
    }

    if (adding) SectionDialog(projectId, null) { adding = false }
    editing?.let { s -> SectionDialog(projectId, s) { editing = null } }
    deleting?.let { s ->
        ConfirmDialog(
            "删除段落",
            "确定删除段落「${s.title}」及其下所有记录和照片？此操作不可恢复。",
            onConfirm = { Repo.deleteSection(s.id) },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
fun SectionDialog(projectId: String, initial: Section?, onDismiss: () -> Unit) {
    var direction by remember { mutableStateOf(initial?.direction ?: Dict.directions[0]) }
    var start by remember { mutableStateOf(initial?.startKm ?: "") }
    var end by remember { mutableStateOf(initial?.endKm ?: "") }
    var remark by remember { mutableStateOf(initial?.remark ?: "") }
    val valid = start.toDoubleOrNull() != null && end.toDoubleOrNull() != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新建段落" else "编辑段落") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("线路方向", style = MaterialTheme.typography.labelLarge)
                DirectionSelector(direction) { direction = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = start,
                        onValueChange = { start = it.trim() },
                        label = { Text("起点 K") },
                        placeholder = { Text("14") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                    Text("  ~  ")
                    OutlinedTextField(
                        value = end,
                        onValueChange = { end = it.trim() },
                        label = { Text("终点 K") },
                        placeholder = { Text("16") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    "段落名称：${direction}K${start}~K${end}",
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
                        Section(projectId = projectId, direction = direction, startKm = start, endKm = end, remark = remark.trim())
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

// ======================= 签证类型 =======================
@Composable
fun VisaTypesScreen(nav: Nav, sectionId: String) {
    val section = Repo.section(sectionId)
    if (section == null) {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    Scaffold(topBar = { AppBar("选择签证类型", section.title, onBack = { nav.back() }) }) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = listPadding,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(Dict.visaTypes) { v ->
                ItemCard(
                    title = v,
                    badge = "${Repo.countRecords(sectionId, v)} 条",
                    onClick = { nav.go(Screen.Diseases(sectionId, v)) },
                )
            }
        }
    }
}

// ======================= 病害类型 =======================
@Composable
fun DiseasesScreen(nav: Nav, sectionId: String, visaType: String) {
    val section = Repo.section(sectionId)
    if (section == null) {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    Scaffold(topBar = { AppBar("选择病害类型", "${section.title} · $visaType", onBack = { nav.back() }) }) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = listPadding,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(Dict.diseaseTypes) { d ->
                ItemCard(
                    title = d,
                    badge = "${Repo.countRecords(sectionId, visaType, d)} 条",
                    onClick = { nav.go(Screen.Records(sectionId, visaType, d)) },
                )
            }
        }
    }
}
