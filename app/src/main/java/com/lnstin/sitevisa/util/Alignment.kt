package com.lnstin.sitevisa.util

import com.lnstin.sitevisa.data.GpsCalibration
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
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
 * S36 亭枫高速公路全线平曲线（线元法）与上海 2000 坐标系转换、桩号反算工具。
 * 约定：X 为北方向，Y 为东方向；方位角 0 为正北，顺时针为正；横向偏距 > 0 表示右侧（上行幅）。
 */
object S36Alignment {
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
        val length: Double get() = ke - ks
        val cs: Double get() = if (rs == 0.0) 0.0 else dir / rs
        val ce: Double get() = if (re == 0.0) 0.0 else dir / re
        val dc: Double get() = (ce - cs) / length
    }

    private data class Sample(val s: Double, val x: Double, val y: Double)

    // 8 点 Gauss-Legendre 积分节点与权重（区间 [0, 1]）
    private val glx = doubleArrayOf(
        0.019855071751231884, 0.10166676129318663, 0.2372337950418355, 0.4082826787521751,
        0.5917173212478249, 0.7627662049581645, 0.8983332387068134, 0.9801449282487682,
    )
    private val glw = doubleArrayOf(
        0.05061426814518813, 0.11119051722668723, 0.15685332293894364, 0.181341891689181,
        0.181341891689181, 0.15685332293894364, 0.11119051722668723, 0.05061426814518813,
    )

    // 28 个线元（单位：m，左转=-1，右转=+1，直线=0，无穷大半径用 0.0 表示）
    private val elems: List<Elem> = listOf(
        Elem(-583.725, 1055.861, 6600.0, 6600.0, -1),
        Elem(1055.861, 1619.237, 0.0, 0.0, 0),
        Elem(1619.237, 3227.040, 5500.0, 5500.0, 1),
        Elem(3227.040, 4823.136, 0.0, 0.0, 0),
        Elem(4823.136, 6258.034, 10000.0, 10000.0, -1),
        Elem(6258.034, 10632.572, 0.0, 0.0, 0),
        Elem(10632.572, 10832.572, 0.0, 3500.0, -1),
        Elem(10832.572, 11785.648, 3500.0, 3500.0, -1),
        Elem(11785.648, 11985.648, 3500.0, 0.0, -1),
        Elem(11985.648, 13111.537, 0.0, 0.0, 0),
        Elem(13111.537, 13311.537, 0.0, 2000.0, 1),
        Elem(13311.537, 13732.718, 2000.0, 2000.0, 1),
        Elem(13732.718, 13932.718, 2000.0, 0.0, 1),
        Elem(13932.718, 14383.179, 0.0, 0.0, 0),
        Elem(14383.179, 14583.179, 0.0, 2500.0, -1),
        Elem(14583.179, 15150.696, 2500.0, 2500.0, -1),
        Elem(15150.696, 15350.696, 2500.0, 0.0, -1),
        Elem(15350.696, 16242.448, 0.0, 0.0, 0),
        Elem(16242.448, 16442.448, 0.0, 2500.0, 1),
        Elem(16442.448, 17812.737, 2500.0, 2500.0, 1),
        Elem(17812.737, 18012.737, 2500.0, 0.0, 1),
        Elem(18012.737, 18742.693, 0.0, 0.0, 0),
        Elem(18742.693, 19512.749, 4000.0, 4000.0, -1),
        Elem(19512.749, 19849.707, 0.0, 0.0, 0),
        Elem(19849.707, 19999.707, 0.0, 2000.0, 1),
        Elem(19999.707, 20544.809, 2000.0, 2000.0, 1),
        Elem(20544.809, 20694.809, 2000.0, 0.0, 1),
        Elem(20694.809, 21516.934, 0.0, 0.0, 0),
    )

    val minChainage: Double = elems.first().ks
    val maxChainage: Double = elems.last().ke

    // 锚定控制点：K0+386.16 与 K20+738.84
    private const val ANCHOR_S1 = 386.16
    private const val ANCHOR_X1 = -38809.595
    private const val ANCHOR_Y1 = -24861.022
    private const val ANCHOR_S2 = 20738.84
    private const val ANCHOR_X2 = -42549.825
    private const val ANCHOR_Y2 = -44526.318

    private val samples: List<Sample>

    // CGCS2000 / 上海 2000 高斯投影常数
    private const val ELLIPSOID_A = 6378137.0
    private const val ELLIPSOID_F = 1.0 / 298.257222101
    private const val E2 = 2.0 * ELLIPSOID_F - ELLIPSOID_F * ELLIPSOID_F
    private const val EP2 = E2 / (1.0 - E2)
    private const val LON0_DEG = 121.0 + 27.0 / 60.0 + 52.0 / 3600.0
    private const val K0 = 1.0 + 16.32 / 6371000.0
    private val originXY = gaussForward(31.0 + 14.0 / 60.0 + 7.0 / 3600.0, 121.0 + 28.0 / 60.0 + 1.0 / 3600.0)

    init {
        // 先在局部坐标系（起点 0,0，方位角 0）递推，再旋转平移到控制点
        var x = 0.0
        var y = 0.0
        var a = 0.0
        var p1 = AlignPoint(0.0, 0.0, 0.0)
        var p2 = AlignPoint(0.0, 0.0, 0.0)
        for (e in elems) {
            e.x0 = x
            e.y0 = y
            e.a0 = a
            if (ANCHOR_S1 in e.ks..e.ke) p1 = evalElem(e, ANCHOR_S1)
            if (ANCHOR_S2 in e.ks..e.ke) p2 = evalElem(e, ANCHOR_S2)
            val end = evalElem(e, e.ke)
            x = end.x
            y = end.y
            a = end.azimuth
        }
        val rot = atan2(ANCHOR_Y2 - ANCHOR_Y1, ANCHOR_X2 - ANCHOR_X1) - atan2(p2.y - p1.y, p2.x - p1.x)
        val c = cos(rot)
        val s = sin(rot)
        x = ANCHOR_X1 + c * (-p1.x) - s * (-p1.y)
        y = ANCHOR_Y1 + s * (-p1.x) + c * (-p1.y)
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

        // 每 20m 预采样，用于快速定位最近区间
        val list = ArrayList<Sample>(1200)
        var st = minChainage
        while (st < maxChainage) {
            val pt = pointAt(st)
            list.add(Sample(st, pt.x, pt.y))
            st += 20.0
        }
        val last = pointAt(maxChainage)
        list.add(Sample(maxChainage, last.x, last.y))
        samples = list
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
        val clamped = chainage.coerceIn(minChainage, maxChainage)
        val e = elems.firstOrNull { clamped <= it.ke } ?: elems.last()
        val p = evalElem(e, clamped)
        if (offset == 0.0) return p
        return AlignPoint(p.x - offset * sin(p.azimuth), p.y + offset * cos(p.azimuth), p.azimuth)
    }

    private fun gaussForward(latDeg: Double, lonDeg: Double): Pair<Double, Double> {
        val b = latDeg * PI / 180.0
        val l = (lonDeg - LON0_DEG) * PI / 180.0
        val sinB = sin(b)
        val cosB = cos(b)
        val tanB = tanB(sinB, cosB)
        val n = ELLIPSOID_A / sqrt(1.0 - E2 * sinB * sinB)
        val t2 = tanB * tanB
        val eta2 = EP2 * cosB * cosB
        val e4 = E2 * E2
        val e6 = e4 * E2
        val x0 = ELLIPSOID_A * (
            (1.0 - E2 / 4.0 - 3.0 * e4 / 64.0 - 5.0 * e6 / 256.0) * b -
                (3.0 / 8.0) * (E2 + e4 / 4.0 + 15.0 * e6 / 128.0) * sin(2.0 * b) +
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
        return (x * K0) to (y * K0)
    }

    private fun tanB(sinB: Double, cosB: Double): Double = sinB / cosB

    fun blToShanghai2000(latDeg: Double, lonDeg: Double, cal: GpsCalibration? = null): Pair<Double, Double> {
        val (gx, gy) = gaussForward(latDeg, lonDeg)
        val x = gx - originXY.first + (cal?.dx ?: 0.0)
        val y = gy - originXY.second + (cal?.dy ?: 0.0)
        return x to y
    }

    fun computeCalibration(latDeg: Double, lonDeg: Double, knownChainage: Double, knownOffset: Double): GpsCalibration {
        val target = pointAt(knownChainage, knownOffset)
        val (rx, ry) = blToShanghai2000(latDeg, lonDeg, null)
        return GpsCalibration(
            dx = target.x - rx,
            dy = target.y - ry,
            refChainage = Chainage.format(knownChainage.toBigDecimal()),
            refOffset = knownOffset,
            calibratedAt = System.currentTimeMillis(),
        )
    }

    fun project(latDeg: Double, lonDeg: Double, cal: GpsCalibration? = null): ProjectionResult {
        val (px, py) = blToShanghai2000(latDeg, lonDeg, cal)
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
                hi = d
                d = c
                fd = fc
                c = hi - phi * (hi - lo)
                fc = dist2At(c)
            } else {
                lo = c
                c = d
                fc = fd
                d = lo + phi * (hi - lo)
                fd = dist2At(d)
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
