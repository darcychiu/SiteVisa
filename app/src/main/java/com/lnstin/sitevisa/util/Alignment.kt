package com.lnstin.sitevisa.util

import com.lnstin.sitevisa.data.CurveElement
import com.lnstin.sitevisa.data.GpsCalibration
import com.lnstin.sitevisa.data.ProjectAlignment
import com.lnstin.sitevisa.data.Repo
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

data class AlignPoint(val x: Double, val y: Double, val azimuth: Double)

data class ProjectionResult(
    val chainageMeters: Double,
    val offsetMeters: Double,
    val direction: String,
    val outOfLine: Boolean,
    val shanghaiX: Double = 0.0,
    val shanghaiY: Double = 0.0,
)

/**
 * 通用平曲线（线元法）与高斯投影坐标反算引擎。
 * 约定：X 为北方向，Y 为东方向；方位角 0 为正北，顺时针为正；横向偏距 > 0 表示右侧（上行幅）。
 */
class AlignmentEngine(val config: ProjectAlignment) {
    private class Elem(
        val ks: Double,
        val ke: Double,
        val rs: Double,
        val re: Double,
        val dir: Int,
        var x0: Double = 0.0,
        var y0: Double = 0.0,
        var a0: Double = 0.0,
    ) {
        val length: Double get() = (ke - ks).coerceAtLeast(1e-6)
        val cs: Double get() = if (rs == 0.0) 0.0 else dir / rs
        val ce: Double get() = if (re == 0.0) 0.0 else dir / re
        val dc: Double get() = (ce - cs) / length
    }

    private data class Sample(val s: Double, val x: Double, val y: Double)

    private val glx = doubleArrayOf(
        0.019855071751231884, 0.10166676129318663, 0.2372337950418355, 0.4082826787521751,
        0.5917173212478249, 0.7627662049581645, 0.8983332387068134, 0.9801449282487682,
    )
    private val glw = doubleArrayOf(
        0.05061426814518813, 0.11119051722668723, 0.15685332293894364, 0.181341891689181,
        0.181341891689181, 0.15685332293894364, 0.11119051722668723, 0.05061426814518813,
    )

    private val elems: List<Elem> = config.elements
        .filter { it.ke > it.ks }
        .sortedBy { it.ks }
        .map { Elem(it.ks, it.ke, it.rs, it.re, it.dir) }

    val isValid: Boolean = elems.isNotEmpty()
    val minChainage: Double = elems.firstOrNull()?.ks ?: 0.0
    val maxChainage: Double = elems.lastOrNull()?.ke ?: 0.0

    private val ellipsoidA = 6378137.0
    private val ellipsoidF = 1.0 / 298.257222101
    private val e2 = 2.0 * ellipsoidF - ellipsoidF * ellipsoidF
    private val ep2 = e2 / (1.0 - e2)
    private val originXY = gaussForward(config.originLatDeg, config.originLonDeg)
    private val samples: List<Sample>

    init {
        if (elems.isNotEmpty()) {
            var x = 0.0
            var y = 0.0
            var a = 0.0
            var p1 = AlignPoint(0.0, 0.0, 0.0)
            var p2 = AlignPoint(0.0, 0.0, 0.0)
            var has1 = false
            var has2 = false
            for (e in elems) {
                e.x0 = x
                e.y0 = y
                e.a0 = a
                if (config.anchorS1 in e.ks..e.ke) {
                    p1 = evalElem(e, config.anchorS1)
                    has1 = true
                }
                if (config.anchorS2 in e.ks..e.ke) {
                    p2 = evalElem(e, config.anchorS2)
                    has2 = true
                }
                val end = evalElem(e, e.ke)
                x = end.x
                y = end.y
                a = end.azimuth
            }
            if (!has1) p1 = evalElem(elems.first(), elems.first().ks)
            if (!has2) p2 = evalElem(elems.last(), elems.last().ke)

            val dxLocal = p2.x - p1.x
            val dyLocal = p2.y - p1.y
            val rot = if (hypot(dxLocal, dyLocal) > 1e-3 && hypot(config.anchorX2 - config.anchorX1, config.anchorY2 - config.anchorY1) > 1e-3) {
                atan2(config.anchorY2 - config.anchorY1, config.anchorX2 - config.anchorX1) - atan2(dyLocal, dxLocal)
            } else {
                0.0
            }
            val c = cos(rot)
            val s = sin(rot)
            x = config.anchorX1 + c * (-p1.x) - s * (-p1.y)
            y = config.anchorY1 + s * (-p1.x) + c * (-p1.y)
            a = rot
            for (e in elems) {
                e.x0 = x
                e.y0 = y
                e.a0 = a
                val end = evalElem(e, e.ke)
                x = end.x
                y = end.y
                a = end.azimuth
            }

            val list = ArrayList<Sample>()
            var st = minChainage
            while (st < maxChainage) {
                val pt = pointAt(st)
                list.add(Sample(st, pt.x, pt.y))
                st += 20.0
            }
            val last = pointAt(maxChainage)
            list.add(Sample(maxChainage, last.x, last.y))
            samples = list
        } else {
            samples = emptyList()
        }
    }

    private fun evalElem(e: Elem, sTarget: Double): AlignPoint {
        val s = (sTarget - e.ks).coerceIn(0.0, e.length)
        if (s == 0.0) return AlignPoint(e.x0, e.y0, e.a0)
        val cs = e.cs
        val dc = e.dc
        if (cs == 0.0 && dc == 0.0) {
            return AlignPoint(e.x0 + s * cos(e.a0), e.y0 + s * sin(e.a0), e.a0)
        }
        val n = max(1, ceil(s / 50.0).toInt())
        val h = s / n
        var x = e.x0
        var y = e.y0
        for (i in 0 until n) {
            val t0 = i * h
            for (j in 0 until 8) {
                val t = t0 + h * glx[j]
                val ang = e.a0 + cs * t + 0.5 * dc * t * t
                x += h * glw[j] * cos(ang)
                y += h * glw[j] * sin(ang)
            }
        }
        val a = e.a0 + cs * s + 0.5 * dc * s * s
        return AlignPoint(x, y, a)
    }

    fun pointAt(chainage: Double, offset: Double = 0.0): AlignPoint {
        if (elems.isEmpty()) return AlignPoint(0.0, 0.0, 0.0)
        val clamped = chainage.coerceIn(minChainage, maxChainage)
        val e = elems.firstOrNull { clamped <= it.ke } ?: elems.last()
        val p = evalElem(e, clamped)
        if (offset == 0.0) return p
        return AlignPoint(p.x - offset * sin(p.azimuth), p.y + offset * cos(p.azimuth), p.azimuth)
    }

    private fun gaussForward(latDeg: Double, lonDeg: Double): Pair<Double, Double> {
        val b = latDeg * PI / 180.0
        val l = (lonDeg - config.centralMeridianDeg) * PI / 180.0
        val sinB = sin(b)
        val cosB = cos(b)
        val tanB = sinB / cosB
        val n = ellipsoidA / sqrt(1.0 - e2 * sinB * sinB)
        val t2 = tanB * tanB
        val eta2 = ep2 * cosB * cosB
        val e4 = e2 * e2
        val e6 = e4 * e2
        val x0 = ellipsoidA * (
            (1.0 - e2 / 4.0 - 3.0 * e4 / 64.0 - 5.0 * e6 / 256.0) * b -
                (3.0 / 8.0) * (e2 + e4 / 4.0 + 15.0 * e6 / 128.0) * sin(2.0 * b) +
                (15.0 / 256.0) * (e4 + 3.0 * e6 / 4.0) * sin(4.0 * b) -
                (35.0 * e6 / 3072.0) * sin(6.0 * b)
            )
        val l2 = l * l
        val cos2 = cosB * cosB
        val cos4 = cos2 * cos2
        val x = x0 + n * sinB * cosB * l2 / 2.0 * (1.0 + cos2 * l2 / 12.0 * (5.0 - t2 + 9.0 * eta2 + 4.0 * eta2 * eta2))
        val y = n * cosB * l * (
            1.0 + cos2 * l2 / 6.0 * (1.0 - t2 + eta2) +
                cos4 * l2 * l2 / 120.0 * (5.0 - 18.0 * t2 + t2 * t2 + 14.0 * eta2 - 58.0 * t2 * eta2)
            )
        return (x * config.scaleFactor) to (y * config.scaleFactor)
    }

    fun blToLocalXY(latDeg: Double, lonDeg: Double, cal: GpsCalibration? = null): Pair<Double, Double> {
        val (gx, gy) = gaussForward(latDeg, lonDeg)
        return (gx - originXY.first + (cal?.dx ?: 0.0)) to (gy - originXY.second + (cal?.dy ?: 0.0))
    }

    fun computeCalibration(latDeg: Double, lonDeg: Double, knownChainage: Double, knownOffset: Double): GpsCalibration {
        val target = pointAt(knownChainage, knownOffset)
        val (rx, ry) = blToLocalXY(latDeg, lonDeg, null)
        return GpsCalibration(
            dx = target.x - rx,
            dy = target.y - ry,
            refChainage = Chainage.format(knownChainage.toBigDecimal()),
            refOffset = knownOffset,
            calibratedAt = System.currentTimeMillis(),
        )
    }

    fun project(latDeg: Double, lonDeg: Double, cal: GpsCalibration? = null): ProjectionResult {
        val (px, py) = blToLocalXY(latDeg, lonDeg, cal)
        var bestIdx = 0
        var bestD2 = Double.MAX_VALUE
        for (i in samples.indices) {
            val sp = samples[i]
            val dx = px - sp.x
            val dy = py - sp.y
            val d2 = dx * dx + dy * dy
            if (d2 < bestD2) {
                bestD2 = d2
                bestIdx = i
            }
        }
        var lo = if (bestIdx > 0) samples[bestIdx - 1].s else minChainage
        var hi = if (bestIdx < samples.lastIndex) samples[bestIdx + 1].s else maxChainage

        fun dist2At(s: Double): Double {
            val pt = pointAt(s)
            val dx = px - pt.x
            val dy = py - pt.y
            return dx * dx + dy * dy
        }

        val phi = 0.6180339887498949
        var c = hi - phi * (hi - lo)
        var d = lo + phi * (hi - lo)
        var fc = dist2At(c)
        var fd = dist2At(d)
        while (hi - lo > 0.001) {
            if (fc < fd) {
                hi = d; d = c; fd = fc
                c = hi - phi * (hi - lo); fc = dist2At(c)
            } else {
                lo = c; c = d; fc = fd
                d = lo + phi * (hi - lo); fd = dist2At(d)
            }
        }
        val sBest = 0.5 * (lo + hi)
        val pt = pointAt(sBest)
        val dx = px - pt.x
        val dy = py - pt.y
        val offset = dx * (-sin(pt.azimuth)) + dy * cos(pt.azimuth)
        val absDist = hypot(dx, dy)
        val dir = if (offset >= 0.0) "上行" else "下行"
        return ProjectionResult(
            chainageMeters = sBest,
            offsetMeters = offset,
            direction = dir,
            outOfLine = absDist > 50.0,
            shanghaiX = px,
            shanghaiY = py,
        )
    }
}

/**
 * 内置 S36 亭枫高速公路平曲线预设与项目级引擎获取入口。
 */
object S36Alignment {
    fun preset(): ProjectAlignment = ProjectAlignment(
        name = "S36亭枫高速（上海2000）",
        centralMeridianDeg = 121.0 + 27.0 / 60.0 + 52.0 / 3600.0,
        originLatDeg = 31.0 + 14.0 / 60.0 + 7.0 / 3600.0,
        originLonDeg = 121.0 + 28.0 / 60.0 + 1.0 / 3600.0,
        scaleFactor = 1.0 + 16.32 / 6371000.0,
        anchorS1 = 386.16,
        anchorX1 = -38809.595,
        anchorY1 = -24861.022,
        anchorS2 = 20738.84,
        anchorX2 = -42549.825,
        anchorY2 = -44526.318,
        elements = listOf(
            CurveElement(-583.725, 1055.861, 6600.0, 6600.0, -1),
            CurveElement(1055.861, 1619.237, 0.0, 0.0, 0),
            CurveElement(1619.237, 3227.040, 5500.0, 5500.0, 1),
            CurveElement(3227.040, 4823.136, 0.0, 0.0, 0),
            CurveElement(4823.136, 6258.034, 10000.0, 10000.0, -1),
            CurveElement(6258.034, 10632.572, 0.0, 0.0, 0),
            CurveElement(10632.572, 10832.572, 0.0, 3500.0, -1),
            CurveElement(10832.572, 11785.648, 3500.0, 3500.0, -1),
            CurveElement(11785.648, 11985.648, 3500.0, 0.0, -1),
            CurveElement(11985.648, 13111.537, 0.0, 0.0, 0),
            CurveElement(13111.537, 13311.537, 0.0, 2000.0, 1),
            CurveElement(13311.537, 13732.718, 2000.0, 2000.0, 1),
            CurveElement(13732.718, 13932.718, 2000.0, 0.0, 1),
            CurveElement(13932.718, 14383.179, 0.0, 0.0, 0),
            CurveElement(14383.179, 14583.179, 0.0, 2500.0, -1),
            CurveElement(14583.179, 15150.696, 2500.0, 2500.0, -1),
            CurveElement(15150.696, 15350.696, 2500.0, 0.0, -1),
            CurveElement(15350.696, 16242.448, 0.0, 0.0, 0),
            CurveElement(16242.448, 16442.448, 0.0, 2500.0, 1),
            CurveElement(16442.448, 17812.737, 2500.0, 2500.0, 1),
            CurveElement(17812.737, 18012.737, 2500.0, 0.0, 1),
            CurveElement(18012.737, 18742.693, 0.0, 0.0, 0),
            CurveElement(18742.693, 19512.749, 4000.0, 4000.0, -1),
            CurveElement(19512.749, 19849.707, 0.0, 0.0, 0),
            CurveElement(19849.707, 19999.707, 0.0, 2000.0, 1),
            CurveElement(19999.707, 20544.809, 2000.0, 2000.0, 1),
            CurveElement(20544.809, 20694.809, 2000.0, 0.0, 1),
            CurveElement(20694.809, 21516.934, 0.0, 0.0, 0),
        ),
    )

    private val defaultEngine by lazy { AlignmentEngine(preset()) }
    private val cache = mutableMapOf<String, Pair<Int, AlignmentEngine>>()

    fun engineFor(projectId: String?): AlignmentEngine? {
        if (projectId.isNullOrBlank()) return null
        val custom = Repo.alignmentOf(projectId)
        if (custom != null && custom.elements.isNotEmpty()) {
            val hash = custom.hashCode()
            val cached = cache[projectId]
            if (cached != null && cached.first == hash) return cached.second
            val eng = AlignmentEngine(custom)
            if (eng.isValid) {
                cache[projectId] = hash to eng
                return eng
            }
            return null
        }
        val proj = Repo.project(projectId)
        return if (proj != null && proj.name.contains("S36", ignoreCase = true)) defaultEngine else null
    }

    fun project(latDeg: Double, lonDeg: Double, cal: GpsCalibration? = null): ProjectionResult =
        defaultEngine.project(latDeg, lonDeg, cal)

    fun computeCalibration(latDeg: Double, lonDeg: Double, knownChainage: Double, knownOffset: Double): GpsCalibration =
        defaultEngine.computeCalibration(latDeg, lonDeg, knownChainage, knownOffset)
}
