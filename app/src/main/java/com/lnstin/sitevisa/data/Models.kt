package com.lnstin.sitevisa.data

import java.util.UUID

fun newId(): String = UUID.randomUUID().toString()

data class Project(
    val id: String = newId(),
    val name: String = "",
    val typesConfigured: Boolean = false,
    val selectedDiseases: Map<String, List<String>>? = null,
    val selectedProcesses: List<String>? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val createdBy: String = "",
    val updatedAt: Long = createdAt,
    val updatedBy: String = "",
    val deletedAt: Long? = null,
    val dirty: Boolean = false,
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
    val createdBy: String = "",
    val updatedAt: Long = createdAt,
    val updatedBy: String = "",
    val deletedAt: Long? = null,
    val dirty: Boolean = false,
) {
    val title: String
        get() {
            val s = startKm.trim()
            val e = endKm.trim()
            val km = when {
                s.isNotEmpty() && e.isNotEmpty() -> "K${s}~K${e}"
                s.isNotEmpty() -> "K$s"
                e.isNotEmpty() -> "K$e"
                else -> ""
            }
            val combined = "${direction.trim()}$km"
            return when {
                combined.isNotEmpty() -> combined
                remark.trim().isNotEmpty() -> remark.trim()
                else -> "未命名段落"
            }
        }
}

data class Photo(
    val id: String = newId(),
    val type: String = "",
    val fileName: String = "",
    val takenAt: Long = System.currentTimeMillis(),
    val uploadedBy: String = "",
    val uploaded: Boolean = false,
    val updatedAt: Long = takenAt,
    val deletedAt: Long? = null,
    val dirty: Boolean = false,
)

data class Record(
    val id: String = newId(),
    val sectionId: String = "",
    val visaType: String = "",
    val diseaseType: String = "",
    val direction: String = "",
    /** 用户输入的桩号原文（米数，如 14052.089；也兼容 K14+052.089） */
    val chainage: String = "",
    val part: String = "",
    val quantity: String = "",
    val method: String = "",
    val remark: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val createdBy: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
    val updatedBy: String = "",
    val deletedAt: Long? = null,
    val dirty: Boolean = false,
    val photos: List<Photo> = emptyList(),
) {
    fun isBlank(): Boolean =
        chainage.isBlank() && part.isBlank() && quantity.isBlank() && method.isBlank() && remark.isBlank() &&
            photos.none { it.deletedAt == null }
}

data class ProcessRecord(
    val id: String = newId(),
    val projectId: String = "",
    val processName: String = "",
    val direction: String = "",
    val startChainage: String = "",
    val endChainage: String = "",
    val part: String = "",
    val workDate: String = "",
    val remark: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val createdBy: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
    val updatedBy: String = "",
    val deletedAt: Long? = null,
    val dirty: Boolean = false,
    val photos: List<Photo> = emptyList(),
) {
    fun isBlank(): Boolean =
        startChainage.isBlank() && endChainage.isBlank() && part.isBlank() && remark.isBlank() &&
            photos.none { it.deletedAt == null }
}

data class CurveElement(
    val ks: Double = 0.0,
    val ke: Double = 0.0,
    val rs: Double = 0.0,
    val re: Double = 0.0,
    val dir: Int = 0, // -1 左转, 0 直线, +1 右转
)

data class ProjectAlignment(
    val name: String = "",
    val centralMeridianDeg: Double = 121.0 + 27.0 / 60.0 + 52.0 / 3600.0,
    val originLatDeg: Double = 31.0 + 14.0 / 60.0 + 7.0 / 3600.0,
    val originLonDeg: Double = 121.0 + 28.0 / 60.0 + 1.0 / 3600.0,
    val scaleFactor: Double = 1.0 + 16.32 / 6371000.0,
    val anchorS1: Double = 386.16,
    val anchorX1: Double = -38809.595,
    val anchorY1: Double = -24861.022,
    val anchorS2: Double = 20738.84,
    val anchorX2: Double = -42549.825,
    val anchorY2: Double = -44526.318,
    val elements: List<CurveElement> = emptyList(),
)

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

data class SyncAccount(
    val serverUrl: String = "",
    val userName: String = "",
    val role: String = "member",
    val token: String = "",
    val lastSeq: Long = 0L,
) {
    val isLoggedIn: Boolean get() = serverUrl.isNotBlank() && token.isNotBlank()
    val isAdmin: Boolean get() = role == "admin"
}

data class AppData(
    val presetVersion: Int = Dict.PRESET_VERSION,
    val projects: List<Project> = emptyList(),
    val sections: List<Section> = emptyList(),
    val records: List<Record> = emptyList(),
    val processRecords: List<ProcessRecord> = emptyList(),
    val visaTypes: List<String> = Dict.defaultVisaTypes,
    val diseasesByVisaType: Map<String, List<String>> = emptyMap(),
    val diseaseSpecs: Map<String, DiseaseSpec> = emptyMap(),
    val photoTypes: List<String> = Dict.defaultPhotoTypes,
    val methodsByDisease: Map<String, List<String>> = emptyMap(),
    val processTypes: List<String> = Dict.defaultProcesses,
    val processPhotoTypes: List<String> = Dict.defaultProcessPhotoTypes,
    val gpsCalibrations: Map<String, GpsCalibration> = emptyMap(),
    val alignments: Map<String, ProjectAlignment> = emptyMap(),
    val configUpdatedAt: Long = 0L,
    val configDirty: Boolean = false,
)

/** 字典：默认签证类型 / 病害类型 / 照片类型 / 处置方案 */
object Dict {
    const val PRESET_VERSION = 3
    const val DEFAULT_PROJECT = "S36亭枫高速公路长周期综合养护工程（2025-2033年）"
    const val DEFAULT_VISA_TYPE = "路面病害处置"

    val directions = listOf("上行", "下行")
    val defaultVisaTypes = listOf(
        "路面病害处置",
        "桥梁病害处置",
        "路基与排水病害处置",
        "交安及附属设施处置",
    )
    val commonUnits = listOf("㎡", "m", "m³", "处", "块", "个", "套")
    val corePhotoTypes = listOf("铣刨前", "铣刨后", "处置")
    val defaultPhotoTypes = listOf("铣刨前", "铣刨后", "处置", "举牌确认", "其他")
    val defaultProcessPhotoTypes = listOf("施工前", "施工中", "施工后", "检测", "举牌")
    val defaultProcesses = listOf(
        "沥青路面铣刨",
        "透层/粘层/封层洒布",
        "沥青下面层摊铺碾压",
        "沥青中面层摊铺碾压",
        "沥青上面层摊铺碾压",
        "沥青冷再生/热再生",
        "微表处/超薄磨耗层",
        "路面灌缝/贴缝",
        "桥面防水粘结层施工",
        "水稳基层摊铺碾压",
        "级配碎石底基层施工",
        "水泥混凝土路面浇筑/切缝",
        "桥梁伸缩缝安装",
        "桥面铺装钢筋/混凝土",
        "支座更换/顶升",
        "路基边坡防护砌筑",
        "排水边沟/盲沟施工",
        "交通标线施划",
        "波形护栏安装",
        "交通标志/隔音屏安装",
    )

    fun defaultDiseasesFor(visaType: String): List<String> = when (visaType) {
        "路面病害处置" -> listOf(
            "路面裂缝", "坑槽", "龟裂/网裂", "车辙", "沉陷",
            "拥包/推移", "松散/麻面", "泛油", "修补损坏", "桥头跳车", "路面唧浆",
        )
        "桥梁病害处置" -> listOf(
            "伸缩缝损坏", "桥面铺装破损", "混凝土破损/露筋", "梁板/墩台裂缝",
            "支座病害", "泄水孔/排水管堵塞损坏", "桥面护栏损坏",
        )
        "路基与排水病害处置" -> listOf(
            "边坡滑塌/水毁", "边沟/排水沟破损", "路肩/路缘石损坏", "挡土墙/护面墙病害",
        )
        "交安及附属设施处置" -> listOf(
            "波形护栏损坏", "标线磨损/缺失", "交通标志/轮廓标损坏", "防眩板/隔离栅损坏", "声屏障损坏",
        )
        else -> emptyList()
    }

    fun defaultUnitOf(disease: String): String = when (disease) {
        "路面裂缝", "车辙", "伸缩缝损坏", "梁板/墩台裂缝", "桥面护栏损坏",
        "边沟/排水沟破损", "路肩/路缘石损坏", "波形护栏损坏" -> "m"
        "支座病害" -> "个"
        "泄水孔/排水管堵塞损坏", "交通标志/轮廓标损坏", "防眩板/隔离栅损坏" -> "处"
        else -> "㎡"
    }

    fun defaultQuantityLabel(disease: String): String = when (disease) {
        "路面裂缝", "梁板/墩台裂缝" -> "裂缝长度"
        "车辙", "伸缩缝损坏", "桥面护栏损坏", "边沟/排水沟破损", "路肩/路缘石损坏", "波形护栏损坏" -> "长度"
        "支座病害", "泄水孔/排水管堵塞损坏", "交通标志/轮廓标损坏", "防眩板/隔离栅损坏" -> "数量"
        "坑槽", "龟裂/网裂", "沉陷", "拥包/推移", "松散/麻面", "泛油", "修补损坏",
        "桥头跳车", "路面唧浆", "桥面铺装破损", "混凝土破损/露筋",
        "边坡滑塌/水毁", "挡土墙/护面墙病害", "标线磨损/缺失", "声屏障损坏" -> "面积"
        else -> "工程量"
    }

    fun defaultMethods(disease: String): List<String> = when (disease) {
        "路面裂缝" -> listOf("开槽灌缝", "贴缝", "压力灌缝", "防裂贴+铣刨加铺", "局部铣刨加铺")
        "坑槽" -> listOf("热料挖补", "冷料修补", "铣刨加铺", "基层补强+面层重铺")
        "龟裂/网裂" -> listOf("单层铣刨加铺", "双层铣刨加铺", "基层换填+面层重铺", "贴缝处治")
        "车辙" -> listOf("铣刨加铺", "微表处", "精铣刨", "上面层罩面")
        "沉陷" -> listOf("铣刨加铺调平", "基层注浆加固", "挖除换填+重铺", "热沥青填补调平")
        "拥包/推移" -> listOf("铣刨重铺", "精铣刨拉毛", "基层处治+面层重铺")
        "松散/麻面" -> listOf("雾封层", "微表处", "薄层罩面", "铣刨重铺")
        "泛油" -> listOf("撒布集料碾压", "精铣刨", "微表处", "铣刨重铺")
        "修补损坏" -> listOf("挖除重新热补", "扩边铣刨加铺", "基层补强+重铺")
        "桥头跳车" -> listOf("注浆抬升加固", "铣刨加铺顺坡", "搭板修复+罩面")
        "路面唧浆" -> listOf("基层注浆", "挖除基层换填+重铺", "增设边缘排水+重铺")
        "伸缩缝损坏" -> listOf("更换止水胶带", "过渡段混凝土修补", "型钢焊接修复", "整体更换伸缩缝")
        "桥面铺装破损" -> listOf("局部铣刨重铺", "防水粘结层修复+重铺", "环氧沥青修补", "混凝土调平层修补")
        "混凝土破损/露筋" -> listOf("凿除除锈+聚合物砂浆修补", "环氧砂浆修补", "阻锈剂涂刷+高强砂浆修补")
        "梁板/墩台裂缝" -> listOf("表面封闭", "低压压力灌浆", "粘贴碳纤维布加固", "粘贴钢板加固")
        "支座病害" -> listOf("支座清理养护", "顶升调整复位", "顶升更换支座")
        "泄水孔/排水管堵塞损坏" -> listOf("疏通清理", "更换泄水管", "防渗封堵修复")
        "桥面护栏损坏" -> listOf("混凝土修复", "防腐涂装修复", "局部拆除重建")
        "边坡滑塌/水毁" -> listOf("浆砌片石修复", "生态袋/植草护坡", "混凝土网格护坡", "土方回填夯实")
        "边沟/排水沟破损" -> listOf("清淤疏通", "勾缝抹面修复", "拆除重砌/现浇", "盖板更换")
        "路肩/路缘石损坏" -> listOf("更换路缘石", "路肩硬化修复", "混凝土重新浇筑")
        "挡土墙/护面墙病害" -> listOf("勾缝封闭", "泄水孔疏通增设", "注浆加固", "局部拆砌")
        "波形护栏损坏" -> listOf("更换护栏板", "更换立柱及防阻块", "校正调直", "防腐补漆")
        "标线磨损/缺失" -> listOf("热熔标线重划", "双组份标线重划", "旧标线清除+重划")
        "交通标志/轮廓标损坏" -> listOf("更换反光膜", "更换标志牌面", "更换轮廓标/道钉", "立柱扶正加固")
        "防眩板/隔离栅损坏" -> listOf("更换防眩板", "更换隔离栅网片", "立柱更换加固", "焊接修复")
        "声屏障损坏" -> listOf("更换吸声屏板", "立柱加固修复", "密封胶条更换")
        else -> listOf("铣刨加铺", "挖补", "灌缝", "修补", "更换")
    }
}
