package com.lnstin.sitevisa.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.graphics.Color
import com.lnstin.sitevisa.data.Repo

sealed class Screen {
    data object Projects : Screen()
    data class Workspace(val projectId: String, val initialTab: Int = 0) : Screen()
    data class Sections(val projectId: String, val visaType: String) : Screen()
    data class SectionRecords(val sectionId: String, val visaType: String, val initialDisease: String = "") : Screen()
    data class EditRecord(val recordId: String) : Screen()
    data class ProcessRecords(val projectId: String, val processName: String) : Screen()
    data class EditProcessRecord(val recordId: String) : Screen()
    data class ProjectTypePicker(val projectId: String, val initialTab: Int = 0, val isNewProject: Boolean = false) : Screen()
    data class TemplateLibrary(val initialTab: Int = 0) : Screen()
    data class GpsTools(val projectId: String) : Screen()
    data object SyncSettings : Screen()

    fun encode(): String = when (this) {
        Projects -> "P"
        is Workspace -> listOf("W", projectId, initialTab.toString()).joinToString(SEP)
        is Sections -> listOf("S", projectId, visaType).joinToString(SEP)
        is SectionRecords -> listOf("SR", sectionId, visaType, initialDisease).joinToString(SEP)
        is EditRecord -> listOf("E", recordId).joinToString(SEP)
        is ProcessRecords -> listOf("PRR", projectId, processName).joinToString(SEP)
        is EditProcessRecord -> listOf("PRE", recordId).joinToString(SEP)
        is ProjectTypePicker -> listOf("PTP", projectId, initialTab.toString(), if (isNewProject) "1" else "0").joinToString(SEP)
        is TemplateLibrary -> listOf("TL", initialTab.toString()).joinToString(SEP)
        is GpsTools -> listOf("G", projectId).joinToString(SEP)
        SyncSettings -> "Y"
    }

    companion object {
        const val SEP = "\u0001"

        fun decode(s: String): Screen {
            val p = s.split(SEP)
            return try {
                when (p[0]) {
                    "W" -> Workspace(p[1], p.getOrNull(2)?.toIntOrNull() ?: 0)
                    "V" -> Workspace(p[1], 0)
                    "PR" -> Workspace(p[1], 1)
                    "S" -> Sections(p[1], p.getOrElse(2) { com.lnstin.sitevisa.data.Dict.DEFAULT_VISA_TYPE })
                    "SR" -> SectionRecords(p[1], p[2], p.getOrElse(3) { "" })
                    "D" -> SectionRecords(p[1], p[2])
                    "R" -> SectionRecords(p[1], p[2], p.getOrElse(3) { "" })
                    "E" -> EditRecord(p[1])
                    "PRR" -> ProcessRecords(p[1], p[2])
                    "PRE" -> EditProcessRecord(p[1])
                    "PTP" -> ProjectTypePicker(p[1], p.getOrNull(2)?.toIntOrNull() ?: 0, p.getOrNull(3) == "1")
                    "TL" -> TemplateLibrary(p.getOrNull(1)?.toIntOrNull() ?: 0)
                    "G" -> GpsTools(p[1])
                    "Y" -> SyncSettings
                    else -> Projects
                }
            } catch (e: IndexOutOfBoundsException) {
                Projects
            }
        }
    }
}

class Nav(private val stack: SnapshotStateList<Screen>) {
    val canGoBack: Boolean get() = stack.size > 1

    fun go(s: Screen) {
        stack.add(s)
    }

    fun back() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    fun replace(s: Screen) {
        stack[stack.lastIndex] = s
    }

    fun openWorkspace(projectId: String, tab: Int = 0) {
        Repo.setLastProjectId(projectId)
        stack.clear()
        stack.add(Screen.Workspace(projectId, tab))
    }

    fun resetToProjects() {
        stack.clear()
        stack.add(Screen.Projects)
    }
}

private val StackSaver = Saver<SnapshotStateList<Screen>, ArrayList<String>>(
    save = { st -> ArrayList(st.map { it.encode() }) },
    restore = { list -> mutableStateListOf<Screen>().also { st -> st.addAll(list.map { Screen.decode(it) }) } },
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Color(0xFF1565C0),
            onPrimary = Color.White,
            secondary = Color(0xFF0F766E),
            onSecondary = Color.White,
            primaryContainer = Color(0xFFE8F0FE),
            onPrimaryContainer = Color(0xFF1565C0),
            background = Color(0xFFF5F7FA),
            onBackground = Color(0xFF0F172A),
            surface = Color(0xFFFFFFFF),
            onSurface = Color(0xFF0F172A),
            surfaceVariant = Color(0xFFF1F5F9),
            onSurfaceVariant = Color(0xFF64748B),
            outline = Color(0xFFE2E8F0),
            outlineVariant = Color(0xFFE2E8F0),
        ),
        content = content,
    )
}

@Composable
fun App() {
    val stack = rememberSaveable(saver = StackSaver) {
        val defaultProjId = Repo.defaultOpenProjectId()
        if (defaultProjId != null) {
            mutableStateListOf<Screen>(Screen.Workspace(defaultProjId))
        } else {
            mutableStateListOf<Screen>(Screen.Projects)
        }
    }
    val nav = remember(stack) { Nav(stack) }
    BackHandler(enabled = stack.size > 1) { nav.back() }

    when (val s = stack.last()) {
        Screen.Projects -> ProjectsScreen(nav)
        is Screen.Workspace -> ProjectWorkspaceScreen(nav, s.projectId, s.initialTab)
        is Screen.Sections -> SectionsScreen(nav, s.projectId, s.visaType)
        is Screen.SectionRecords -> SectionRecordsScreen(nav, s.sectionId, s.visaType, s.initialDisease)
        is Screen.EditRecord -> EditRecordScreen(nav, s.recordId)
        is Screen.ProcessRecords -> ProcessRecordsScreen(nav, s.projectId, s.processName)
        is Screen.EditProcessRecord -> EditProcessRecordScreen(nav, s.recordId)
        is Screen.ProjectTypePicker -> ProjectTypePickerScreen(nav, s.projectId, s.initialTab, s.isNewProject)
        is Screen.TemplateLibrary -> TemplateLibraryScreen(nav, s.initialTab)
        is Screen.GpsTools -> GpsToolsScreen(nav, s.projectId)
        Screen.SyncSettings -> SyncSettingsScreen(nav)
    }
}
