package com.lnstin.sitevisa.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.google.gson.Gson
import com.lnstin.sitevisa.util.Chainage
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 本地数据仓库：JSON 文件 + 照片目录，全部保存在 App 私有空间 */
object Repo {
    private val gson = Gson()
    private var initialized = false
    private lateinit var dataFile: File
    private lateinit var prefs: SharedPreferences
    private lateinit var appCtx: Context

    lateinit var photoDir: File
        private set

    var data by mutableStateOf(AppData())
        private set

    fun init(ctx: Context) {
        if (!initialized) {
            appCtx = ctx.applicationContext
            dataFile = File(appCtx.filesDir, "data.json")
            photoDir = File(appCtx.filesDir, "photos").apply { mkdirs() }
            prefs = appCtx.getSharedPreferences("repo", Context.MODE_PRIVATE)
            data = load()
            var needSave = false
            if (data.presetVersion < Dict.PRESET_VERSION) {
                data = data.copy(presetVersion = Dict.PRESET_VERSION)
                needSave = true
            }
            if (data.projects.isEmpty()) {
                data = data.copy(projects = listOf(Project(name = Dict.DEFAULT_PROJECT)))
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
            val rawRecords = (d.records ?: emptyList()).map { r -> if (r.photos == null) r.copy(photos = emptyList()) else r }
            val rawSections = (d.sections ?: emptyList()).map { s ->
                val vt = s.visaType.orEmpty()
                if (vt.isNotBlank()) {
                    s
                } else {
                    val recVisas = rawRecords.filter { it.sectionId == s.id }.map { it.visaType }.filter { it.isNotBlank() }.distinct()
                    when (recVisas.size) {
                        0 -> s.copy(visaType = Dict.DEFAULT_VISA_TYPE)
                        1 -> s.copy(visaType = recVisas[0])
                        else -> s.copy(visaType = "")
                    }
                }
            }
            AppData(
                presetVersion = d.presetVersion,
                projects = d.projects ?: emptyList(),
                sections = rawSections,
                records = rawRecords,
                visaTypes = mergedVisaTypes,
                diseasesByVisaType = mergedDiseases,
                diseaseSpecs = d.diseaseSpecs ?: emptyMap(),
                photoTypes = if (pTypes.isEmpty()) Dict.defaultPhotoTypes else pTypes,
                methodsByDisease = d.methodsByDisease ?: emptyMap(),
                gpsCalibrations = d.gpsCalibrations ?: emptyMap(),
            )
        } catch (e: Exception) {
            // 数据损坏时先备份，避免被覆盖
            runCatching { dataFile.copyTo(File(dataFile.parentFile, "data.broken.${System.currentTimeMillis()}.json"), true) }
            AppData()
        }
    }

    private fun save() {
        val tmp = File(dataFile.parentFile, "data.json.tmp")
        tmp.writeText(gson.toJson(data))
        if (!tmp.renameTo(dataFile)) {
            dataFile.delete()
            tmp.renameTo(dataFile)
        }
    }

    private fun update(f: (AppData) -> AppData) {
        data = f(data)
        save()
    }

    // ---------------- 项目 ----------------
    fun project(id: String): Project? = data.projects.find { it.id == id }

    fun addProject(name: String) = update { it.copy(projects = it.projects + Project(name = name.trim())) }

    fun renameProject(id: String, name: String) = update { d ->
        d.copy(projects = d.projects.map { if (it.id == id) it.copy(name = name.trim()) else it })
    }

    fun deleteProject(id: String) {
        val secIds = data.sections.filter { it.projectId == id }.map { it.id }.toSet()
        deleteRecordsWhere { it.sectionId in secIds }
        update { d ->
            d.copy(
                projects = d.projects.filter { it.id != id },
                sections = d.sections.filter { it.projectId != id },
                gpsCalibrations = d.gpsCalibrations - id,
            )
        }
    }

    // ---------------- GPS 校准 ----------------
    fun calibrationOf(projectId: String): GpsCalibration? = data.gpsCalibrations[projectId]

    fun saveCalibration(projectId: String, cal: GpsCalibration) = update { d ->
        d.copy(gpsCalibrations = d.gpsCalibrations + (projectId to cal))
    }

    fun clearCalibration(projectId: String) = update { d ->
        d.copy(gpsCalibrations = d.gpsCalibrations - projectId)
    }

    // ---------------- 段落 ----------------
    fun section(id: String): Section? = data.sections.find { it.id == id }

    fun sectionsOf(projectId: String, visaType: String? = null): List<Section> =
        data.sections
            .filter { s ->
                s.projectId == projectId && (
                    visaType == null ||
                        s.visaType == visaType ||
                        (s.visaType.isBlank() && (visaType == Dict.DEFAULT_VISA_TYPE || countRecords(s.id, visaType) > 0))
                    )
            }
            .sortedBy { it.createdAt }

    fun countRecordsInProject(projectId: String, visaType: String? = null): Int {
        val secIds = data.sections.filter { it.projectId == projectId }.map { it.id }.toSet()
        return data.records.count { it.sectionId in secIds && (visaType == null || it.visaType == visaType) }
    }

    fun addSection(s: Section) = update { it.copy(sections = it.sections + s) }

    fun updateSection(s: Section) = update { d -> d.copy(sections = d.sections.map { if (it.id == s.id) s else it }) }

    fun deleteSection(id: String) {
        deleteRecordsWhere { it.sectionId == id }
        update { d -> d.copy(sections = d.sections.filter { it.id != id }) }
    }

    // ---------------- 签证类型字典 ----------------
    fun visaTypes(): List<String> = data.visaTypes.ifEmpty { Dict.defaultVisaTypes }

    fun visaTypesForProject(projectId: String): List<String> {
        val secs = data.sections.filter { it.projectId == projectId }
        val secIds = secs.map { it.id }.toSet()
        val fromSecs = secs.map { it.visaType }.filter { it.isNotBlank() }
        val fromRecs = data.records.filter { it.sectionId in secIds }.map { it.visaType }.filter { it.isNotBlank() }
        return (visaTypes() + fromSecs + fromRecs).distinct()
    }

    fun addVisaType(name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        update { d ->
            val cur = d.visaTypes.ifEmpty { Dict.defaultVisaTypes }
            if (n in cur) d else d.copy(visaTypes = cur + n)
        }
    }

    fun renameVisaType(oldName: String, newName: String) {
        val n = newName.trim()
        if (n.isEmpty() || n == oldName) return
        update { d ->
            val cur = d.visaTypes.ifEmpty { Dict.defaultVisaTypes }
            val next = if (oldName in cur) {
                cur.map { if (it == oldName) n else it }.distinct()
            } else {
                (cur + n).distinct()
            }
            val oldDiseases = d.diseasesByVisaType[oldName] ?: Dict.defaultDiseasesFor(oldName)
            val existingNew = d.diseasesByVisaType[n].orEmpty()
            val mergedDiseases = (existingNew + oldDiseases).distinct()
            val nextMap = (d.diseasesByVisaType - oldName) + (n to mergedDiseases)
            val updatedSections = d.sections.map { s ->
                if (s.visaType == oldName) s.copy(visaType = n) else s
            }
            val updatedRecords = d.records.map { r ->
                if (r.visaType == oldName) r.copy(visaType = n) else r
            }
            d.copy(
                visaTypes = next,
                diseasesByVisaType = nextMap,
                sections = updatedSections,
                records = updatedRecords,
            )
        }
    }

    fun deleteVisaType(name: String) {
        update { d ->
            val cur = d.visaTypes.ifEmpty { Dict.defaultVisaTypes }
            if (cur.size <= 1) d else d.copy(visaTypes = cur.filter { it != name })
        }
    }

    // ---------------- 病害类型与计量单位 ----------------
    fun diseasesFor(visaType: String): List<String> =
        data.diseasesByVisaType[visaType] ?: Dict.defaultDiseasesFor(visaType)

    fun diseasesForSection(sectionId: String, visaType: String): List<String> {
        val fromRecords = data.records
            .filter { it.sectionId == sectionId && it.visaType == visaType }
            .map { it.diseaseType }
            .filter { it.isNotBlank() }
        return (diseasesFor(visaType) + fromRecords).distinct()
    }

    fun unitOf(disease: String): String =
        data.diseaseSpecs[disease]?.unit?.ifBlank { null } ?: Dict.defaultUnitOf(disease)

    fun quantityLabel(disease: String): String =
        data.diseaseSpecs[disease]?.label?.ifBlank { null } ?: Dict.defaultQuantityLabel(disease)

    fun addDiseaseType(visaType: String, name: String, label: String, unit: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        val spec = DiseaseSpec(
            label = label.trim().ifEmpty { "工程量" },
            unit = unit.trim().ifEmpty { "㎡" },
        )
        update { d ->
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
        val spec = DiseaseSpec(
            label = label.trim().ifEmpty { "工程量" },
            unit = unit.trim().ifEmpty { "㎡" },
        )
        update { d ->
            val cur = d.diseasesByVisaType[visaType] ?: Dict.defaultDiseasesFor(visaType)
            val nextList = if (oldName in cur) {
                cur.map { if (it == oldName) n else it }.distinct()
            } else {
                (cur + n).distinct()
            }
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
                    if (r.visaType == visaType && r.diseaseType == oldName) r.copy(diseaseType = n) else r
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
        update { d ->
            val cur = d.diseasesByVisaType[visaType] ?: Dict.defaultDiseasesFor(visaType)
            d.copy(diseasesByVisaType = d.diseasesByVisaType + (visaType to cur.filter { it != name }))
        }
    }

    fun moveDiseaseType(visaType: String, fromIndex: Int, toIndex: Int) {
        update { d ->
            val cur = d.diseasesByVisaType[visaType] ?: Dict.defaultDiseasesFor(visaType)
            if (fromIndex !in cur.indices || toIndex !in cur.indices || fromIndex == toIndex) return@update d
            val next = cur.toMutableList()
            val item = next.removeAt(fromIndex)
            next.add(toIndex, item)
            d.copy(diseasesByVisaType = d.diseasesByVisaType + (visaType to next))
        }
    }

    // ---------------- 记录 ----------------
    fun record(id: String): Record? = data.records.find { it.id == id }

    fun recordsOf(sectionId: String, visaType: String, disease: String): List<Record> =
        data.records
            .filter { it.sectionId == sectionId && it.visaType == visaType && it.diseaseType == disease }
            .sortedWith(
                compareBy<Record>({ Dict.directions.indexOf(it.direction) }, { Chainage.sortKey(it.chainage) }, { it.createdAt })
            )

    fun countRecords(sectionId: String, visaType: String? = null, disease: String? = null): Int =
        data.records.count {
            it.sectionId == sectionId && (visaType == null || it.visaType == visaType) &&
                (disease == null || it.diseaseType == disease)
        }

    fun createRecord(sectionId: String, visaType: String, disease: String, direction: String): String {
        val r = Record(sectionId = sectionId, visaType = visaType, diseaseType = disease, direction = direction)
        update { it.copy(records = it.records + r) }
        return r.id
    }

    fun updateRecord(id: String, f: (Record) -> Record) = update { d ->
        d.copy(records = d.records.map { if (it.id == id) f(it).copy(updatedAt = System.currentTimeMillis()) else it })
    }

    fun deleteRecord(id: String) = deleteRecordsWhere { it.id == id }

    private fun deleteRecordsWhere(pred: (Record) -> Boolean) {
        val (del, keep) = data.records.partition(pred)
        if (del.isEmpty()) return
        del.flatMap { it.photos }.forEach { File(photoDir, it.fileName).delete() }
        update { it.copy(records = keep) }
    }

    // ---------------- 照片类型字典 ----------------
    fun photoTypes(): List<String> = data.photoTypes.ifEmpty { Dict.defaultPhotoTypes }

    fun addPhotoType(name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        update { d ->
            val cur = d.photoTypes.ifEmpty { Dict.defaultPhotoTypes }
            if (n in cur) d else d.copy(photoTypes = cur + n)
        }
    }

    fun renamePhotoType(oldName: String, newName: String) {
        val n = newName.trim()
        if (n.isEmpty() || n == oldName) return
        update { d ->
            val cur = d.photoTypes.ifEmpty { Dict.defaultPhotoTypes }
            val next = cur.map { if (it == oldName) n else it }.distinct()
            val updatedRecords = d.records.map { r ->
                if (r.photos.any { it.type == oldName }) {
                    r.copy(photos = r.photos.map { p -> if (p.type == oldName) p.copy(type = n) else p })
                } else {
                    r
                }
            }
            d.copy(photoTypes = next, records = updatedRecords)
        }
    }

    fun deletePhotoType(name: String) {
        update { d ->
            val cur = d.photoTypes.ifEmpty { Dict.defaultPhotoTypes }
            if (cur.size <= 1) d else d.copy(photoTypes = cur.filter { it != name })
        }
    }

    fun resetPhotoTypes() = update { it.copy(photoTypes = Dict.defaultPhotoTypes) }

    fun movePhotoType(fromIndex: Int, toIndex: Int) {
        update { d ->
            val cur = d.photoTypes.ifEmpty { Dict.defaultPhotoTypes }
            if (fromIndex !in cur.indices || toIndex !in cur.indices || fromIndex == toIndex) return@update d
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
        update { d ->
            val cur = d.methodsByDisease[disease] ?: Dict.defaultMethods(disease)
            if (n in cur) d else d.copy(methodsByDisease = d.methodsByDisease + (disease to (cur + n)))
        }
    }

    fun renameMethod(disease: String, oldName: String, newName: String) {
        val n = newName.trim()
        if (n.isEmpty() || n == oldName) return
        update { d ->
            val cur = d.methodsByDisease[disease] ?: Dict.defaultMethods(disease)
            val next = cur.map { if (it == oldName) n else it }.distinct()
            d.copy(methodsByDisease = d.methodsByDisease + (disease to next))
        }
    }

    fun deleteMethod(disease: String, name: String) {
        update { d ->
            val cur = d.methodsByDisease[disease] ?: Dict.defaultMethods(disease)
            d.copy(methodsByDisease = d.methodsByDisease + (disease to cur.filter { it != name }))
        }
    }

    fun resetMethods(disease: String) = update { d ->
        d.copy(methodsByDisease = d.methodsByDisease - disease)
    }

    fun moveMethod(disease: String, fromIndex: Int, toIndex: Int) {
        update { d ->
            val cur = d.methodsByDisease[disease] ?: Dict.defaultMethods(disease)
            if (fromIndex !in cur.indices || toIndex !in cur.indices || fromIndex == toIndex) return@update d
            val next = cur.toMutableList()
            val item = next.removeAt(fromIndex)
            next.add(toIndex, item)
            d.copy(methodsByDisease = d.methodsByDisease + (disease to next))
        }
    }

    // ---------------- 照片 ----------------
    fun photoFile(p: Photo): File = File(photoDir, p.fileName)

    fun addPhoto(recordId: String, type: String, fileName: String) {
        if (record(recordId) == null) {
            File(photoDir, fileName).delete()
            return
        }
        updateRecord(recordId) { it.copy(photos = it.photos + Photo(type = type, fileName = fileName)) }
    }

    fun changePhotoType(recordId: String, photoId: String, newType: String) {
        val n = newType.trim()
        if (n.isEmpty()) return
        updateRecord(recordId) { r ->
            r.copy(photos = r.photos.map { p -> if (p.id == photoId) p.copy(type = n) else p })
        }
    }

    fun deletePhoto(recordId: String, photoId: String) {
        val p = record(recordId)?.photos?.find { it.id == photoId } ?: return
        File(photoDir, p.fileName).delete()
        updateRecord(recordId) { r -> r.copy(photos = r.photos.filter { it.id != photoId }) }
    }

    private fun newPhotoName(): String =
        "IMG_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(Date()) + "_" + newId().take(6) + ".jpg"

    /** 拍照前登记待写入的照片（防止相机期间 App 被系统回收导致照片丢失） */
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
        // 只有照片已经写好时才恢复；否则保留登记，等待相机结果回调
        if (f != null && f.exists() && f.length() > 0) finishCapture(true)
    }

    /** 从相册复制照片到私有目录，返回文件名（需在 IO 线程调用） */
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
}
