package com.lnstin.sitevisa.data

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.google.gson.Gson
import com.lnstin.sitevisa.sync.RemotePhoto
import com.lnstin.sitevisa.sync.RemoteProcessRecord
import com.lnstin.sitevisa.sync.RemoteRecord
import com.lnstin.sitevisa.sync.SyncManager
import com.lnstin.sitevisa.util.Chainage
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/** 本地数据仓库：JSON 文件 + 照片/缩略图目录，支持单机使用与联网多人增量合并 */
object Repo {
    private val gson = Gson()
    private var initialized = false
    private lateinit var dataFile: File
    private lateinit var prefs: SharedPreferences
    private lateinit var appCtx: Context

    lateinit var photoDir: File
        private set
    lateinit var thumbDir: File
        private set

    var data by mutableStateOf(AppData())
        private set

    fun init(ctx: Context) {
        if (!initialized) {
            appCtx = ctx.applicationContext
            dataFile = File(appCtx.filesDir, "data.json")
            photoDir = File(appCtx.filesDir, "photos").apply { mkdirs() }
            thumbDir = File(appCtx.filesDir, "thumbs").apply { mkdirs() }
            prefs = appCtx.getSharedPreferences("repo", Context.MODE_PRIVATE)
            SyncManager.init(appCtx)
            data = load()
            var needSave = false
            if (data.presetVersion < Dict.PRESET_VERSION) {
                data = data.copy(presetVersion = Dict.PRESET_VERSION)
                needSave = true
            }
            if (data.projects.none { it.deletedAt == null }) {
                data = data.copy(
                    projects = data.projects + Project(name = Dict.DEFAULT_PROJECT, dirty = false)
                )
                needSave = true
            }
            if (needSave) save()
            initialized = true
        }
        recoverPendingCapture()
    }

    @Suppress("SENSELESS_COMPARISON", "UNNECESSARY_SAFE_CALL")
    private fun load(): AppData {
        if (!dataFile.exists()) return AppData()
        return try {
            val d = gson.fromJson(dataFile.readText(), AppData::class.java) ?: AppData()
            val vTypes = d.visaTypes?.filter { it.isNotBlank() }?.distinct().orEmpty()
            val pTypes = d.photoTypes?.filter { it.isNotBlank() }?.distinct().orEmpty()
            val rawDiseases = d.diseasesByVisaType ?: emptyMap()
            val mergedVisaTypes = if (d.presetVersion < Dict.PRESET_VERSION) {
                (vTypes + Dict.defaultVisaTypes).distinct()
            } else {
                vTypes.ifEmpty { Dict.defaultVisaTypes }
            }
            val mergedDiseases = if (d.presetVersion < Dict.PRESET_VERSION) {
                rawDiseases.mapValues { (vt, list) ->
                    val extra = Dict.defaultDiseasesFor(vt)
                    if (extra.isEmpty()) list else (list + extra).distinct()
                }
            } else {
                rawDiseases
            }
            val rawProjects = (d.projects ?: emptyList()).map { p ->
                p.copy(
                    createdBy = p.createdBy.orEmpty(),
                    updatedAt = if (p.updatedAt > 0L) p.updatedAt else p.createdAt,
                    updatedBy = p.updatedBy.orEmpty(),
                )
            }
            val rawRecords = (d.records ?: emptyList()).map { r ->
                val phs = (r.photos ?: emptyList()).map { ph ->
                    val newT = migratePhotoTypeName(ph.type)
                    ph.copy(
                        type = newT,
                        uploadedBy = ph.uploadedBy.orEmpty(),
                        updatedAt = if (ph.updatedAt > 0L) ph.updatedAt else ph.takenAt,
                        dirty = ph.dirty || (newT != ph.type),
                    )
                }
                r.copy(
                    createdBy = r.createdBy.orEmpty(),
                    updatedBy = r.updatedBy.orEmpty(),
                    updatedAt = if (r.updatedAt > 0L) r.updatedAt else r.createdAt,
                    photos = phs,
                )
            }
            val rawSections = (d.sections ?: emptyList()).map { s ->
                val vt = s.visaType.orEmpty()
                val fixedVt = if (vt.isNotBlank()) {
                    vt
                } else {
                    val recVisas = rawRecords.filter { it.sectionId == s.id && it.deletedAt == null }
                        .map { it.visaType }.filter { it.isNotBlank() }.distinct()
                    when (recVisas.size) {
                        0 -> Dict.DEFAULT_VISA_TYPE
                        1 -> recVisas[0]
                        else -> ""
                    }
                }
                s.copy(
                    visaType = fixedVt,
                    createdBy = s.createdBy.orEmpty(),
                    updatedBy = s.updatedBy.orEmpty(),
                    updatedAt = if (s.updatedAt > 0L) s.updatedAt else s.createdAt,
                )
            }
            val rawProcRecords = (d.processRecords ?: emptyList()).map { r ->
                r.copy(
                    createdBy = r.createdBy.orEmpty(),
                    updatedBy = r.updatedBy.orEmpty(),
                    updatedAt = if (r.updatedAt > 0L) r.updatedAt else r.createdAt,
                    photos = (r.photos ?: emptyList()).map { ph ->
                        ph.copy(
                            uploadedBy = ph.uploadedBy.orEmpty(),
                            updatedAt = if (ph.updatedAt > 0L) ph.updatedAt else ph.takenAt,
                        )
                    },
                )
            }
            val procTypes = (d.processTypes ?: emptyList()).ifEmpty { Dict.defaultProcesses }
            val procPhotoTypes = (d.processPhotoTypes ?: emptyList()).ifEmpty { Dict.defaultProcessPhotoTypes }
            AppData(
                presetVersion = d.presetVersion,
                projects = rawProjects,
                sections = rawSections,
                records = rawRecords,
                processRecords = rawProcRecords,
                visaTypes = mergedVisaTypes,
                diseasesByVisaType = mergedDiseases,
                diseaseSpecs = d.diseaseSpecs ?: emptyMap(),
                photoTypes = migratePhotoTypes(if (pTypes.isEmpty()) Dict.defaultPhotoTypes else pTypes).ifEmpty { Dict.defaultPhotoTypes },
                methodsByDisease = d.methodsByDisease ?: emptyMap(),
                processTypes = procTypes,
                processPhotoTypes = procPhotoTypes,
                gpsCalibrations = d.gpsCalibrations ?: emptyMap(),
                alignments = d.alignments ?: emptyMap(),
                configUpdatedAt = d.configUpdatedAt,
                configDirty = d.configDirty,
            )
        } catch (e: Exception) {
            runCatching { dataFile.copyTo(File(dataFile.parentFile, "data.broken.${System.currentTimeMillis()}.json"), true) }
            AppData()
        }
    }

    private fun migratePhotoTypeName(t: String): String = when (t) {
        "铣刨前", "处治前" -> "处置前"
        "铣刨后", "处治" -> "处置"
        else -> t
    }

    private fun migratePhotoTypes(list: List<String>): List<String> =
        list.map { migratePhotoTypeName(it) }.filter { it.isNotBlank() }.distinct()

    private fun save() {
        val tmp = File(dataFile.parentFile, "data.json.tmp")
        tmp.writeText(gson.toJson(data))
        if (!tmp.renameTo(dataFile)) {
            dataFile.delete()
            tmp.renameTo(dataFile)
        }
    }

    private fun update(triggerSync: Boolean = true, f: (AppData) -> AppData) {
        data = f(data)
        save()
        if (triggerSync) SyncManager.schedulePush()
    }

    private fun updateConfig(f: (AppData) -> AppData) = update { d ->
        f(d).copy(configUpdatedAt = System.currentTimeMillis(), configDirty = true)
    }

    // ---------------- 项目 ----------------
    fun activeProjects(): List<Project> =
        data.projects.filter { it.deletedAt == null }.sortedBy { it.createdAt }

    fun project(id: String): Project? = data.projects.find { it.id == id && it.deletedAt == null }

    fun lastProjectId(): String? = prefs.getString("last_project_id", null)

    fun setLastProjectId(id: String?) {
        prefs.edit().putString("last_project_id", id.orEmpty()).apply()
    }

    fun defaultOpenProjectId(): String? {
        val saved = lastProjectId()
        if (!saved.isNullOrBlank() && project(saved) != null) return saved
        return activeProjects().lastOrNull()?.id
    }

    fun addProject(name: String, typesConfigured: Boolean = true): Project {
        val now = System.currentTimeMillis()
        val u = SyncManager.currentUserName()
        val p = Project(
            name = name.trim(),
            typesConfigured = typesConfigured,
            selectedDiseases = if (typesConfigured) emptyMap() else null,
            selectedProcesses = if (typesConfigured) emptyList() else null,
            createdAt = now,
            createdBy = u,
            updatedAt = now,
            updatedBy = u,
            dirty = true,
        )
        update { it.copy(projects = it.projects + p) }
        setLastProjectId(p.id)
        return p
    }

    fun updateProjectTypes(
        projectId: String,
        selectedDiseases: Map<String, List<String>>,
        selectedProcesses: List<String>,
    ) {
        val now = System.currentTimeMillis()
        val u = SyncManager.currentUserName()
        val cleanedDis = selectedDiseases
            .mapValues { (_, list) -> list.map { it.trim() }.filter { it.isNotEmpty() }.distinct() }
            .filterValues { it.isNotEmpty() }
        val cleanedProc = selectedProcesses.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        update { d ->
            d.copy(projects = d.projects.map {
                if (it.id == projectId) {
                    it.copy(
                        typesConfigured = true,
                        selectedDiseases = cleanedDis,
                        selectedProcesses = cleanedProc,
                        updatedAt = now,
                        updatedBy = u,
                        dirty = true,
                    )
                } else it
            })
        }
    }

    fun renameProject(id: String, name: String) {
        val now = System.currentTimeMillis()
        val u = SyncManager.currentUserName()
        update { d ->
            d.copy(projects = d.projects.map {
                if (it.id == id) it.copy(name = name.trim(), updatedAt = now, updatedBy = u, dirty = true) else it
            })
        }
    }

    fun deleteProject(id: String) {
        val now = System.currentTimeMillis()
        val u = SyncManager.currentUserName()
        val secIds = data.sections.filter { it.projectId == id && it.deletedAt == null }.map { it.id }.toSet()
        softDeleteRecordsWhere(now, u) { it.sectionId in secIds }
        update { d ->
            val pRecs = d.processRecords.map { pr ->
                if (pr.projectId == id && pr.deletedAt == null) {
                    pr.copy(
                        deletedAt = now, updatedAt = now, updatedBy = u, dirty = true,
                        photos = pr.photos.map { ph ->
                            if (ph.deletedAt == null) ph.copy(deletedAt = now, updatedAt = now, dirty = true) else ph
                        },
                    )
                } else pr
            }
            d.copy(
                projects = d.projects.map {
                    if (it.id == id) it.copy(deletedAt = now, updatedAt = now, updatedBy = u, dirty = true) else it
                },
                sections = d.sections.map {
                    if (it.projectId == id && it.deletedAt == null) it.copy(deletedAt = now, updatedAt = now, updatedBy = u, dirty = true) else it
                },
                processRecords = pRecs,
                gpsCalibrations = d.gpsCalibrations - id,
            )
        }
    }

    // ---------------- GPS 校准 ----------------
    fun calibrationOf(projectId: String): GpsCalibration? = data.gpsCalibrations[projectId]

    fun saveCalibration(projectId: String, cal: GpsCalibration) = update { d ->
        d.copy(
            gpsCalibrations = d.gpsCalibrations + (projectId to cal),
            configUpdatedAt = System.currentTimeMillis(),
            configDirty = true,
        )
    }

    fun clearCalibration(projectId: String) = update { d ->
        d.copy(
            gpsCalibrations = d.gpsCalibrations - projectId,
            configUpdatedAt = System.currentTimeMillis(),
            configDirty = true,
        )
    }

    // ---------------- 项目平面曲线要素 ----------------
    fun alignmentOf(projectId: String): ProjectAlignment? = data.alignments[projectId]

    fun saveAlignment(projectId: String, alignment: ProjectAlignment) = update { d ->
        d.copy(
            alignments = d.alignments + (projectId to alignment),
            configUpdatedAt = System.currentTimeMillis(),
            configDirty = true,
        )
    }

    fun clearAlignment(projectId: String) = update { d ->
        d.copy(
            alignments = d.alignments - projectId,
            configUpdatedAt = System.currentTimeMillis(),
            configDirty = true,
        )
    }

    // ---------------- 段落 ----------------
    fun section(id: String): Section? = data.sections.find { it.id == id && it.deletedAt == null }

    fun sectionsOf(projectId: String, visaType: String? = null): List<Section> =
        data.sections
            .filter { s ->
                s.deletedAt == null && s.projectId == projectId && (
                    visaType == null ||
                        s.visaType == visaType ||
                        (s.visaType.isBlank() && (visaType == Dict.DEFAULT_VISA_TYPE || countRecords(s.id, visaType) > 0))
                    )
            }
            .sortedBy { it.createdAt }

    fun countRecordsInProject(projectId: String, visaType: String? = null): Int {
        val secIds = data.sections.filter { it.projectId == projectId && it.deletedAt == null }.map { it.id }.toSet()
        return data.records.count {
            it.deletedAt == null && it.sectionId in secIds && (visaType == null || it.visaType == visaType)
        }
    }

    fun addSection(s: Section) {
        val now = System.currentTimeMillis()
        val u = SyncManager.currentUserName()
        update {
            it.copy(
                sections = it.sections + s.copy(
                    createdAt = now,
                    createdBy = u,
                    updatedAt = now,
                    updatedBy = u,
                    dirty = true,
                )
            )
        }
    }

    fun updateSection(s: Section) {
        val now = System.currentTimeMillis()
        val u = SyncManager.currentUserName()
        update { d ->
            d.copy(sections = d.sections.map {
                if (it.id == s.id) s.copy(updatedAt = now, updatedBy = u, dirty = true) else it
            })
        }
    }

    fun deleteSection(id: String) {
        val now = System.currentTimeMillis()
        val u = SyncManager.currentUserName()
        softDeleteRecordsWhere(now, u) { it.sectionId == id }
        update { d ->
            d.copy(sections = d.sections.map {
                if (it.id == id) it.copy(deletedAt = now, updatedAt = now, updatedBy = u, dirty = true) else it
            })
        }
    }

    // ---------------- 签证类型字典 ----------------
    fun visaTypes(): List<String> = data.visaTypes.ifEmpty { Dict.defaultVisaTypes }

    fun visaTypesForProject(projectId: String): List<String> {
        val proj = project(projectId)
        val secs = data.sections.filter { it.projectId == projectId && it.deletedAt == null }
        val secIds = secs.map { it.id }.toSet()
        val fromSecs = secs.map { it.visaType }.filter { it.isNotBlank() }
        val fromRecs = data.records
            .filter { it.deletedAt == null && it.sectionId in secIds }
            .map { it.visaType }.filter { it.isNotBlank() }
        return if (proj?.typesConfigured == true) {
            val sel = proj.selectedDiseases.orEmpty()
            val orderedSel = visaTypes().filter { !sel[it].isNullOrEmpty() } + sel.filterValues { it.isNotEmpty() }.keys
            (orderedSel + fromSecs + fromRecs).distinct()
        } else {
            (visaTypes() + fromSecs + fromRecs).distinct()
        }
    }

    fun addVisaType(name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        updateConfig { d ->
            val cur = d.visaTypes.ifEmpty { Dict.defaultVisaTypes }
            if (n in cur) d else d.copy(visaTypes = cur + n)
        }
    }

    fun renameVisaType(oldName: String, newName: String) {
        val n = newName.trim()
        if (n.isEmpty() || n == oldName) return
        val now = System.currentTimeMillis()
        val u = SyncManager.currentUserName()
        updateConfig { d ->
            val cur = d.visaTypes.ifEmpty { Dict.defaultVisaTypes }
            val next = if (oldName in cur) cur.map { if (it == oldName) n else it }.distinct() else (cur + n).distinct()
            val oldDiseases = d.diseasesByVisaType[oldName] ?: Dict.defaultDiseasesFor(oldName)
            val existingNew = d.diseasesByVisaType[n].orEmpty()
            val nextMap = (d.diseasesByVisaType - oldName) + (n to (existingNew + oldDiseases).distinct())
            val updatedSections = d.sections.map { s ->
                if (s.visaType == oldName && s.deletedAt == null) s.copy(visaType = n, updatedAt = now, updatedBy = u, dirty = true) else s
            }
            val updatedRecords = d.records.map { r ->
                if (r.visaType == oldName && r.deletedAt == null) r.copy(visaType = n, updatedAt = now, updatedBy = u, dirty = true) else r
            }
            d.copy(visaTypes = next, diseasesByVisaType = nextMap, sections = updatedSections, records = updatedRecords)
        }
    }

    fun deleteVisaType(name: String) {
        updateConfig { d ->
            val cur = d.visaTypes.ifEmpty { Dict.defaultVisaTypes }
            if (cur.size <= 1) d else d.copy(visaTypes = cur.filter { it != name })
        }
    }

    // ---------------- 病害类型与计量单位 ----------------
    fun diseasesFor(visaType: String): List<String> =
        data.diseasesByVisaType[visaType] ?: Dict.defaultDiseasesFor(visaType)

    fun diseasesForProject(projectId: String, visaType: String): List<String> {
        val proj = project(projectId)
        val secIds = data.sections.filter { it.projectId == projectId && it.deletedAt == null }.map { it.id }.toSet()
        val fromRecords = data.records
            .filter { it.deletedAt == null && it.sectionId in secIds && it.visaType == visaType }
            .map { it.diseaseType }
            .filter { it.isNotBlank() }
        return if (proj?.typesConfigured == true) {
            val picked = proj.selectedDiseases?.get(visaType).orEmpty()
            val templateOrdered = diseasesFor(visaType).filter { it in picked }
            (templateOrdered + picked + fromRecords).distinct()
        } else {
            (diseasesFor(visaType) + fromRecords).distinct()
        }
    }

    fun diseasesForSection(sectionId: String, visaType: String): List<String> {
        val sec = section(sectionId)
        val fromRecords = data.records
            .filter { it.deletedAt == null && it.sectionId == sectionId && it.visaType == visaType }
            .map { it.diseaseType }
            .filter { it.isNotBlank() }
        return if (sec != null) {
            (diseasesForProject(sec.projectId, visaType) + fromRecords).distinct()
        } else {
            (diseasesFor(visaType) + fromRecords).distinct()
        }
    }

    fun resetDiseaseTemplates() = updateConfig { d ->
        d.copy(
            visaTypes = Dict.defaultVisaTypes,
            diseasesByVisaType = emptyMap(),
            diseaseSpecs = emptyMap(),
            methodsByDisease = emptyMap(),
        )
    }

    fun unitOf(disease: String): String =
        data.diseaseSpecs[disease]?.unit?.ifBlank { null } ?: Dict.defaultUnitOf(disease)

    fun quantityLabel(disease: String): String =
        data.diseaseSpecs[disease]?.label?.ifBlank { null } ?: Dict.defaultQuantityLabel(disease)

    fun addDiseaseType(visaType: String, name: String, label: String, unit: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        val spec = DiseaseSpec(label = label.trim().ifEmpty { "工程量" }, unit = unit.trim().ifEmpty { "㎡" })
        updateConfig { d ->
            val cur = d.diseasesByVisaType[visaType] ?: Dict.defaultDiseasesFor(visaType)
            val nextList = if (n in cur) cur else cur + n
            d.copy(
                diseasesByVisaType = d.diseasesByVisaType + (visaType to nextList),
                diseaseSpecs = d.diseaseSpecs + (n to spec),
            )
        }
    }

    fun updateDiseaseType(visaType: String, oldName: String, newName: String, label: String, unit: String) {
        val n = newName.trim()
        if (n.isEmpty()) return
        val now = System.currentTimeMillis()
        val u = SyncManager.currentUserName()
        val spec = DiseaseSpec(label = label.trim().ifEmpty { "工程量" }, unit = unit.trim().ifEmpty { "㎡" })
        updateConfig { d ->
            val cur = d.diseasesByVisaType[visaType] ?: Dict.defaultDiseasesFor(visaType)
            val nextList = if (oldName in cur) cur.map { if (it == oldName) n else it }.distinct() else (cur + n).distinct()
            var nextSpecs = d.diseaseSpecs
            if (n != oldName) nextSpecs = nextSpecs - oldName
            nextSpecs = nextSpecs + (n to spec)

            var nextMethods = d.methodsByDisease
            var nextRecords = d.records
            if (n != oldName) {
                val oldMethods = nextMethods[oldName]
                if (oldMethods != null) {
                    nextMethods = (nextMethods - oldName) + (n to ((nextMethods[n].orEmpty() + oldMethods).distinct()))
                }
                nextRecords = nextRecords.map { r ->
                    if (r.deletedAt == null && r.visaType == visaType && r.diseaseType == oldName) {
                        r.copy(diseaseType = n, updatedAt = now, updatedBy = u, dirty = true)
                    } else {
                        r
                    }
                }
            }
            d.copy(
                diseasesByVisaType = d.diseasesByVisaType + (visaType to nextList),
                diseaseSpecs = nextSpecs,
                methodsByDisease = nextMethods,
                records = nextRecords,
            )
        }
    }

    fun deleteDiseaseType(visaType: String, name: String) {
        updateConfig { d ->
            val cur = d.diseasesByVisaType[visaType] ?: Dict.defaultDiseasesFor(visaType)
            d.copy(diseasesByVisaType = d.diseasesByVisaType + (visaType to cur.filter { it != name }))
        }
    }

    fun moveDiseaseType(visaType: String, fromIndex: Int, toIndex: Int) {
        updateConfig { d ->
            val cur = d.diseasesByVisaType[visaType] ?: Dict.defaultDiseasesFor(visaType)
            if (fromIndex !in cur.indices || toIndex !in cur.indices || fromIndex == toIndex) return@updateConfig d
            val next = cur.toMutableList()
            val item = next.removeAt(fromIndex)
            next.add(toIndex, item)
            d.copy(diseasesByVisaType = d.diseasesByVisaType + (visaType to next))
        }
    }

    // ---------------- 记录 ----------------
    fun record(id: String): Record? = data.records.find { it.id == id && it.deletedAt == null }

    fun activePhotos(r: Record): List<Photo> = r.photos.filter { it.deletedAt == null }

    fun recordsOf(sectionId: String, visaType: String, disease: String): List<Record> =
        data.records
            .filter { it.deletedAt == null && it.sectionId == sectionId && it.visaType == visaType && it.diseaseType == disease }
            .sortedWith(
                compareBy<Record>({ Dict.directions.indexOf(it.direction) }, { Chainage.sortKey(it.chainage) }, { it.createdAt })
            )

    fun recordsOfSection(sectionId: String, visaType: String, diseaseFilter: String? = null): List<Record> =
        data.records
            .filter {
                it.deletedAt == null && it.sectionId == sectionId && it.visaType == visaType &&
                    (diseaseFilter.isNullOrBlank() || it.diseaseType == diseaseFilter)
            }
            .sortedWith(
                compareBy<Record>({ Dict.directions.indexOf(it.direction) }, { Chainage.sortKey(it.chainage) }, { it.createdAt })
            )

    fun countRecords(sectionId: String, visaType: String? = null, disease: String? = null): Int =
        data.records.count {
            it.deletedAt == null && it.sectionId == sectionId &&
                (visaType == null || it.visaType == visaType) &&
                (disease == null || it.diseaseType == disease)
        }

    fun createRecord(sectionId: String, visaType: String, disease: String, direction: String): String {
        val now = System.currentTimeMillis()
        val u = SyncManager.currentUserName()
        val r = Record(
            sectionId = sectionId,
            visaType = visaType,
            diseaseType = disease,
            direction = direction,
            createdAt = now,
            createdBy = u,
            updatedAt = now,
            updatedBy = u,
            dirty = false,
        )
        update(triggerSync = false) { it.copy(records = it.records + r) }
        return r.id
    }

    fun updateRecord(id: String, f: (Record) -> Record) {
        val now = System.currentTimeMillis()
        val u = SyncManager.currentUserName()
        update { d ->
            d.copy(records = d.records.map {
                if (it.id == id) f(it).copy(updatedAt = now, updatedBy = u, dirty = true) else it
            })
        }
    }

    fun discardBlankRecord(id: String) {
        val r = record(id) ?: return
        if (!r.isBlank()) return
        update(triggerSync = false) { d -> d.copy(records = d.records.filter { it.id != id }) }
    }

    fun deleteRecord(id: String) {
        val now = System.currentTimeMillis()
        val u = SyncManager.currentUserName()
        softDeleteRecordsWhere(now, u) { it.id == id }
    }

    private fun softDeleteRecordsWhere(now: Long, user: String, pred: (Record) -> Boolean) {
        val matches = data.records.filter { it.deletedAt == null && pred(it) }
        if (matches.isEmpty()) return
        matches.flatMap { it.photos }.forEach {
            photoFile(it).delete()
            thumbFile(it).delete()
        }
        update { d ->
            d.copy(records = d.records.map { r ->
                if (r.deletedAt == null && pred(r)) {
                    r.copy(
                        deletedAt = now,
                        updatedAt = now,
                        updatedBy = user,
                        dirty = true,
                        photos = r.photos.map { ph ->
                            if (ph.deletedAt == null) ph.copy(deletedAt = now, updatedAt = now, dirty = true) else ph
                        },
                    )
                } else {
                    r
                }
            })
        }
    }

    // ---------------- 照片类型字典 ----------------
    fun photoTypes(): List<String> = data.photoTypes.ifEmpty { Dict.defaultPhotoTypes }

    fun addPhotoType(name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        updateConfig { d ->
            val cur = d.photoTypes.ifEmpty { Dict.defaultPhotoTypes }
            if (n in cur) d else d.copy(photoTypes = cur + n)
        }
    }

    fun renamePhotoType(oldName: String, newName: String) {
        val n = newName.trim()
        if (n.isEmpty() || n == oldName) return
        val now = System.currentTimeMillis()
        val u = SyncManager.currentUserName()
        updateConfig { d ->
            val cur = d.photoTypes.ifEmpty { Dict.defaultPhotoTypes }
            val next = cur.map { if (it == oldName) n else it }.distinct()
            val updatedRecords = d.records.map { r ->
                if (r.deletedAt == null && r.photos.any { it.deletedAt == null && it.type == oldName }) {
                    r.copy(
                        updatedAt = now,
                        updatedBy = u,
                        dirty = true,
                        photos = r.photos.map { p ->
                            if (p.deletedAt == null && p.type == oldName) p.copy(type = n, updatedAt = now, dirty = true) else p
                        },
                    )
                } else {
                    r
                }
            }
            d.copy(photoTypes = next, records = updatedRecords)
        }
    }

    fun deletePhotoType(name: String) {
        updateConfig { d ->
            val cur = d.photoTypes.ifEmpty { Dict.defaultPhotoTypes }
            if (cur.size <= 1) d else d.copy(photoTypes = cur.filter { it != name })
        }
    }

    fun resetPhotoTypes() = updateConfig { it.copy(photoTypes = Dict.defaultPhotoTypes) }

    fun movePhotoType(fromIndex: Int, toIndex: Int) {
        updateConfig { d ->
            val cur = d.photoTypes.ifEmpty { Dict.defaultPhotoTypes }
            if (fromIndex !in cur.indices || toIndex !in cur.indices || fromIndex == toIndex) return@updateConfig d
            val next = cur.toMutableList()
            val item = next.removeAt(fromIndex)
            next.add(toIndex, item)
            d.copy(photoTypes = next)
        }
    }

    // ---------------- 处置方式字典 ----------------
    fun methodsFor(disease: String): List<String> =
        data.methodsByDisease[disease] ?: Dict.defaultMethods(disease)

    fun addMethod(disease: String, name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        updateConfig { d ->
            val cur = d.methodsByDisease[disease] ?: Dict.defaultMethods(disease)
            if (n in cur) d else d.copy(methodsByDisease = d.methodsByDisease + (disease to (cur + n)))
        }
    }

    fun renameMethod(disease: String, oldName: String, newName: String) {
        val n = newName.trim()
        if (n.isEmpty() || n == oldName) return
        updateConfig { d ->
            val cur = d.methodsByDisease[disease] ?: Dict.defaultMethods(disease)
            val next = cur.map { if (it == oldName) n else it }.distinct()
            d.copy(methodsByDisease = d.methodsByDisease + (disease to next))
        }
    }

    fun deleteMethod(disease: String, name: String) {
        updateConfig { d ->
            val cur = d.methodsByDisease[disease] ?: Dict.defaultMethods(disease)
            d.copy(methodsByDisease = d.methodsByDisease + (disease to cur.filter { it != name }))
        }
    }

    fun resetMethods(disease: String) = updateConfig { d ->
        d.copy(methodsByDisease = d.methodsByDisease - disease)
    }

    fun moveMethod(disease: String, fromIndex: Int, toIndex: Int) {
        updateConfig { d ->
            val cur = d.methodsByDisease[disease] ?: Dict.defaultMethods(disease)
            if (fromIndex !in cur.indices || toIndex !in cur.indices || fromIndex == toIndex) return@updateConfig d
            val next = cur.toMutableList()
            val item = next.removeAt(fromIndex)
            next.add(toIndex, item)
            d.copy(methodsByDisease = d.methodsByDisease + (disease to next))
        }
    }

    // ---------------- 照片存储与 2048px 压缩 ----------------
    fun photoFile(p: Photo): File = File(photoDir, p.fileName)

    fun thumbFile(p: Photo): File = File(thumbDir, "${p.id}.jpg")

    fun displayPhotoFile(p: Photo): File {
        val full = photoFile(p)
        if (full.exists() && full.length() > 0) return full
        val th = thumbFile(p)
        if (th.exists() && th.length() > 0) return th
        return full
    }

    fun addPhoto(recordId: String, type: String, fileName: String) {
        val isRec = record(recordId) != null
        val isProc = !isRec && processRecord(recordId) != null
        if (!isRec && !isProc) {
            File(photoDir, fileName).delete()
            return
        }
        val now = System.currentTimeMillis()
        val u = SyncManager.currentUserName()
        val ph = Photo(
            type = type,
            fileName = fileName,
            takenAt = now,
            uploadedBy = u,
            uploaded = false,
            updatedAt = now,
            dirty = true,
        )
        compressPhotoTo2048(File(photoDir, fileName), thumbFile(ph))
        if (isRec) updateRecord(recordId) { it.copy(photos = it.photos + ph) }
        else updateProcessRecord(recordId) { it.copy(photos = it.photos + ph) }
    }

    fun changePhotoType(recordId: String, photoId: String, newType: String) {
        val n = newType.trim()
        if (n.isEmpty()) return
        val now = System.currentTimeMillis()
        if (record(recordId) != null) {
            updateRecord(recordId) { r ->
                r.copy(photos = r.photos.map { p ->
                    if (p.id == photoId) p.copy(type = n, updatedAt = now, dirty = true) else p
                })
            }
        } else if (processRecord(recordId) != null) {
            updateProcessRecord(recordId) { r ->
                r.copy(photos = r.photos.map { p ->
                    if (p.id == photoId) p.copy(type = n, updatedAt = now, dirty = true) else p
                })
            }
        }
    }

    fun deletePhoto(recordId: String, photoId: String) {
        val p = (record(recordId)?.photos ?: processRecord(recordId)?.photos)?.find { it.id == photoId } ?: return
        photoFile(p).delete()
        thumbFile(p).delete()
        val now = System.currentTimeMillis()
        if (record(recordId) != null) {
            updateRecord(recordId) { r ->
                r.copy(photos = r.photos.map { ph ->
                    if (ph.id == photoId) ph.copy(deletedAt = now, updatedAt = now, dirty = true) else ph
                })
            }
        } else {
            updateProcessRecord(recordId) { r ->
                r.copy(photos = r.photos.map { ph ->
                    if (ph.id == photoId) ph.copy(deletedAt = now, updatedAt = now, dirty = true) else ph
                })
            }
        }
    }

    // ---------- 工序照片记录 ----------

    fun processes(): List<String> = data.processTypes.ifEmpty { Dict.defaultProcesses }

    fun processesForProject(projectId: String): List<String> {
        val proj = project(projectId)
        val fromRecs = data.processRecords
            .filter { it.deletedAt == null && it.projectId == projectId }
            .map { it.processName }
            .filter { it.isNotBlank() }
        return if (proj?.typesConfigured == true) {
            val picked = proj.selectedProcesses.orEmpty()
            val templateOrdered = processes().filter { it in picked }
            (templateOrdered + picked + fromRecs).distinct()
        } else {
            (processes() + fromRecs).distinct()
        }
    }

    fun processPhotoTypes(): List<String> = data.processPhotoTypes.ifEmpty { Dict.defaultProcessPhotoTypes }

    fun processRecords(projectId: String, processName: String? = null): List<ProcessRecord> =
        data.processRecords
            .filter {
                it.deletedAt == null && it.projectId == projectId &&
                    (processName == null || it.processName == processName)
            }
            .sortedWith(
                compareBy<ProcessRecord>(
                    { if (it.direction == "上行") 0 else 1 },
                    { (Chainage.parse(it.startChainage) ?: Chainage.parse(it.endChainage))?.toDouble() ?: Double.MAX_VALUE },
                    { it.createdAt },
                ),
            )

    fun processRecord(id: String): ProcessRecord? =
        data.processRecords.find { it.id == id && it.deletedAt == null }

    fun createProcessRecord(projectId: String, processName: String): ProcessRecord {
        val now = System.currentTimeMillis()
        val u = SyncManager.currentUserName()
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(now))
        val r = ProcessRecord(
            projectId = projectId,
            processName = processName,
            workDate = today,
            createdAt = now,
            createdBy = u,
            updatedAt = now,
            updatedBy = u,
            dirty = true,
        )
        update { d -> d.copy(processRecords = d.processRecords + r) }
        return r
    }

    fun updateProcessRecord(id: String, block: (ProcessRecord) -> ProcessRecord) {
        val now = System.currentTimeMillis()
        val u = SyncManager.currentUserName()
        update { d ->
            d.copy(processRecords = d.processRecords.map {
                if (it.id == id) block(it).copy(updatedAt = now, updatedBy = u, dirty = true) else it
            })
        }
    }

    fun deleteProcessRecord(id: String) {
        val target = data.processRecords.find { it.id == id } ?: return
        target.photos.forEach { p ->
            photoFile(p).delete()
            thumbFile(p).delete()
        }
        val now = System.currentTimeMillis()
        val u = SyncManager.currentUserName()
        update { d ->
            if (target.createdBy.isEmpty() && target.dirty) {
                d.copy(processRecords = d.processRecords.filterNot { it.id == id })
            } else {
                d.copy(processRecords = d.processRecords.map { pr ->
                    if (pr.id == id && pr.deletedAt == null) {
                        pr.copy(
                            deletedAt = now, updatedAt = now, updatedBy = u, dirty = true,
                            photos = pr.photos.map { ph ->
                                if (ph.deletedAt == null) ph.copy(deletedAt = now, updatedAt = now, dirty = true) else ph
                            },
                        )
                    } else pr
                })
            }
        }
    }

    fun discardBlankProcessRecord(id: String) {
        val r = processRecord(id) ?: return
        if (r.isBlank()) deleteProcessRecord(id)
    }

    fun addProcessType(name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        updateConfig { d ->
            if (n in d.processTypes) d else d.copy(processTypes = d.processTypes + n)
        }
    }

    fun renameProcessType(oldName: String, newName: String) {
        val n = newName.trim()
        if (n.isEmpty() || n == oldName) return
        val now = System.currentTimeMillis()
        val u = SyncManager.currentUserName()
        update { d ->
            val nextList = d.processTypes.map { if (it == oldName) n else it }.distinct()
            val nextRecs = d.processRecords.map { pr ->
                if (pr.processName == oldName && pr.deletedAt == null) {
                    pr.copy(processName = n, updatedAt = now, updatedBy = u, dirty = true)
                } else pr
            }
            d.copy(processTypes = nextList, processRecords = nextRecs, configUpdatedAt = now, configDirty = true)
        }
    }

    fun deleteProcessType(name: String) {
        updateConfig { d ->
            val next = d.processTypes.filterNot { it == name }
            d.copy(processTypes = next.ifEmpty { Dict.defaultProcesses })
        }
    }

    fun moveProcessType(name: String, delta: Int) {
        updateConfig { d ->
            val list = d.processTypes.toMutableList()
            val i = list.indexOf(name)
            val j = i + delta
            if (i < 0 || j !in list.indices) return@updateConfig d
            list.add(j, list.removeAt(i))
            d.copy(processTypes = list)
        }
    }

    fun resetProcessTypes() {
        updateConfig { d -> d.copy(processTypes = Dict.defaultProcesses) }
    }

    fun addProcessPhotoType(name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        updateConfig { d ->
            if (n in d.processPhotoTypes) d else d.copy(processPhotoTypes = d.processPhotoTypes + n)
        }
    }

    fun deleteProcessPhotoType(name: String) {
        updateConfig { d ->
            val next = d.processPhotoTypes.filterNot { it == name }
            d.copy(processPhotoTypes = next.ifEmpty { Dict.defaultProcessPhotoTypes })
        }
    }

    fun moveProcessPhotoType(name: String, delta: Int) {
        updateConfig { d ->
            val list = d.processPhotoTypes.toMutableList()
            val i = list.indexOf(name)
            val j = i + delta
            if (i < 0 || j !in list.indices) return@updateConfig d
            list.add(j, list.removeAt(i))
            d.copy(processPhotoTypes = list)
        }
    }

    private fun newPhotoName(): String =
        "IMG_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(Date()) + "_" + newId().take(6) + ".jpg"

    fun beginCapture(recordId: String, type: String): Uri {
        val name = newPhotoName()
        prefs.edit().putString("pending", "$recordId\u0001$type\u0001$name").commit()
        val f = File(photoDir, name)
        return FileProvider.getUriForFile(appCtx, appCtx.packageName + ".fileprovider", f)
    }

    fun finishCapture(success: Boolean) {
        val raw = prefs.getString("pending", null) ?: return
        prefs.edit().remove("pending").commit()
        val parts = raw.split("\u0001")
        if (parts.size != 3) return
        val f = File(photoDir, parts[2])
        if (success && f.exists() && f.length() > 0) addPhoto(parts[0], parts[1], parts[2]) else f.delete()
    }

    private fun recoverPendingCapture() {
        val raw = prefs.getString("pending", null) ?: return
        val parts = raw.split("\u0001")
        val f = if (parts.size == 3) File(photoDir, parts[2]) else null
        if (f != null && f.exists() && f.length() > 0) finishCapture(true)
    }

    fun importPhoto(ctx: Context, uri: Uri): String? {
        val name = newPhotoName()
        val f = File(photoDir, name)
        return try {
            val ok = ctx.contentResolver.openInputStream(uri)?.use { input ->
                f.outputStream().use { input.copyTo(it) }
                true
            } ?: false
            if (ok) name else null
        } catch (e: Exception) {
            f.delete()
            null
        }
    }

    private fun compressPhotoTo2048(file: File, thumbOut: File) {
        if (!file.exists()) return
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return

            val deg = try {
                when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } catch (_: Exception) {
                0f
            }

            val maxSide = 2048
            val origMax = max(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (origMax / (sample * 2) >= maxSide) sample *= 2

            var bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return
            val curMax = max(bmp.width, bmp.height)
            if (curMax > maxSide || deg != 0f) {
                val m = Matrix()
                if (curMax > maxSide) {
                    val s = maxSide.toFloat() / curMax.toFloat()
                    m.postScale(s, s)
                }
                if (deg != 0f) m.postRotate(deg)
                val nb = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                if (nb !== bmp) bmp.recycle()
                bmp = nb
            }

            if (origMax > maxSide || deg != 0f || file.length() > 900_000L) {
                val tmp = File(file.parentFile, file.name + ".tmp")
                FileOutputStream(tmp).use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                if (!tmp.renameTo(file)) {
                    file.delete()
                    tmp.renameTo(file)
                }
            }

            // 同步生成本地 360px 缩略图
            val twMax = max(bmp.width, bmp.height)
            val thumbBmp = if (twMax > 360) {
                val ts = 360f / twMax.toFloat()
                Bitmap.createScaledBitmap(bmp, (bmp.width * ts).roundToInt().coerceAtLeast(1), (bmp.height * ts).roundToInt().coerceAtLeast(1), true)
            } else {
                bmp
            }
            thumbOut.parentFile?.mkdirs()
            FileOutputStream(thumbOut).use { thumbBmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            if (thumbBmp !== bmp) thumbBmp.recycle()
            bmp.recycle()
        } catch (_: Exception) {
        }
    }

    // ---------------- 云同步辅助方法（需在主线程调用） ----------------
    fun markAllLocalDirty() {
        val now = System.currentTimeMillis()
        val u = SyncManager.currentUserName()
        update(triggerSync = false) { d ->
            d.copy(
                projects = d.projects.map {
                    if (it.deletedAt == null && (it.dirty || it.createdBy.isEmpty())) {
                        it.copy(dirty = true, createdBy = it.createdBy.ifEmpty { u }, updatedBy = it.updatedBy.ifEmpty { u })
                    } else it
                },
                sections = d.sections.map {
                    if (it.deletedAt == null && (it.dirty || it.createdBy.isEmpty())) {
                        it.copy(dirty = true, createdBy = it.createdBy.ifEmpty { u }, updatedBy = it.updatedBy.ifEmpty { u })
                    } else it
                },
                records = d.records.map { r ->
                    if (r.deletedAt == null) {
                        val nextPhotos = r.photos.map { ph ->
                            if (ph.deletedAt == null && (ph.dirty || !ph.uploaded)) {
                                ph.copy(dirty = true, uploadedBy = ph.uploadedBy.ifEmpty { u })
                            } else ph
                        }
                        val needRecDirty = r.dirty || r.createdBy.isEmpty()
                        if (needRecDirty) {
                            r.copy(
                                dirty = true,
                                createdBy = r.createdBy.ifEmpty { u },
                                updatedBy = r.updatedBy.ifEmpty { u },
                                photos = nextPhotos,
                            )
                        } else {
                            r.copy(photos = nextPhotos)
                        }
                    } else {
                        r
                    }
                },
                processRecords = d.processRecords.map { pr ->
                    if (pr.deletedAt == null) {
                        val nextPhotos = pr.photos.map { ph ->
                            if (ph.deletedAt == null && (ph.dirty || !ph.uploaded)) {
                                ph.copy(dirty = true, uploadedBy = ph.uploadedBy.ifEmpty { u })
                            } else ph
                        }
                        val needPrDirty = pr.dirty || pr.createdBy.isEmpty()
                        if (needPrDirty) {
                            pr.copy(
                                dirty = true,
                                createdBy = pr.createdBy.ifEmpty { u },
                                updatedBy = pr.updatedBy.ifEmpty { u },
                                photos = nextPhotos,
                            )
                        } else {
                            pr.copy(photos = nextPhotos)
                        }
                    } else {
                        pr
                    }
                },
                configUpdatedAt = max(d.configUpdatedAt, now),
                configDirty = true,
            )
        }
    }

    fun markPushed(
        projectIds: Set<String>,
        sectionIds: Set<String>,
        recordIds: Set<String>,
        photoIds: Set<String>,
        pushedConfigAt: Long?,
        processRecordIds: Set<String> = emptySet(),
    ) {
        update(triggerSync = false) { d ->
            d.copy(
                projects = d.projects.map { if (it.id in projectIds) it.copy(dirty = false) else it },
                sections = d.sections.map { if (it.id in sectionIds) it.copy(dirty = false) else it },
                records = d.records.map { r ->
                    val rDirty = if (r.id in recordIds) false else r.dirty
                    val phs = r.photos.map { ph -> if (ph.id in photoIds) ph.copy(dirty = false) else ph }
                    r.copy(dirty = rDirty, photos = phs)
                },
                processRecords = d.processRecords.map { pr ->
                    val prDirty = if (pr.id in processRecordIds) false else pr.dirty
                    val phs = pr.photos.map { ph -> if (ph.id in photoIds) ph.copy(dirty = false) else ph }
                    pr.copy(dirty = prDirty, photos = phs)
                },
                configDirty = if (pushedConfigAt != null && d.configUpdatedAt <= pushedConfigAt) false else d.configDirty,
            )
        }
    }

    fun markPhotoUploaded(photoId: String) {
        update(triggerSync = false) { d ->
            d.copy(
                records = d.records.map { r ->
                    if (r.photos.any { it.id == photoId }) {
                        r.copy(photos = r.photos.map { p ->
                            if (p.id == photoId) p.copy(uploaded = true, dirty = false) else p
                        })
                    } else r
                },
                processRecords = d.processRecords.map { pr ->
                    if (pr.photos.any { it.id == photoId }) {
                        pr.copy(photos = pr.photos.map { p ->
                            if (p.id == photoId) p.copy(uploaded = true, dirty = false) else p
                        })
                    } else pr
                },
            )
        }
    }

    fun mergeFromServer(
        remoteProjects: List<Project>,
        remoteSections: List<Section>,
        remoteRecords: List<RemoteRecord>,
        remotePhotos: List<RemotePhoto>,
        remoteDicts: Map<String, Any?>?,
        remoteDictsUpdatedAt: Long,
        remoteCalibrations: Map<String, GpsCalibration>?,
        remoteCalUpdatedAt: Long,
        remoteProcessRecords: List<RemoteProcessRecord> = emptyList(),
        remoteAlignments: Map<String, ProjectAlignment>? = null,
        remoteAlignUpdatedAt: Long = 0L,
    ) {
        update(triggerSync = false) { d ->
            val projMap = d.projects.associateBy { it.id }.toMutableMap()
            for (rp in remoteProjects) {
                val loc = projMap[rp.id]
                // 若本地存在未修改过的空默认工程且服务端已有同名工程，自动去重
                if (loc == null) {
                    val dupStub = projMap.values.firstOrNull { lp ->
                        lp.deletedAt == null && !lp.dirty && lp.createdBy.isEmpty() &&
                            lp.name == rp.name && d.sections.none { it.projectId == lp.id && it.deletedAt == null } &&
                            !d.gpsCalibrations.containsKey(lp.id)
                    }
                    if (dupStub != null) projMap.remove(dupStub.id)
                }
                if (loc == null || rp.updatedAt >= loc.updatedAt) {
                    projMap[rp.id] = rp.copy(dirty = false)
                }
            }

            val secMap = d.sections.associateBy { it.id }.toMutableMap()
            for (rs in remoteSections) {
                val loc = secMap[rs.id]
                if (loc == null || rs.updatedAt >= loc.updatedAt) {
                    secMap[rs.id] = rs.copy(dirty = false)
                }
            }

            val recMap = d.records.associateBy { it.id }.toMutableMap()
            for (rr in remoteRecords) {
                val loc = recMap[rr.id]
                if (loc == null || rr.updatedAt >= loc.updatedAt) {
                    recMap[rr.id] = Record(
                        id = rr.id,
                        sectionId = rr.sectionId,
                        visaType = rr.visaType,
                        diseaseType = rr.diseaseType,
                        direction = rr.direction,
                        chainage = rr.chainage,
                        part = rr.part,
                        quantity = rr.quantity,
                        method = rr.method,
                        remark = rr.remark,
                        createdAt = rr.createdAt,
                        createdBy = rr.createdBy.ifBlank { loc?.createdBy.orEmpty() },
                        updatedAt = rr.updatedAt,
                        updatedBy = rr.updatedBy.ifBlank { loc?.updatedBy.orEmpty() },
                        deletedAt = rr.deletedAt,
                        dirty = false,
                        photos = loc?.photos ?: emptyList(),
                    )
                }
            }

            val procRecMap = d.processRecords.associateBy { it.id }.toMutableMap()
            for (rpr in remoteProcessRecords) {
                val loc = procRecMap[rpr.id]
                if (loc == null || rpr.updatedAt >= loc.updatedAt) {
                    procRecMap[rpr.id] = ProcessRecord(
                        id = rpr.id,
                        projectId = rpr.projectId,
                        processName = rpr.processName,
                        direction = rpr.direction,
                        startChainage = rpr.startChainage,
                        endChainage = rpr.endChainage,
                        part = rpr.part,
                        workDate = rpr.workDate,
                        remark = rpr.remark,
                        createdAt = rpr.createdAt,
                        createdBy = rpr.createdBy.ifBlank { loc?.createdBy.orEmpty() },
                        updatedAt = rpr.updatedAt,
                        updatedBy = rpr.updatedBy.ifBlank { loc?.updatedBy.orEmpty() },
                        deletedAt = rpr.deletedAt,
                        dirty = false,
                        photos = loc?.photos ?: emptyList(),
                    )
                }
            }

            // 按 recordId 合并照片（同时覆盖签证记录与工序记录）
            val phByRec = remotePhotos.groupBy { it.recordId }
            for ((recId, rPhs) in phByRec) {
                val rec = recMap[recId]
                val pRec = if (rec == null) procRecMap[recId] else null
                if (rec == null && pRec == null) continue
                val existingPhotos = rec?.photos ?: pRec!!.photos
                val phMap = existingPhotos.associateBy { it.id }.toMutableMap()
                for (rph in rPhs) {
                    val loc = phMap[rph.id]
                    if (loc == null || rph.updatedAt >= loc.updatedAt) {
                        val fileName = loc?.fileName?.ifBlank { null } ?: rph.fileName.ifBlank { "${rph.id}.jpg" }
                        val newPh = Photo(
                            id = rph.id,
                            type = rph.type,
                            fileName = fileName,
                            takenAt = rph.takenAt,
                            uploadedBy = rph.uploadedBy,
                            uploaded = rph.hasFile || (loc?.uploaded == true),
                            updatedAt = rph.updatedAt,
                            deletedAt = rph.deletedAt,
                            dirty = false,
                        )
                        phMap[rph.id] = newPh
                        if (rph.deletedAt != null) {
                            photoFile(newPh).delete()
                            thumbFile(newPh).delete()
                        }
                    }
                }
                val sortedPhs = phMap.values.sortedBy { it.takenAt }
                if (rec != null) recMap[recId] = rec.copy(photos = sortedPhs)
                else procRecMap[recId] = pRec!!.copy(photos = sortedPhs)
            }

            var nextD = d.copy(
                projects = projMap.values.toList(),
                sections = secMap.values.toList(),
                records = recMap.values.toList(),
                processRecords = procRecMap.values.toList(),
            )

            if (remoteDicts != null && remoteDictsUpdatedAt >= d.configUpdatedAt) {
                @Suppress("UNCHECKED_CAST")
                val vt = (remoteDicts["visaTypes"] as? List<*>)?.mapNotNull { it?.toString() }?.filter { it.isNotBlank() }
                @Suppress("UNCHECKED_CAST")
                val dbv = (remoteDicts["diseasesByVisaType"] as? Map<*, *>)?.mapNotNull { (k, v) ->
                    val ks = k?.toString() ?: return@mapNotNull null
                    val vs = (v as? List<*>)?.mapNotNull { it?.toString() } ?: return@mapNotNull null
                    ks to vs
                }?.toMap()
                @Suppress("UNCHECKED_CAST")
                val specs = (remoteDicts["diseaseSpecs"] as? Map<*, *>)?.mapNotNull { (k, v) ->
                    val ks = k?.toString() ?: return@mapNotNull null
                    val vm = v as? Map<*, *> ?: return@mapNotNull null
                    ks to DiseaseSpec(
                        label = vm["label"]?.toString() ?: "工程量",
                        unit = vm["unit"]?.toString() ?: "㎡",
                    )
                }?.toMap()
                val pt = (remoteDicts["photoTypes"] as? List<*>)?.mapNotNull { it?.toString() }?.filter { it.isNotBlank() }?.let { migratePhotoTypes(it) }
                @Suppress("UNCHECKED_CAST")
                val mbd = (remoteDicts["methodsByDisease"] as? Map<*, *>)?.mapNotNull { (k, v) ->
                    val ks = k?.toString() ?: return@mapNotNull null
                    val vs = (v as? List<*>)?.mapNotNull { it?.toString() } ?: return@mapNotNull null
                    ks to vs
                }?.toMap()
                val procs = (remoteDicts["processes"] as? List<*>)?.mapNotNull { it?.toString() }?.filter { it.isNotBlank() }
                val ppt = (remoteDicts["processPhotoTypes"] as? List<*>)?.mapNotNull { it?.toString() }?.filter { it.isNotBlank() }

                nextD = nextD.copy(
                    visaTypes = vt?.ifEmpty { null } ?: nextD.visaTypes,
                    diseasesByVisaType = dbv ?: nextD.diseasesByVisaType,
                    diseaseSpecs = specs ?: nextD.diseaseSpecs,
                    photoTypes = pt?.ifEmpty { null } ?: nextD.photoTypes,
                    methodsByDisease = mbd ?: nextD.methodsByDisease,
                    processTypes = procs?.ifEmpty { null } ?: nextD.processTypes,
                    processPhotoTypes = ppt?.ifEmpty { null } ?: nextD.processPhotoTypes,
                    configUpdatedAt = max(nextD.configUpdatedAt, remoteDictsUpdatedAt),
                    configDirty = false,
                )
            }

            if (remoteCalibrations != null && remoteCalUpdatedAt >= d.configUpdatedAt) {
                nextD = nextD.copy(
                    gpsCalibrations = remoteCalibrations,
                    configUpdatedAt = max(nextD.configUpdatedAt, remoteCalUpdatedAt),
                    configDirty = false,
                )
            }
            if (remoteAlignments != null && remoteAlignUpdatedAt >= d.configUpdatedAt) {
                nextD = nextD.copy(
                    alignments = remoteAlignments,
                    configUpdatedAt = max(nextD.configUpdatedAt, remoteAlignUpdatedAt),
                    configDirty = false,
                )
            }
            nextD
        }
    }
}
