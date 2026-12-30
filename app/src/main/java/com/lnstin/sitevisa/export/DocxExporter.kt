package com.lnstin.sitevisa.export

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.lnstin.sitevisa.data.Dict
import com.lnstin.sitevisa.data.Photo
import com.lnstin.sitevisa.data.ProcessRecord
import com.lnstin.sitevisa.data.Project
import com.lnstin.sitevisa.data.Record
import com.lnstin.sitevisa.data.Repo
import com.lnstin.sitevisa.data.Section
import com.lnstin.sitevisa.util.Chainage
import com.lnstin.sitevisa.util.fmtDate
import com.lnstin.sitevisa.util.fmtNum
import com.lnstin.sitevisa.util.fmtTime
import com.lnstin.sitevisa.util.totalQuantity
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.max

data class ExportResult(val file: File, val savedLocation: String, val count: Int)

/**
 * 直接生成 .docx（Office Open XML），支持单病害导出与多病害汇总导出。
 */
object DocxExporter {
    const val MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

    fun export(
        ctx: Context,
        project: Project,
        section: Section,
        visaType: String,
        disease: String,
        records: List<Record>,
    ): ExportResult = exportMulti(ctx, project, section, visaType, listOf(disease to records))

    fun exportMulti(
        ctx: Context,
        project: Project,
        section: Section,
        visaType: String,
        groups: List<Pair<String, List<Record>>>,
    ): ExportResult {
        val nonEmpty = groups.filter { it.second.isNotEmpty() }
        require(nonEmpty.isNotEmpty()) { "没有可导出的记录" }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.CHINA).format(Date())
        val baseTitle = if (nonEmpty.size == 1) {
            "${section.title}_${nonEmpty[0].first}_现场签证_$stamp"
        } else {
            "${section.title}_病害汇总_现场签证_$stamp"
        }
        val name = sanitize(baseTitle) + ".docx"
        val dir = File(ctx.cacheDir, "export").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, name)
        DocxBuilder(file, Repo.photoTypes()).build(project, section, visaType, nonEmpty)
        val loc = saveToDownloads(ctx, file, name)
        return ExportResult(file, loc, nonEmpty.sumOf { it.second.size })
    }

    fun exportProcessMulti(
        ctx: Context,
        project: Project,
        groups: List<Pair<String, List<ProcessRecord>>>,
        hideEmptyPhotoCols: Boolean = false,
    ): ExportResult {
        val nonEmpty = groups.filter { it.second.isNotEmpty() }
        require(nonEmpty.isNotEmpty()) { "没有可导出的工序记录" }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.CHINA).format(Date())
        val baseTitle = if (nonEmpty.size == 1) {
            "${project.name}_${nonEmpty[0].first}_工序照片_$stamp"
        } else {
            "${project.name}_工序照片汇总_$stamp"
        }
        val name = sanitize(baseTitle) + ".docx"
        val dir = File(ctx.cacheDir, "export").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, name)
        DocxBuilder(file, Repo.processPhotoTypes()).buildProcess(project, nonEmpty, hideEmptyPhotoCols)
        val loc = saveToDownloads(ctx, file, name)
        return ExportResult(file, loc, nonEmpty.sumOf { it.second.size })
    }

    private fun sanitize(s: String) = s.replace(Regex("[\\\\/:*?\"<>|\\s]"), "_")

    private fun saveToDownloads(ctx: Context, src: File, name: String): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, MIME)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/筑迹")
            }
            val resolver = ctx.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("无法写入下载目录")
            (resolver.openOutputStream(uri) ?: throw IOException("无法写入下载目录")).use { out ->
                src.inputStream().use { it.copyTo(out) }
            }
            "手机存储/Download/筑迹/$name"
        } else {
            val d = File(ctx.getExternalFilesDir(null), "筑迹").apply { mkdirs() }
            val f = File(d, name)
            src.copyTo(f, overwrite = true)
            f.absolutePath
        }
    }

    private fun uriOf(ctx: Context, file: File) =
        FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)

    fun share(ctx: Context, file: File) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = MIME
            putExtra(Intent.EXTRA_STREAM, uriOf(ctx, file))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(intent, "分享 Word 文档"))
    }

    fun open(ctx: Context, file: File) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uriOf(ctx, file), MIME)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            ctx.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(ctx, "未找到可打开 Word 的应用（可安装 WPS），请使用分享", Toast.LENGTH_LONG).show()
        }
    }
}

private class DocxBuilder(private val file: File, private val knownPhotoTypes: List<String>) {
    private val pageContentWidth = 9638 // A4 宽 11906 - 左右边距 2×1134 (twip)
    private val imgWidthEmu = 1872000L  // 5.2 cm
    private var imgCount = 0
    private var docPrId = 0
    private val rels = StringBuilder()
    private lateinit var zip: ZipOutputStream

    fun build(
        project: Project,
        section: Section,
        visaType: String,
        groups: List<Pair<String, List<Record>>>,
    ) {
        ZipOutputStream(FileOutputStream(file)).use { z ->
            zip = z
            val body = StringBuilder()
            if (groups.size == 1) {
                buildSingle(body, project, section, visaType, groups[0].first, groups[0].second)
            } else {
                buildMulti(body, project, section, visaType, groups)
            }

            // ---------- 签字栏 ----------
            body.append(para(run("三、签认", bold = true, size = 24), before = 360, after = 120, keepNext = true))
            val signW = listOf(3212, 3213, 3213)
            val signHeads = listOf("施工单位", "监理单位", "建设单位")
            val signXml = row(signHeads.mapIndexed { j, h ->
                cell(para(run(h, bold = true), align = "center", keepNext = true), signW[j], shade = "F2F2F2")
            }.joinToString("")) + row(
                signW.joinToString("") { w ->
                    cell(
                        para(run("签字："), after = 600) + para(run("日期：　　年　　月　　日")),
                        w, vAlign = "top",
                    )
                },
                height = 1600,
            )
            body.append(table(signW, signXml))

            // ---------- 写入包结构 ----------
            put("[Content_Types].xml", CONTENT_TYPES)
            put("_rels/.rels", ROOT_RELS)
            put(
                "word/_rels/document.xml.rels",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">$rels</Relationships>"""
            )
            put("word/document.xml", DOC_HEAD + body.toString() + SECT_PR + DOC_TAIL)
        }
    }

    fun buildProcess(
        project: Project,
        groups: List<Pair<String, List<ProcessRecord>>>,
        hideEmptyPhotoCols: Boolean = false,
    ) {
        ZipOutputStream(FileOutputStream(file)).use { z ->
            zip = z
            val body = StringBuilder()

            if (groups.size == 1) {
                val (procName, recs) = groups[0]
                body.append(para(run("现场工序照片记录", bold = true, size = 36), align = "center", after = 120))
                body.append(para(run(procName, bold = true, size = 28), align = "center", after = 240))
                appendInfoTable(
                    body,
                    listOf(
                        "项目名称" to project.name,
                        "工序名称" to procName,
                        "记录条数" to "${recs.size} 条",
                        "生成日期" to fmtDate(System.currentTimeMillis()),
                    ),
                )
                body.append(para(run("一、工序记录汇总表", bold = true, size = 24), before = 240, after = 120, keepNext = true))
                appendProcessSummaryTable(body, recs)
                body.append(para(run("二、照片明细", bold = true, size = 24), before = 240, after = 120, keepNext = true))
                appendProcessDetails(body, procName, recs, hideEmptyPhotoCols)
            } else {
                val totalCount = groups.sumOf { it.second.size }
                body.append(para(run("现场工序照片记录", bold = true, size = 36), align = "center", after = 120))
                body.append(para(run("工序照片汇总", bold = true, size = 28), align = "center", after = 240))
                appendInfoTable(
                    body,
                    listOf(
                        "项目名称" to project.name,
                        "汇总工序" to groups.joinToString("、") { "${it.first}(${it.second.size}条)" },
                        "总记录数" to "$totalCount 条",
                        "生成日期" to fmtDate(System.currentTimeMillis()),
                    ),
                )
                body.append(para(run("一、工序数量汇总表", bold = true, size = 24), before = 240, after = 120, keepNext = true))
                val ovW = listOf(900, 4400, 2000, pageContentWidth - 7300)
                val ovHead = listOf("序号", "工序名称", "记录条数", "照片总数")
                val ovSb = StringBuilder()
                ovSb.append(row(ovHead.mapIndexed { i, h ->
                    cell(para(run(h, bold = true, size = 18), align = "center"), ovW[i], shade = "D9E2F3")
                }.joinToString(""), isHeader = true))
                var totalPhotos = 0
                groups.forEachIndexed { idx, (procName, recs) ->
                    val pCnt = recs.sumOf { it.photos.count { ph -> ph.deletedAt == null } }
                    totalPhotos += pCnt
                    val vals = listOf("${idx + 1}", procName, "${recs.size}", "$pCnt 张")
                    ovSb.append(row(vals.mapIndexed { j, v ->
                        cell(para(run(v, size = 18), align = "center"), ovW[j])
                    }.joinToString("")))
                }
                ovSb.append(
                    row(
                        cell(para(run("合　计", bold = true, size = 18), align = "center"), ovW[0] + ovW[1], span = 2, shade = "F2F2F2") +
                            cell(para(run("$totalCount", bold = true, size = 18), align = "center"), ovW[2], shade = "F2F2F2") +
                            cell(para(run("$totalPhotos 张", bold = true, size = 18), align = "center"), ovW[3], shade = "F2F2F2")
                    )
                )
                body.append(table(ovW, ovSb.toString()))

                body.append(para(run("二、分项明细", bold = true, size = 24), before = 240, after = 120, keepNext = true))
                groups.forEachIndexed { idx, (procName, recs) ->
                    body.append(
                        para(
                            run("（${cnNum(idx + 1)}）$procName（共 ${recs.size} 条）", bold = true, size = 22),
                            before = 220, after = 100, keepNext = true,
                        )
                    )
                    appendProcessSummaryTable(body, recs)
                    appendProcessDetails(body, procName, recs, hideEmptyPhotoCols)
                }
            }

            body.append(para(run("三、签认", bold = true, size = 24), before = 320, after = 120, keepNext = true))
            val signW = listOf(3212, 3213, 3213)
            val signXml = row(
                listOf("施工单位", "监理单位", "建设单位").mapIndexed { i, t ->
                    cell(para(run(t, bold = true), align = "center"), signW[i], shade = "F2F2F2")
                }.joinToString(""),
                isHeader = true,
            ) + row(
                signW.joinToString("") { w ->
                    cell(
                        para(run("签字："), after = 600) + para(run("日期：　　年　　月　　日")),
                        w, vAlign = "top",
                    )
                },
                height = 1600,
            )
            body.append(table(signW, signXml))

            put("[Content_Types].xml", CONTENT_TYPES)
            put("_rels/.rels", ROOT_RELS)
            put(
                "word/_rels/document.xml.rels",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">$rels</Relationships>"""
            )
            put("word/document.xml", DOC_HEAD + body.toString() + SECT_PR + DOC_TAIL)
        }
    }

    private fun fmtProcessChainage(r: ProcessRecord): String {
        val s = r.startChainage.trim()
        val e = r.endChainage.trim()
        val fs = if (s.isNotEmpty()) Chainage.display(s) else ""
        val fe = if (e.isNotEmpty()) Chainage.display(e) else ""
        return when {
            fs.isNotEmpty() && fe.isNotEmpty() && fs != fe -> "$fs ~ $fe"
            fs.isNotEmpty() -> fs
            fe.isNotEmpty() -> fe
            else -> "—"
        }
    }

    private fun appendProcessSummaryTable(body: StringBuilder, records: List<ProcessRecord>) {
        val sumW = listOf(750, 900, 2600, 1600, 1000, pageContentWidth - 6850)
        val headers = listOf("序号", "方向", "起止桩号", "施工日期", "照片数", "备注")
        val sb = StringBuilder()
        sb.append(row(headers.mapIndexed { i, h ->
            cell(para(run(h, bold = true, size = 18), align = "center"), sumW[i], shade = "D9E2F3")
        }.joinToString(""), isHeader = true))
        records.forEachIndexed { i, r ->
            val phCnt = r.photos.count { it.deletedAt == null }
            val wdate = r.workDate.ifBlank { fmtDate(r.createdAt) }
            val vals = listOf("${i + 1}", r.direction, fmtProcessChainage(r), wdate, "$phCnt 张", r.remark)
            sb.append(row(vals.mapIndexed { j, v ->
                cell(para(run(v, size = 18), align = if (j == 5) null else "center"), sumW[j])
            }.joinToString("")))
        }
        body.append(table(sumW, sb.toString()))
    }

    private fun appendProcessDetails(
        body: StringBuilder,
        procName: String,
        records: List<ProcessRecord>,
        hideEmptyPhotoCols: Boolean = false,
    ) {
        val colW = listOf(3212, 3213, 3213)
        val coreTypes = listOf("施工前", "施工中", "施工后")
        records.forEachIndexed { i, r ->
            val wdate = r.workDate.ifBlank { fmtDate(r.createdAt) }
            val headLoc = listOf(r.direction.trim(), fmtProcessChainage(r), r.part.trim()).filter { it.isNotEmpty() }.joinToString(" ")
            body.append(
                para(
                    run("${i + 1}. $headLoc", bold = true, size = 22) +
                        run("　（$procName · $wdate）", size = 20),
                    before = 200, after = 80, keepNext = true,
                )
            )
            val photos = r.photos.filter { it.deletedAt == null }.sortedBy { it.takenAt }
            val present = photos.map { it.type }.distinct()
            val cols = if (hideEmptyPhotoCols) {
                (knownPhotoTypes.filter { it in present } + present).distinct()
            } else {
                (coreTypes + knownPhotoTypes.filter { it in present } + present).distinct()
            }
            if (cols.isEmpty()) {
                body.append(para(run("（暂无照片）", size = 18, color = "999999"), before = 40, after = 60))
                if (r.remark.isNotBlank()) {
                    body.append(para(run("备注：${r.remark}", size = 18), before = 60, after = 60))
                }
                return@forEachIndexed
            }
            val rowsXml = StringBuilder()
            cols.chunked(3).forEach { chunk ->
                rowsXml.append(row((0 until 3).joinToString("") { j ->
                    val label = if (j < chunk.size) "${chunk[j]}照片" else ""
                    cell(para(run(label, bold = true, size = 18), align = "center", keepNext = true), colW[j], shade = "D9E2F3")
                }, isHeader = false))
                rowsXml.append(row((0 until 3).joinToString("") { j ->
                    if (j < chunk.size) {
                        photoCell(photos.filter { it.type == chunk[j] }, colW[j])
                    } else {
                        cell(para(""), colW[j])
                    }
                }))
            }
            body.append(table(colW, rowsXml.toString()))
            if (r.remark.isNotBlank()) {
                body.append(para(run("备注：${r.remark}", size = 18), before = 60, after = 60))
            }
        }
    }

    private fun buildSingle(
        body: StringBuilder,
        project: Project,
        section: Section,
        visaType: String,
        disease: String,
        records: List<Record>,
    ) {
        val unit = Repo.unitOf(disease)
        val qLabel = Repo.quantityLabel(disease)
        val total = totalQuantity(records)

        body.append(para(run("现场签证记录", bold = true, size = 36), align = "center", after = 120))
        body.append(para(run("$visaType —— $disease", bold = true, size = 28), align = "center", after = 240))

        val infoRows = mutableListOf(
            "项目名称" to project.name,
            "签证类型" to visaType,
            "段　　落" to section.title + (if (section.remark.isNotBlank()) "（${section.remark}）" else ""),
            "病害类型" to disease,
            "记录条数" to "${records.size} 条",
        )
        if (total != null) infoRows.add("合计$qLabel" to "${fmtNum(total)} $unit")
        infoRows.add("生成日期" to fmtDate(System.currentTimeMillis()))
        appendInfoTable(body, infoRows)

        body.append(para(run("一、汇总表", bold = true, size = 24), before = 240, after = 120, keepNext = true))
        appendDiseaseSummaryTable(body, disease, records)

        body.append(para(run("二、记录明细", bold = true, size = 24), before = 240, after = 120, keepNext = true))
        appendRecordDetails(body, disease, records)
    }

    private fun buildMulti(
        body: StringBuilder,
        project: Project,
        section: Section,
        visaType: String,
        groups: List<Pair<String, List<Record>>>,
    ) {
        val totalCount = groups.sumOf { it.second.size }
        body.append(para(run("现场签证记录", bold = true, size = 36), align = "center", after = 120))
        body.append(para(run("$visaType —— 病害汇总", bold = true, size = 28), align = "center", after = 240))

        val infoRows = listOf(
            "项目名称" to project.name,
            "签证类型" to visaType,
            "段　　落" to section.title + (if (section.remark.isNotBlank()) "（${section.remark}）" else ""),
            "汇总病害" to groups.joinToString("、") { "${it.first}(${it.second.size}条)" },
            "总记录数" to "$totalCount 条",
            "生成日期" to fmtDate(System.currentTimeMillis()),
        )
        appendInfoTable(body, infoRows)

        body.append(para(run("一、病害数量汇总表", bold = true, size = 24), before = 240, after = 120, keepNext = true))
        val ovW = listOf(900, 2800, 1800, pageContentWidth - 5500)
        val ovHead = listOf("序号", "病害类型", "记录条数", "合计工程量")
        val ovSb = StringBuilder()
        ovSb.append(row(ovHead.mapIndexed { i, h ->
            cell(para(run(h, bold = true, size = 18), align = "center"), ovW[i], shade = "D9E2F3")
        }.joinToString(""), isHeader = true))
        groups.forEachIndexed { idx, (dis, recs) ->
            val t = totalQuantity(recs)
            val qtyStr = if (t != null) "${fmtNum(t)} ${Repo.unitOf(dis)}" else "—"
            val vals = listOf("${idx + 1}", dis, "${recs.size}", qtyStr)
            ovSb.append(row(vals.mapIndexed { j, v ->
                cell(para(run(v, size = 18), align = "center"), ovW[j])
            }.joinToString("")))
        }
        ovSb.append(row(
            cell(para(run("合　计", bold = true, size = 18), align = "center"), ovW[0] + ovW[1], span = 2, shade = "F2F2F2") +
                cell(para(run("$totalCount", bold = true, size = 18), align = "center"), ovW[2], shade = "F2F2F2") +
                cell(para(run("—", size = 18), align = "center"), ovW[3], shade = "F2F2F2")
        ))
        body.append(table(ovW, ovSb.toString()))

        body.append(para(run("二、分项明细", bold = true, size = 24), before = 240, after = 120, keepNext = true))
        groups.forEachIndexed { idx, (dis, recs) ->
            body.append(
                para(
                    run("（${cnNum(idx + 1)}）$dis（共 ${recs.size} 条）", bold = true, size = 22),
                    before = 200, after = 100, keepNext = true,
                )
            )
            appendDiseaseSummaryTable(body, dis, recs)
            appendRecordDetails(body, dis, recs)
        }
    }

    private fun appendInfoTable(body: StringBuilder, infoRows: List<Pair<String, String>>) {
        val infoW = listOf(2000, pageContentWidth - 2000)
        body.append(table(infoW, infoRows.joinToString("") { (k, v) ->
            row(
                cell(para(run(k, bold = true), align = "center"), infoW[0], shade = "F2F2F2") +
                    cell(para(run(v)), infoW[1])
            )
        }))
    }

    private fun appendDiseaseSummaryTable(body: StringBuilder, disease: String, records: List<Record>) {
        val unit = Repo.unitOf(disease)
        val qLabel = Repo.quantityLabel(disease)
        val total = totalQuantity(records)
        val sumW = listOf(800, 1100, 2000, 1300, 1500, 1338, 1600)
        val header = listOf("序号", "线路方向", "里程桩号", "$qLabel($unit)", "处置方式", "照片(前/后/处)", "备注")
        val sb = StringBuilder()
        sb.append(row(header.mapIndexed { i, h ->
            cell(para(run(h, bold = true, size = 18), align = "center"), sumW[i], shade = "D9E2F3")
        }.joinToString(""), isHeader = true))
        records.forEachIndexed { i, r ->
            val photos = Repo.activePhotos(r)
            val coreCounts = Dict.corePhotoTypes.joinToString("/") { t -> photos.count { it.type == t }.toString() }
            val extra = photos.count { it.type !in Dict.corePhotoTypes }
            val photoStr = if (extra > 0) "$coreCounts (+$extra)" else coreCounts
            val vals = listOf("${i + 1}", r.direction, Chainage.display(r.chainage), r.quantity, r.method, photoStr, r.remark)
            sb.append(row(vals.mapIndexed { j, v ->
                cell(para(run(v, size = 18), align = if (j == 6) null else "center"), sumW[j])
            }.joinToString("")))
        }
        if (total != null) {
            sb.append(
                row(
                    cell(para(run("合　计", bold = true, size = 18), align = "center"), sumW[0] + sumW[1] + sumW[2], span = 3, shade = "F2F2F2") +
                        cell(para(run(fmtNum(total), bold = true, size = 18), align = "center"), sumW[3], shade = "F2F2F2") +
                        cell(para(""), sumW[4] + sumW[5] + sumW[6], span = 3, shade = "F2F2F2")
                )
            )
        }
        body.append(table(sumW, sb.toString()))
    }

    private fun appendRecordDetails(body: StringBuilder, disease: String, records: List<Record>) {
        val unit = Repo.unitOf(disease)
        val qLabel = Repo.quantityLabel(disease)
        val colW = listOf(3212, 3213, 3213)
        records.forEachIndexed { i, r ->
            val extras = listOf(
                disease,
                if (r.quantity.isNotBlank()) "$qLabel ${r.quantity} $unit" else "",
                r.method,
            ).filter { it.isNotBlank() }.joinToString("，")
            val headLoc = listOf(r.direction.trim(), Chainage.display(r.chainage), r.part.trim()).filter { it.isNotEmpty() }.joinToString(" ")
            body.append(
                para(
                    run("${i + 1}. $headLoc", bold = true, size = 22) +
                        run("　（$extras）", size = 20),
                    before = 200, after = 80, keepNext = true,
                )
            )
            val photos = Repo.activePhotos(r)
            val cols = buildPhotoColumns(photos)
            val rowsXml = StringBuilder()
            cols.chunked(3).forEach { chunk ->
                rowsXml.append(row((0 until 3).joinToString("") { j ->
                    val label = if (j < chunk.size) "${chunk[j]}照片" else ""
                    cell(para(run(label, bold = true, size = 18), align = "center", keepNext = true), colW[j], shade = "D9E2F3")
                }, isHeader = false))
                rowsXml.append(row((0 until 3).joinToString("") { j ->
                    if (j < chunk.size) {
                        photoCell(photos.filter { it.type == chunk[j] }, colW[j])
                    } else {
                        cell(para(""), colW[j])
                    }
                }))
            }
            body.append(table(colW, rowsXml.toString()))
            if (r.remark.isNotBlank()) {
                body.append(para(run("备注：${r.remark}", size = 18), before = 60, after = 60))
            }
        }
    }

    private fun buildPhotoColumns(photos: List<Photo>): List<String> {
        val present = photos.map { it.type }.distinct()
        return (Dict.corePhotoTypes + knownPhotoTypes.filter { it in present } + present).distinct()
    }

    private fun cnNum(n: Int): String = when (n) {
        1 -> "一"; 2 -> "二"; 3 -> "三"; 4 -> "四"; 5 -> "五"
        6 -> "六"; 7 -> "七"; 8 -> "八"; 9 -> "九"; 10 -> "十"
        else -> n.toString()
    }

    private fun put(name: String, text: String) = putBytes(name, text.toByteArray(Charsets.UTF_8))

    private fun putBytes(name: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
    }

    private fun photoCell(list: List<Photo>, width: Int): String {
        val sb = StringBuilder()
        if (list.isEmpty()) sb.append(para(run("（无）", size = 18, color = "999999"), align = "center"))
        list.forEach { p ->
            val img = loadScaled(Repo.photoFile(p))
            if (img == null) {
                sb.append(para(run("（照片缺失）", size = 18, color = "C00000"), align = "center"))
            } else {
                imgCount++
                val rid = "rIdImg$imgCount"
                val media = "image$imgCount.jpeg"
                putBytes("word/media/$media", img.bytes)
                rels.append("""<Relationship Id="$rid" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/$media"/>""")
                val cy = imgWidthEmu * img.h / img.w
                sb.append(para(imageRun(rid, imgWidthEmu, cy), align = "center", after = 0))
                val capText = if (p.uploadedBy.isNotBlank()) "拍摄：${p.uploadedBy} · ${fmtTime(p.takenAt)}" else fmtTime(p.takenAt)
                sb.append(para(run(capText, size = 15, color = "666666"), align = "center", after = 100))
            }
        }
        return cell(sb.toString(), width, vAlign = "top")
    }

    private class Img(val bytes: ByteArray, val w: Int, val h: Int)

    /** 缩放到长边 ≤1280px 并按 EXIF 旋转，JPEG 压缩，控制 Word 文件大小 */
    private fun loadScaled(f: File, maxSide: Int = 1280): Img? {
        if (!f.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        var bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val deg = try {
            when (ExifInterface(f.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } catch (e: Exception) {
            0f
        }
        val scale = maxSide.toFloat() / max(bmp.width, bmp.height)
        val m = Matrix()
        if (scale < 1f) m.postScale(scale, scale)
        if (deg != 0f) m.postRotate(deg)
        if (!m.isIdentity) {
            val nb = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (nb !== bmp) bmp.recycle()
            bmp = nb
        }
        val bos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 82, bos)
        val img = Img(bos.toByteArray(), bmp.width, bmp.height)
        bmp.recycle()
        return img
    }

    // ---------------- XML 片段 ----------------
    private fun esc(s: String) =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun run(text: String, bold: Boolean = false, size: Int = 21, color: String? = null): String {
        val b = if (bold) "<w:b/><w:bCs/>" else ""
        val c = if (color != null) "<w:color w:val=\"$color\"/>" else ""
        return "<w:r><w:rPr><w:rFonts w:ascii=\"Times New Roman\" w:hAnsi=\"Times New Roman\" w:eastAsia=\"宋体\" w:cs=\"Times New Roman\"/>" +
            "$b$c<w:sz w:val=\"$size\"/><w:szCs w:val=\"$size\"/></w:rPr><w:t xml:space=\"preserve\">${esc(text)}</w:t></w:r>"
    }

    private fun para(
        content: String,
        align: String? = null,
        before: Int = 0,
        after: Int = 40,
        keepNext: Boolean = false,
    ): String {
        val kn = if (keepNext) "<w:keepNext/>" else ""
        val jc = if (align != null) "<w:jc w:val=\"$align\"/>" else ""
        return "<w:p><w:pPr>$kn<w:spacing w:before=\"$before\" w:after=\"$after\"/>$jc</w:pPr>$content</w:p>"
    }

    private fun cell(content: String, width: Int, span: Int = 1, shade: String? = null, vAlign: String = "center"): String {
        val gs = if (span > 1) "<w:gridSpan w:val=\"$span\"/>" else ""
        val sh = if (shade != null) "<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"$shade\"/>" else ""
        return "<w:tc><w:tcPr><w:tcW w:w=\"$width\" w:type=\"dxa\"/>$gs$sh<w:vAlign w:val=\"$vAlign\"/></w:tcPr>$content</w:tc>"
    }

    private fun row(cells: String, isHeader: Boolean = false, height: Int? = null): String {
        val props = StringBuilder()
        if (height != null) props.append("<w:trHeight w:val=\"$height\"/>")
        if (isHeader) props.append("<w:tblHeader/>")
        val trPr = if (props.isNotEmpty()) "<w:trPr>$props</w:trPr>" else ""
        return "<w:tr>$trPr$cells</w:tr>"
    }

    private fun table(widths: List<Int>, rows: String): String {
        val border = { side: String -> "<w:$side w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"000000\"/>" }
        val borders = listOf("top", "left", "bottom", "right", "insideH", "insideV").joinToString("") { border(it) }
        val grid = widths.joinToString("") { "<w:gridCol w:w=\"$it\"/>" }
        return "<w:tbl><w:tblPr><w:tblW w:w=\"${widths.sum()}\" w:type=\"dxa\"/><w:jc w:val=\"center\"/>" +
            "<w:tblBorders>$borders</w:tblBorders><w:tblLayout w:type=\"fixed\"/>" +
            "<w:tblCellMar><w:top w:w=\"40\" w:type=\"dxa\"/><w:left w:w=\"80\" w:type=\"dxa\"/><w:bottom w:w=\"40\" w:type=\"dxa\"/><w:right w:w=\"80\" w:type=\"dxa\"/></w:tblCellMar>" +
            "</w:tblPr><w:tblGrid>$grid</w:tblGrid>$rows</w:tbl>" +
            para("", after = 0) // 表格之间留一空行，避免相邻表格合并
    }

    private fun imageRun(rid: String, cx: Long, cy: Long): String {
        docPrId++
        val id = docPrId
        return "<w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">" +
            "<wp:extent cx=\"$cx\" cy=\"$cy\"/><wp:effectExtent l=\"0\" t=\"0\" r=\"0\" b=\"0\"/>" +
            "<wp:docPr id=\"$id\" name=\"图片 $id\"/>" +
            "<wp:cNvGraphicFramePr><a:graphicFrameLocks noChangeAspect=\"1\"/></wp:cNvGraphicFramePr>" +
            "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">" +
            "<pic:pic><pic:nvPicPr><pic:cNvPr id=\"$id\" name=\"image$id.jpeg\"/><pic:cNvPicPr/></pic:nvPicPr>" +
            "<pic:blipFill><a:blip r:embed=\"$rid\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>" +
            "<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm>" +
            "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr></pic:pic>" +
            "</a:graphicData></a:graphic></wp:inline></w:drawing></w:r>"
    }

    companion object {
        const val CONTENT_TYPES =
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
                "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
                "<Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/>" +
                "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
                "</Types>"

        const val ROOT_RELS =
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>" +
                "</Relationships>"

        const val DOC_HEAD =
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"" +
                " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"" +
                " xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\"" +
                " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\"" +
                " xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><w:body>"

        const val SECT_PR =
            "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>" +
                "<w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\" w:header=\"567\" w:footer=\"567\" w:gutter=\"0\"/></w:sectPr>"

        const val DOC_TAIL = "</w:body></w:document>"
    }
}
