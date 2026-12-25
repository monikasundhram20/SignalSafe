package com.techtitans.signalsafe.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat

object OfflineLocationHelper {

    fun isLocationEnabled(context: Context): Boolean {
        val lm = context.getSystemService(LocationManager::class.java) ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lm.isLocationEnabled
        } else {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }
    }

    @SuppressLint("MissingPermission")
    fun getLastKnownCoordinates(context: Context): Pair<Double, Double>? {
        return try {
            val lm = context.getSystemService(LocationManager::class.java) ?: return null
            val providers = listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
            )
            var best: Location? = null
            for (provider in providers) {
                if (lm.isProviderEnabled(provider)) {
                    val loc = lm.getLastKnownLocation(provider)
                    if (loc != null && (best == null || loc.time > best.time)) {
                        best = loc
                    }
                }
            }
            best?.let { Pair(it.latitude, it.longitude) }
        } catch (_: Exception) {
            null
        }
    }

    @SuppressLint("MissingPermission")
    fun requestFreshCoordinates(
        context: Context,
        onResult: (Pair<Double, Double>?) -> Unit
    ) {
        val cached = getLastKnownCoordinates(context)
        if (cached != null) {
            onResult(cached)
            return
        }

        val lm = context.getSystemService(LocationManager::class.java)
        if (lm == null || !isLocationEnabled(context)) {
            onResult(null)
            return
        }

        val provider = when {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> {
                onResult(null)
                return
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val cancel = CancellationSignal()
            val handler = Handler(Looper.getMainLooper())
            handler.postDelayed({ cancel.cancel() }, 8000)
            try {
                lm.getCurrentLocation(
                    provider,
                    cancel,
                    ContextCompat.getMainExecutor(context)
                ) { location ->
                    if (location != null) {
                        onResult(Pair(location.latitude, location.longitude))
                    } else {
                        onResult(getLastKnownCoordinates(context))
                    }
                }
            } catch (_: Exception) {
                onResult(null)
            }
        } else {
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    lm.removeUpdates(this)
                    onResult(Pair(location.latitude, location.longitude))
                }

                @Deprecated("Deprecated in API 29")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
            }
            try {
                @Suppress("DEPRECATION")
                lm.requestSingleUpdate(provider, listener, Looper.getMainLooper())
                Handler(Looper.getMainLooper()).postDelayed({
                    lm.removeUpdates(listener)
                }, 8000)
            } catch (_: Exception) {
                onResult(null)
            }
        }
    }

    fun formatCoordinates(lat: Double?, lon: Double?): String {
        if (lat == null || lon == null) return "GPS unavailable"
        return String.format("%.5f, %.5f", lat, lon)
    }
}
