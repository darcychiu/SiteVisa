package com.lnstin.sitevisa.sync

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import com.lnstin.sitevisa.data.AppData
import com.lnstin.sitevisa.data.GpsCalibration
import com.lnstin.sitevisa.data.Photo
import com.lnstin.sitevisa.data.Project
import com.lnstin.sitevisa.data.ProjectAlignment
import com.lnstin.sitevisa.data.Repo
import com.lnstin.sitevisa.data.Section
import com.lnstin.sitevisa.data.SyncAccount
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class RemoteRecord(
    val id: String = "",
    val sectionId: String = "",
    val visaType: String = "",
    val diseaseType: String = "",
    val direction: String = "",
    val chainage: String = "",
    val part: String = "",
    val quantity: String = "",
    val method: String = "",
    val remark: String = "",
    val createdAt: Long = 0L,
    val createdBy: String = "",
    val updatedAt: Long = 0L,
    val updatedBy: String = "",
    val deletedAt: Long? = null,
)

data class RemotePhoto(
    val id: String = "",
    val recordId: String = "",
    val type: String = "",
    val fileName: String = "",
    val takenAt: Long = 0L,
    val uploadedBy: String = "",
    val hasFile: Boolean = false,
    val updatedAt: Long = 0L,
    val deletedAt: Long? = null,
)

data class RemoteProcessRecord(
    val id: String = "",
    val projectId: String = "",
    val processName: String = "",
    val direction: String = "",
    val startChainage: String = "",
    val endChainage: String = "",
    val part: String = "",
    val workDate: String = "",
    val remark: String = "",
    val createdAt: Long = 0L,
    val createdBy: String = "",
    val updatedAt: Long = 0L,
    val updatedBy: String = "",
    val deletedAt: Long? = null,
)

private data class PullResponse(
    val latestSeq: Long = 0L,
    val projects: List<Project> = emptyList(),
    val sections: List<Section> = emptyList(),
    val records: List<RemoteRecord> = emptyList(),
    val processRecords: List<RemoteProcessRecord> = emptyList(),
    val photos: List<RemotePhoto> = emptyList(),
    val configs: List<RemoteConfig> = emptyList(),
)

private data class RemoteConfig(
    val key: String = "",
    val value: Any? = null,
    val updatedAt: Long = 0L,
    val updatedBy: String = "",
)

data class StorageStats(
    val photoCount: Int = 0,
    val photoBytes: Long = 0L,
    val thumbBytes: Long = 0L,
    val dbBytes: Long = 0L,
    val appUsedBytes: Long = 0L,
    val diskTotalBytes: Long = 0L,
    val diskUsedBytes: Long = 0L,
    val diskFreeBytes: Long = 0L,
)

private data class PushRejected(val type: String = "", val id: String = "", val reason: String = "")
private data class PushResponse(val latestSeq: Long = 0L, val rejected: List<PushRejected> = emptyList())

object SyncManager {
    private val gson = Gson()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val jpgMedia = "image/jpeg".toMediaType()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()

    private lateinit var prefs: SharedPreferences
    private var initialized = false
    private var debounceJob: Job? = null
    private var reconnectJob: Job? = null
    private var ws: WebSocket? = null
    private var wsEpoch = 0
    private var inForeground = false
    private var reconnectAttempt = 0

    var account by mutableStateOf(SyncAccount())
        private set
    var syncing by mutableStateOf(false)
        private set
    var wsConnected by mutableStateOf(false)
        private set
    var lastError by mutableStateOf<String?>(null)
        private set

    val isLoggedIn: Boolean get() = account.isLoggedIn

    fun currentUserName(): String = account.userName

    fun canDelete(createdBy: String): Boolean =
        !isLoggedIn || account.isAdmin || createdBy.isBlank() || createdBy == account.userName

    fun init(ctx: Context) {
        if (initialized) return
        prefs = ctx.applicationContext.getSharedPreferences("sync", Context.MODE_PRIVATE)
        val raw = prefs.getString("account_json", null)
        if (!raw.isNullOrBlank()) {
            runCatching { gson.fromJson(raw, SyncAccount::class.java) }.getOrNull()?.let {
                account = it
            }
        }
        initialized = true
    }

    private fun saveAccount(acc: SyncAccount) {
        account = acc
        prefs.edit().putString("account_json", gson.toJson(acc)).apply()
    }

    fun normalizeServerUrl(input: String): String {
        var s = input.trim().trimEnd('/')
        if (s.isNotEmpty() && !s.startsWith("http://", true) && !s.startsWith("https://", true)) {
            s = "https://$s"
        }
        return s
    }

    fun pendingCount(d: AppData = Repo.data): Int {
        var n = 0
        n += d.projects.count { it.dirty }
        n += d.sections.count { it.dirty }
        n += d.records.count { it.dirty }
        n += d.processRecords.count { it.dirty }
        for (r in d.records) {
            if (r.deletedAt == null) {
                n += r.photos.count { ph ->
                    ph.deletedAt == null && !ph.uploaded && Repo.photoFile(ph).exists()
                }
            }
        }
        for (pr in d.processRecords) {
            if (pr.deletedAt == null) {
                n += pr.photos.count { ph ->
                    ph.deletedAt == null && !ph.uploaded && Repo.photoFile(ph).exists()
                }
            }
        }
        if (d.configDirty) n++
        return n
    }

    fun statusSummary(d: AppData = Repo.data): String {
        if (!isLoggedIn) return "单机模式（点击登录即可多人实时同步）"
        val roleLabel = if (account.isAdmin) "管理员" else "成员"
        val netLabel = when {
            syncing -> "同步中…"
            wsConnected -> "实时在线"
            else -> "已登录（等待连接）"
        }
        val pending = pendingCount(d)
        val pStr = if (pending > 0) " · 待上传 $pending 项" else " · 已同步"
        return "$netLabel · ${account.userName}($roleLabel)$pStr"
    }

    fun onAppForeground() {
        inForeground = true
        if (isLoggedIn) {
            connectWs()
            scope.launch { syncNow() }
        }
    }

    fun onAppBackground() {
        inForeground = false
        disconnectWs()
    }

    suspend fun login(serverUrlInput: String, nameInput: String, passcodeInput: String): Result<SyncAccount> =
        withContext(Dispatchers.IO) {
            val baseUrl = normalizeServerUrl(serverUrlInput)
            if (baseUrl.isBlank()) return@withContext Result.failure(IllegalArgumentException("请输入服务器地址"))
            val bodyJson = gson.toJson(mapOf("name" to nameInput.trim(), "passcode" to passcodeInput.trim()))
            val req = Request.Builder()
                .url("$baseUrl/api/auth/login")
                .post(bodyJson.toRequestBody(jsonMedia))
                .build()
            try {
                client.newCall(req).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val detail = runCatching {
                            JsonParser.parseString(text).asJsonObject.get("detail")?.asString
                        }.getOrNull() ?: "登录失败 (HTTP ${resp.code})"
                        return@withContext Result.failure(IOException(detail))
                    }
                    val obj = JsonParser.parseString(text).asJsonObject
                    val acc = SyncAccount(
                        serverUrl = baseUrl,
                        userName = obj.get("name").asString,
                        role = obj.get("role").asString,
                        token = obj.get("token").asString,
                        lastSeq = 0L,
                    )
                    withContext(Dispatchers.Main) {
                        saveAccount(acc)
                        lastError = null
                    }
                    if (inForeground) connectWs()
                    syncNow()
                    Result.success(acc)
                }
            } catch (e: Exception) {
                Result.failure(IOException(e.message ?: "连接服务器失败"))
            }
        }

    fun logout() {
        disconnectWs()
        lastError = null
        saveAccount(SyncAccount(serverUrl = account.serverUrl, userName = account.userName))
    }

    fun schedulePush(delayMs: Long = 900L) {
        if (!isLoggedIn) return
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(delayMs)
            syncNow()
        }
    }

    suspend fun uploadAllLocalData() {
        if (!isLoggedIn) return
        withContext(Dispatchers.Main) { Repo.markAllLocalDirty() }
        syncNow()
    }

    suspend fun syncNow(): Unit = withContext(Dispatchers.IO) {
        if (!isLoggedIn) return@withContext
        syncMutex.withLock {
            withContext(Dispatchers.Main) { syncing = true }
            try {
                pushMetadataStep()
                uploadPhotosStep()
                pullStep()
                withContext(Dispatchers.Main) { lastError = null }
            } catch (e: UnauthorizedException) {
                withContext(Dispatchers.Main) {
                    lastError = "登录已过期，请重新登录"
                    logout()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    lastError = e.message ?: "同步失败"
                }
            } finally {
                withContext(Dispatchers.Main) { syncing = false }
            }
        }
    }

    private class UnauthorizedException : IOException("401")

    private suspend fun pushMetadataStep() {
        val acc = account
        val snapshot = withContext(Dispatchers.Main) { Repo.data }
        val dirtyProjects = snapshot.projects.filter { it.dirty }
        val dirtySections = snapshot.sections.filter { it.dirty }
        val dirtyRecords = snapshot.records.filter { it.dirty }
        val dirtyProcessRecords = snapshot.processRecords.filter { it.dirty }
        val dirtyPhotos = snapshot.records.flatMap { r ->
            r.photos.filter { it.dirty }.map { ph -> r.id to ph }
        } + snapshot.processRecords.flatMap { pr ->
            pr.photos.filter { it.dirty }.map { ph -> pr.id to ph }
        }
        val configDirty = snapshot.configDirty

        if (dirtyProjects.isEmpty() && dirtySections.isEmpty() && dirtyRecords.isEmpty() &&
            dirtyProcessRecords.isEmpty() && dirtyPhotos.isEmpty() && !configDirty
        ) {
            return
        }

        val configs = if (configDirty) {
            listOf(
                mapOf(
                    "key" to "dicts",
                    "value" to mapOf(
                        "visaTypes" to snapshot.visaTypes,
                        "diseasesByVisaType" to snapshot.diseasesByVisaType,
                        "diseaseSpecs" to snapshot.diseaseSpecs,
                        "photoTypes" to snapshot.photoTypes,
                        "methodsByDisease" to snapshot.methodsByDisease,
                        "processes" to snapshot.processTypes,
                        "processPhotoTypes" to snapshot.processPhotoTypes,
                    ),
                    "updatedAt" to snapshot.configUpdatedAt,
                ),
                mapOf(
                    "key" to "calibrations",
                    "value" to snapshot.gpsCalibrations,
                    "updatedAt" to snapshot.configUpdatedAt,
                ),
                mapOf(
                    "key" to "alignments",
                    "value" to snapshot.alignments,
                    "updatedAt" to snapshot.configUpdatedAt,
                ),
            )
        } else {
            emptyList()
        }

        val payload = mapOf(
            "projects" to dirtyProjects.map { p ->
                mapOf(
                    "id" to p.id, "name" to p.name,
                    "typesConfigured" to p.typesConfigured,
                    "selectedDiseases" to p.selectedDiseases,
                    "selectedProcesses" to p.selectedProcesses,
                    "createdAt" to p.createdAt,
                    "createdBy" to p.createdBy, "updatedAt" to p.updatedAt,
                    "updatedBy" to p.updatedBy, "deletedAt" to p.deletedAt,
                )
            },
            "sections" to dirtySections.map { s ->
                mapOf(
                    "id" to s.id, "projectId" to s.projectId, "visaType" to s.visaType,
                    "direction" to s.direction, "startKm" to s.startKm, "endKm" to s.endKm,
                    "remark" to s.remark, "createdAt" to s.createdAt, "createdBy" to s.createdBy,
                    "updatedAt" to s.updatedAt, "updatedBy" to s.updatedBy, "deletedAt" to s.deletedAt,
                )
            },
            "records" to dirtyRecords.map { r ->
                mapOf(
                    "id" to r.id, "sectionId" to r.sectionId, "visaType" to r.visaType,
                    "diseaseType" to r.diseaseType, "direction" to r.direction,
                    "chainage" to r.chainage, "part" to r.part, "quantity" to r.quantity, "method" to r.method,
                    "remark" to r.remark, "createdAt" to r.createdAt, "createdBy" to r.createdBy,
                    "updatedAt" to r.updatedAt, "updatedBy" to r.updatedBy, "deletedAt" to r.deletedAt,
                )
            },
            "processRecords" to dirtyProcessRecords.map { pr ->
                mapOf(
                    "id" to pr.id, "projectId" to pr.projectId, "processName" to pr.processName,
                    "direction" to pr.direction, "startChainage" to pr.startChainage,
                    "endChainage" to pr.endChainage, "part" to pr.part, "workDate" to pr.workDate,
                    "remark" to pr.remark, "createdAt" to pr.createdAt, "createdBy" to pr.createdBy,
                    "updatedAt" to pr.updatedAt, "updatedBy" to pr.updatedBy, "deletedAt" to pr.deletedAt,
                )
            },
            "photos" to dirtyPhotos.map { (recId, ph) ->
                mapOf(
                    "id" to ph.id, "recordId" to recId, "type" to ph.type,
                    "fileName" to ph.fileName, "takenAt" to ph.takenAt,
                    "uploadedBy" to ph.uploadedBy, "updatedAt" to ph.updatedAt,
                    "deletedAt" to ph.deletedAt,
                )
            },
            "configs" to configs,
        )

        val req = Request.Builder()
            .url("${acc.serverUrl}/api/sync/push")
            .header("Authorization", "Bearer ${acc.token}")
            .post(gson.toJson(payload).toRequestBody(jsonMedia))
            .build()

        client.newCall(req).execute().use { resp ->
            if (resp.code == 401) throw UnauthorizedException()
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IOException("上传失败 (HTTP ${resp.code})")
            val res = gson.fromJson(body, PushResponse::class.java)
            val rejectedIds = res.rejected.map { it.id }.toSet()
            withContext(Dispatchers.Main) {
                Repo.markPushed(
                    projectIds = dirtyProjects.map { it.id }.filter { it !in rejectedIds }.toSet(),
                    sectionIds = dirtySections.map { it.id }.filter { it !in rejectedIds }.toSet(),
                    recordIds = dirtyRecords.map { it.id }.filter { it !in rejectedIds }.toSet(),
                    photoIds = dirtyPhotos.map { it.second.id }.filter { it !in rejectedIds }.toSet(),
                    pushedConfigAt = if (configDirty) snapshot.configUpdatedAt else null,
                    processRecordIds = dirtyProcessRecords.map { it.id }.filter { it !in rejectedIds }.toSet(),
                )
                if (res.rejected.isNotEmpty()) {
                    lastError = res.rejected.joinToString("；") { it.reason }
                }
            }
        }
    }

    private suspend fun uploadPhotosStep() {
        val acc = account
        val toUpload = withContext(Dispatchers.Main) {
            (Repo.data.records.filter { it.deletedAt == null }.flatMap { it.photos } +
                Repo.data.processRecords.filter { it.deletedAt == null }.flatMap { it.photos })
                .filter { it.deletedAt == null && !it.uploaded && Repo.photoFile(it).exists() && Repo.photoFile(it).length() > 0 }
        }
        for (ph in toUpload) {
            val file = Repo.photoFile(ph)
            if (!file.exists()) continue
            val mb = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("file", ph.fileName.ifBlank { "${ph.id}.jpg" }, file.asRequestBody(jpgMedia))
                .build()
            val req = Request.Builder()
                .url("${acc.serverUrl}/api/photos/${URLEncoder.encode(ph.id, "UTF-8")}")
                .header("Authorization", "Bearer ${acc.token}")
                .post(mb)
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 401) throw UnauthorizedException()
                if (resp.isSuccessful) {
                    withContext(Dispatchers.Main) { Repo.markPhotoUploaded(ph.id) }
                }
            }
        }
    }

    private suspend fun pullStep() {
        val acc = account
        val req = Request.Builder()
            .url("${acc.serverUrl}/api/sync/pull?since=${acc.lastSeq}")
            .header("Authorization", "Bearer ${acc.token}")
            .get()
            .build()

        val pull = client.newCall(req).execute().use { resp ->
            if (resp.code == 401) throw UnauthorizedException()
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IOException("拉取失败 (HTTP ${resp.code})")
            gson.fromJson(text, PullResponse::class.java)
        }

        var remoteDicts: Map<String, Any?>? = null
        var remoteDictsAt = 0L
        var remoteCal: Map<String, GpsCalibration>? = null
        var remoteCalAt = 0L
        var remoteAlign: Map<String, ProjectAlignment>? = null
        var remoteAlignAt = 0L

        for (cfg in pull.configs) {
            if (cfg.key == "dicts" && cfg.value is Map<*, *>) {
                @Suppress("UNCHECKED_CAST")
                remoteDicts = cfg.value as Map<String, Any?>
                remoteDictsAt = cfg.updatedAt
            } else if (cfg.key == "calibrations" && cfg.value != null) {
                val type = object : TypeToken<Map<String, GpsCalibration>>() {}.type
                remoteCal = gson.fromJson(gson.toJson(cfg.value), type)
                remoteCalAt = cfg.updatedAt
            } else if (cfg.key == "alignments" && cfg.value != null) {
                val type = object : TypeToken<Map<String, ProjectAlignment>>() {}.type
                remoteAlign = gson.fromJson(gson.toJson(cfg.value), type)
                remoteAlignAt = cfg.updatedAt
            }
        }

        withContext(Dispatchers.Main) {
            Repo.mergeFromServer(
                remoteProjects = pull.projects,
                remoteSections = pull.sections,
                remoteRecords = pull.records,
                remotePhotos = pull.photos,
                remoteDicts = remoteDicts,
                remoteDictsUpdatedAt = remoteDictsAt,
                remoteCalibrations = remoteCal,
                remoteCalUpdatedAt = remoteCalAt,
                remoteProcessRecords = pull.processRecords,
                remoteAlignments = remoteAlign,
                remoteAlignUpdatedAt = remoteAlignAt,
            )
            if (pull.latestSeq > account.lastSeq) {
                saveAccount(account.copy(lastSeq = pull.latestSeq))
            }
        }

        // 后台拉取队友新增照片的缩略图（~25KB/张）
        val missingThumbs = withContext(Dispatchers.Main) {
            (Repo.data.records.filter { it.deletedAt == null }.flatMap { it.photos } +
                Repo.data.processRecords.filter { it.deletedAt == null }.flatMap { it.photos })
                .filter { ph ->
                    ph.deletedAt == null && ph.uploaded &&
                        !Repo.photoFile(ph).exists() && !Repo.thumbFile(ph).exists()
                }
        }
        for (ph in missingThumbs) {
            downloadFile(acc, ph.id, thumb = true, dest = Repo.thumbFile(ph))
        }
    }

    suspend fun fetchStorageStats(): Result<StorageStats> = withContext(Dispatchers.IO) {
        val acc = account
        if (!acc.isLoggedIn) return@withContext Result.failure(IOException("未登录"))
        try {
            val req = Request.Builder()
                .url("${acc.serverUrl}/api/storage")
                .header("Authorization", "Bearer ${acc.token}")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext Result.failure(IOException("HTTP ${resp.code}"))
                val body = resp.body?.string().orEmpty()
                Result.success(gson.fromJson(body, StorageStats::class.java))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun ensurePhotoFile(p: Photo): Boolean = withContext(Dispatchers.IO) {
        val full = Repo.photoFile(p)
        if (full.exists() && full.length() > 0) return@withContext true
        val acc = account
        if (!acc.isLoggedIn) return@withContext false
        downloadFile(acc, p.id, thumb = false, dest = full)
    }

    private fun downloadFile(acc: SyncAccount, photoId: String, thumb: Boolean, dest: File): Boolean {
        val url = "${acc.serverUrl}/api/photos/${URLEncoder.encode(photoId, "UTF-8")}?thumb=${if (thumb) 1 else 0}"
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${acc.token}")
            .get()
            .build()
        return try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return false
                val body = resp.body ?: return false
                dest.parentFile?.mkdirs()
                val tmp = File(dest.parentFile, dest.name + ".tmp")
                body.byteStream().use { input ->
                    FileOutputStream(tmp).use { out -> input.copyTo(out) }
                }
                if (!tmp.renameTo(dest)) {
                    dest.delete()
                    tmp.renameTo(dest)
                }
                dest.exists() && dest.length() > 0
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun connectWs() {
        val acc = account
        if (!acc.isLoggedIn || !inForeground) return
        reconnectJob?.cancel()
        ws?.cancel()
        val epoch = ++wsEpoch
        val wsBase = when {
            acc.serverUrl.startsWith("https://", true) -> "wss://" + acc.serverUrl.substring(8)
            acc.serverUrl.startsWith("http://", true) -> "ws://" + acc.serverUrl.substring(7)
            else -> "wss://" + acc.serverUrl
        }
        val req = Request.Builder()
            .url("$wsBase/api/ws?token=${URLEncoder.encode(acc.token, "UTF-8")}")
            .build()

        ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (epoch != wsEpoch) return
                reconnectAttempt = 0
                scope.launch(Dispatchers.Main) { wsConnected = true }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (epoch != wsEpoch) return
                val seq = runCatching {
                    JsonParser.parseString(text).asJsonObject.get("seq")?.asLong ?: 0L
                }.getOrDefault(0L)
                if (seq > account.lastSeq) {
                    schedulePush(delayMs = 250L)
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (epoch != wsEpoch) return
                scope.launch(Dispatchers.Main) { wsConnected = false }
                scheduleWsReconnect()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (epoch != wsEpoch) return
                scope.launch(Dispatchers.Main) { wsConnected = false }
                scheduleWsReconnect()
            }
        })
    }

    private fun scheduleWsReconnect() {
        if (!inForeground || !isLoggedIn) return
        reconnectJob?.cancel()
        val waitMs = when (reconnectAttempt) {
            0 -> 3_000L
            1 -> 6_000L
            2 -> 15_000L
            else -> 30_000L
        }
        reconnectAttempt++
        reconnectJob = scope.launch {
            delay(waitMs)
            connectWs()
        }
    }

    private fun disconnectWs() {
        wsEpoch++
        reconnectJob?.cancel()
        ws?.cancel()
        ws = null
        wsConnected = false
    }
}
