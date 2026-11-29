package com.omnicast.tv

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build

/** Adquiere un WifiLock de baja latencia (API 29+) o alto rendimiento en versiones previas. */
internal object WifiLocks {
    fun acquireLowLatency(context: Context, tag: String): WifiManager.WifiLock? {
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return null
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        return wifiManager.createWifiLock(mode, tag)?.apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    fun releaseQuietly(lock: WifiManager.WifiLock?) {
        try {
            if (lock?.isHeld == true) lock.release()
        } catch (_: Throwable) {}
    }
}
