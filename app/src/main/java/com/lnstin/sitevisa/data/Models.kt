package com.lnstin.sitevisa.data

import java.util.UUID

fun newId(): String = UUID.randomUUID().toString()

data class Project(
    val id: String = newId(),
    val name: String = "",
    val createdAt: Long = System.currentTimeMillis(),
)

data class Section(
    val id: String = newId(),
    val projectId: String = "",
    val visaType: String = "",
    val direction: String = "上行",
    val startKm: String = "",
    val endKm: String = "",
    val remark: String = "",
    val createdAt: Long = System.currentTimeMillis(),
) {
    val title: String get() = "${direction}K${startKm}~K${endKm}"
}

data class Photo(
    val id: String = newId(),
    val type: String = "",
    val fileName: String = "",
    val takenAt: Long = System.currentTimeMillis(),
)

data class Record(
    val id: String = newId(),
    val sectionId: String = "",
    val visaType: String = "",
    val diseaseType: String = "",
    val direction: String = "上行",
    /** 用户输入的桩号原文（米数，如 14052.089；也兼容 K14+052.089） */
    val chainage: String = "",
    val quantity: String = "",
    val method: String = "",
    val remark: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val photos: List<Photo> = emptyList(),
) {
    fun isBlank(): Boolean =
        chainage.isBlank() && quantity.isBlank() && method.isBlank() && remark.isBlank() && photos.isEmpty()
}

data class GpsCalibration(
    val dx: Double = 0.0,
    val dy: Double = 0.0,
    val refChainage: String = "",
    val refOffset: Double = 0.0,
    val calibratedAt: Long = 0L,
)

data class DiseaseSpec(
    val label: String = "工程量",
    val unit: String = "㎡",
)

data class AppData(
    val projects: List<Project> = emptyList(),
    val sections: List<Section> = emptyList(),
    val records: List<Record> = emptyList(),
    val visaTypes: List<String> = Dict.defaultVisaTypes,
    val diseasesByVisaType: Map<String, List<String>> = emptyMap(),
    val diseaseSpecs: Map<String, DiseaseSpec> = emptyMap(),
    val photoTypes: List<String> = Dict.defaultPhotoTypes,
    val methodsByDisease: Map<String, List<String>> = emptyMap(),
    val gpsCalibrations: Map<String, GpsCalibration> = emptyMap(),
)

/** 字典：默认签证类型 / 病害类型 / 照片类型 / 处置方式 */
object Dict {
    const val DEFAULT_PROJECT = "S36亭枫高速公路长周期综合养护工程（2025-2033年）"
    const val DEFAULT_VISA_TYPE = "路面病害处置"

    val directions = listOf("上行", "下行")
    val defaultVisaTypes = listOf(DEFAULT_VISA_TYPE)
    val defaultDiseaseTypes = listOf("路面裂缝", "坑槽", "龟裂/网裂", "车辙", "沉陷")
    val commonUnits = listOf("㎡", "m", "m³", "处", "块", "个", "套")
    val corePhotoTypes = listOf("铣刨前", "铣刨后", "处置")
    val defaultPhotoTypes = listOf("铣刨前", "铣刨后", "处置", "举牌确认", "其他")

    fun defaultUnitOf(disease: String): String = when (disease) {
        "路面裂缝", "车辙" -> "m"
        else -> "㎡"
    }

    fun defaultQuantityLabel(disease: String): String = when (disease) {
        "路面裂缝" -> "裂缝长度"
        "车辙" -> "长度"
        "坑槽", "龟裂/网裂", "沉陷" -> "面积"
        else -> "工程量"
    }

    fun defaultMethods(disease: String): List<String> = when (disease) {
        "路面裂缝" -> listOf("灌缝", "贴缝", "开槽灌缝", "铣刨加铺")
        "坑槽" -> listOf("挖补", "铣刨加铺", "冷补")
        "龟裂/网裂" -> listOf("铣刨加铺", "挖补", "贴缝")
        "车辙" -> listOf("铣刨加铺", "微表处")
        "沉陷" -> listOf("铣刨加铺", "挖补", "注浆")
        else -> listOf("铣刨加铺", "挖补", "灌缝", "修补")
    }
}
