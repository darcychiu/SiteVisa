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
            if (data.projects.isEmpty()) {
                data = data.copy(projects = listOf(Project(name = Dict.DEFAULT_PROJECT)))
                save()
            }
            initialized = true
        }
        recoverPendingCapture()
    }

    @Suppress("SENSELESS_COMPARISON", "UNNECESSARY_SAFE_CALL")
    private fun load(): AppData {
        if (!dataFile.exists()) return AppData()
        return try {
            val d = gson.fromJson(dataFile.readText(), AppData::class.java) ?: AppData()
            val types = d.photoTypes?.filter { it.isNotBlank() }?.distinct().orEmpty()
            AppData(
                projects = d.projects ?: emptyList(),
                sections = d.sections ?: emptyList(),
                records = (d.records ?: emptyList()).map { r -> if (r.photos == null) r.copy(photos = emptyList()) else r },
                photoTypes = if (types.isEmpty()) Dict.defaultPhotoTypes else types,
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

    fun sectionsOf(projectId: String): List<Section> =
        data.sections.filter { it.projectId == projectId }.sortedBy { it.createdAt }

    fun addSection(s: Section) = update { it.copy(sections = it.sections + s) }

    fun updateSection(s: Section) = update { d -> d.copy(sections = d.sections.map { if (it.id == s.id) s else it }) }

    fun deleteSection(id: String) {
        deleteRecordsWhere { it.sectionId == id }
        update { d -> d.copy(sections = d.sections.filter { it.id != id }) }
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
