package com.lnstin.sitevisa.util

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat

/**
 * 原生 Android LocationManager 单次定位封装（不依赖 Google Play 服务）。
 */
object LocationHelper {
    fun hasPermission(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /**
     * 请求一次高精度位置，返回用于取消的回调。
     */
    @SuppressLint("MissingPermission")
    fun requestOnce(
        ctx: Context,
        onResult: (Location) -> Unit,
        onError: (String) -> Unit,
    ): () -> Unit {
        if (!hasPermission(ctx)) {
            onError("未授予位置权限")
            return {}
        }
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val gpsEnabled = runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
        val netEnabled = runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)
        if (!gpsEnabled && !netEnabled) {
            onError("请先开启手机定位（GPS）开关")
            return {}
        }

        val now = System.currentTimeMillis()
        val lastGps = if (gpsEnabled) runCatching { lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull() else null
        if (lastGps != null && now - lastGps.time <= 15_000L && lastGps.hasAccuracy() && lastGps.accuracy <= 12f) {
            onResult(lastGps)
            return {}
        }

        var done = false
        var best: Location? = null
        val handler = Handler(Looper.getMainLooper())

        fun pickBetter(a: Location?, b: Location): Location {
            if (a == null) return b
            val aGps = a.provider == LocationManager.GPS_PROVIDER
            val bGps = b.provider == LocationManager.GPS_PROVIDER
            if (bGps && !aGps) return b
            if (aGps && !bGps) return a
            return if (b.accuracy <= a.accuracy) b else a
        }

        lateinit var listener: LocationListener
        val timeoutTask = Runnable {
            if (done) return@Runnable
            done = true
            runCatching { lm.removeUpdates(listener) }
            val fallback = best ?: lastGps?.takeIf { now - it.time <= 60_000L }
            if (fallback != null) {
                onResult(fallback)
            } else {
                onError("未获取到有效卫星信号，请到室外开阔处重试")
            }
        }

        listener = object : LocationListener {
            override fun onLocationChanged(loc: Location) {
                if (done) return
                best = pickBetter(best, loc)
                val goodGps = loc.provider == LocationManager.GPS_PROVIDER && loc.hasAccuracy() && loc.accuracy <= 12f
                if (goodGps) {
                    done = true
                    handler.removeCallbacks(timeoutTask)
                    runCatching { lm.removeUpdates(this) }
                    onResult(loc)
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }

        if (gpsEnabled) {
            runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, listener, Looper.getMainLooper()) }
        }
        if (netEnabled) {
            runCatching { lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 500L, 0f, listener, Looper.getMainLooper()) }
        }
        handler.postDelayed(timeoutTask, 10_000L)

        return {
            if (!done) {
                done = true
                handler.removeCallbacks(timeoutTask)
                runCatching { lm.removeUpdates(listener) }
            }
        }
    }
}
