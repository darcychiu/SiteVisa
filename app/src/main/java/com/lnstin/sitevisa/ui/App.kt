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

sealed class Screen {
    data object Projects : Screen()
    data class VisaTypes(val projectId: String) : Screen()
    data class Sections(val projectId: String, val visaType: String) : Screen()
    data class Diseases(val sectionId: String, val visaType: String) : Screen()
    data class Records(val sectionId: String, val visaType: String, val disease: String) : Screen()
    data class EditRecord(val recordId: String) : Screen()
    data class Processes(val projectId: String) : Screen()
    data class ProcessRecords(val projectId: String, val processName: String) : Screen()
    data class EditProcessRecord(val recordId: String) : Screen()
    data class GpsTools(val projectId: String) : Screen()
    data object SyncSettings : Screen()

    fun encode(): String = when (this) {
        Projects -> "P"
        is VisaTypes -> listOf("V", projectId).joinToString(SEP)
        is Sections -> listOf("S", projectId, visaType).joinToString(SEP)
        is Diseases -> listOf("D", sectionId, visaType).joinToString(SEP)
        is Records -> listOf("R", sectionId, visaType, disease).joinToString(SEP)
        is EditRecord -> listOf("E", recordId).joinToString(SEP)
        is Processes -> listOf("PR", projectId).joinToString(SEP)
        is ProcessRecords -> listOf("PRR", projectId, processName).joinToString(SEP)
        is EditProcessRecord -> listOf("PRE", recordId).joinToString(SEP)
        is GpsTools -> listOf("G", projectId).joinToString(SEP)
        SyncSettings -> "Y"
    }

    companion object {
        const val SEP = "\u0001"

        fun decode(s: String): Screen {
            val p = s.split(SEP)
            return try {
                when (p[0]) {
                    "V" -> VisaTypes(p[1])
                    "S" -> Sections(p[1], p.getOrElse(2) { com.lnstin.sitevisa.data.Dict.DEFAULT_VISA_TYPE })
                    "D" -> Diseases(p[1], p[2])
                    "R" -> Records(p[1], p[2], p[3])
                    "E" -> EditRecord(p[1])
                    "PR" -> Processes(p[1])
                    "PRR" -> ProcessRecords(p[1], p[2])
                    "PRE" -> EditProcessRecord(p[1])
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
    fun go(s: Screen) {
        stack.add(s)
    }

    fun back() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    fun replace(s: Screen) {
        stack[stack.lastIndex] = s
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
            secondary = Color(0xFF00897B),
            primaryContainer = Color(0xFFD6E4FF),
        ),
        content = content,
    )
}

@Composable
fun App() {
    val stack = rememberSaveable(saver = StackSaver) { mutableStateListOf<Screen>(Screen.Projects) }
    val nav = remember(stack) { Nav(stack) }
    BackHandler(enabled = stack.size > 1) { nav.back() }

    when (val s = stack.last()) {
        Screen.Projects -> ProjectsScreen(nav)
        is Screen.VisaTypes -> VisaTypesScreen(nav, s.projectId)
        is Screen.Sections -> SectionsScreen(nav, s.projectId, s.visaType)
        is Screen.Diseases -> DiseasesScreen(nav, s.sectionId, s.visaType)
        is Screen.Records -> RecordsScreen(nav, s.sectionId, s.visaType, s.disease)
        is Screen.EditRecord -> EditRecordScreen(nav, s.recordId)
        is Screen.Processes -> ProcessesScreen(nav, s.projectId)
        is Screen.ProcessRecords -> ProcessRecordsScreen(nav, s.projectId, s.processName)
        is Screen.EditProcessRecord -> EditProcessRecordScreen(nav, s.recordId)
        is Screen.GpsTools -> GpsToolsScreen(nav, s.projectId)
        Screen.SyncSettings -> SyncSettingsScreen(nav)
    }
}
