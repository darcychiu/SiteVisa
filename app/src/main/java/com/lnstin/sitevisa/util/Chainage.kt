package com.lnstin.sitevisa.util

import com.lnstin.sitevisa.data.Record
import com.lnstin.sitevisa.data.Section
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 里程桩号工具：14052.089 <-> K14+052.089 */
object Chainage {
    private val THOUSAND = BigDecimal(1000)

    /** 解析为米数。支持 "14052.089"、"K14+052.089"、"14+052.089" */
    fun parse(input: String): BigDecimal? {
        val s = input.trim().uppercase(Locale.ROOT).replace(" ", "").removePrefix("K")
        if (s.isEmpty()) return null
        try {
            val value: BigDecimal
            if (s.contains("+")) {
                val parts = s.split("+")
                if (parts.size != 2 || parts[0].isEmpty() || parts[1].isEmpty()) return null
                val m = BigDecimal(parts[1])
                if (m.signum() < 0 || m >= THOUSAND) return null
                value = BigDecimal(parts[0]).multiply(THOUSAND).add(m)
            } else {
                value = BigDecimal(s)
            }
            return if (value.signum() >= 0) value else null
        } catch (e: NumberFormatException) {
            return null
        }
    }

    /** 米数 -> K14+052.089（保留用户输入的小数位数） */
    fun format(meters: BigDecimal): String {
        val km = meters.divideToIntegralValue(THOUSAND)
        val rest = meters.subtract(km.multiply(THOUSAND)).toPlainString()
        val dot = rest.indexOf('.')
        val intPart = if (dot >= 0) rest.substring(0, dot) else rest
        val frac = if (dot >= 0) rest.substring(dot + 1) else ""
        return "K" + km.toBigInteger() + "+" + intPart.padStart(3, '0') + (if (frac.isNotEmpty()) ".$frac" else "")
    }

    fun display(raw: String): String {
        if (raw.isBlank()) return "（未录入桩号）"
        return parse(raw)?.let { format(it) } ?: raw
    }

    fun sortKey(raw: String): Double = parse(raw)?.toDouble() ?: Double.MAX_VALUE

    fun inSection(meters: BigDecimal, s: Section): Boolean {
        val a = s.startKm.toBigDecimalOrNull()?.multiply(THOUSAND) ?: return true
        val b = s.endKm.toBigDecimalOrNull()?.multiply(THOUSAND) ?: return true
        val lo = a.min(b)
        val hi = a.max(b)
        return meters >= lo && meters <= hi
    }
}

fun fmtTime(ms: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(ms))

fun fmtDate(ms: Long): String = SimpleDateFormat("yyyy年MM月dd日", Locale.CHINA).format(Date(ms))

fun fmtNum(v: Double): String =
    BigDecimal(v).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

fun totalQuantity(records: List<Record>): Double? {
    val vals = records.mapNotNull { it.quantity.toDoubleOrNull() }
    return if (vals.isEmpty()) null else vals.sum()
}
