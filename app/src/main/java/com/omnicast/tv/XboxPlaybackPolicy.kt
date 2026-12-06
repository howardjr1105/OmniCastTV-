package com.omnicast.tv

/** Perfil de calidad recomendado para WebRTC según RAM y arquitectura del dispositivo. */
data class XboxStreamProfile(
    val prefer720p: Boolean,
    val maxVideoBitrateKbps: Int
)

/** Políticas puras para el modo Xbox (pruebas JVM sin dependencias de Android). */
object XboxPlaybackPolicy {
    const val LAUNCH_DEBOUNCE_MS = 800L
    const val TRIM_MEMORY_MODERATE_LEVEL = 60
    const val LOW_RAM_THRESHOLD_BYTES = 2_500_000_000L
    const val BITRATE_720P_KBPS = 8000
    const val BITRATE_UNCAPPED_KBPS = 0
    const val KEYCODE_BUTTON_B = 97

    /** Evita lanzamientos duplicados de XboxCloudActivity por pulsaciones repetidas. */
    fun shouldAllowLaunch(
        lastLaunchElapsedMs: Long,
        nowElapsedMs: Long,
        minIntervalMs: Long = LAUNCH_DEBOUNCE_MS
    ): Boolean {
        if (lastLaunchElapsedMs < 0L) return true
        return nowElapsedMs - lastLaunchElapsedMs >= minIntervalMs
    }

    /** Filtra consola JS del WebView para evitar sobrecarga JNI/IPC durante WebRTC. */
    fun shouldLogConsoleLevel(levelName: String?): Boolean {
        return levelName == "ERROR"
    }

    /** Libera ExoPlayer inactivo cuando Android reporta presión moderada de memoria. */
    fun shouldReleaseIdleExoPlayerOnTrim(
        trimLevel: Int,
        isPlayingExoMedia: Boolean,
        trimThreshold: Int = TRIM_MEMORY_MODERATE_LEVEL
    ): Boolean {
        return !isPlayingExoMedia && trimLevel >= trimThreshold
    }

    /** Resuelve el perfil de streaming Xbox según RAM total y soporte de 64 bits. */
    fun resolveStreamProfile(totalRamBytes: Long, is64Bit: Boolean): XboxStreamProfile {
        return if (totalRamBytes <= LOW_RAM_THRESHOLD_BYTES || !is64Bit) {
            XboxStreamProfile(
                prefer720p = true,
                maxVideoBitrateKbps = BITRATE_720P_KBPS
            )
        } else {
            XboxStreamProfile(
                prefer720p = false,
                maxVideoBitrateKbps = BITRATE_UNCAPPED_KBPS
            )
        }
    }

    /** Ignora el botón B del mando para evitar que Android lo trate como Back del sistema. */
    fun shouldIgnoreGamepadBackKey(keyCode: Int): Boolean {
        return keyCode == KEYCODE_BUTTON_B
    }

    /** Envuelve el script optimizador en una IIFE con la configuración aislada como argumento. */
    fun buildOptimizerBootstrapScript(profile: XboxStreamProfile, rawOptimizerJs: String): String {
        if (rawOptimizerJs.isBlank()) return ""
        return "(function(__omnicastCfg){\ntry{Object.freeze(__omnicastCfg);}catch(_){}\n$rawOptimizerJs\n})({\"prefer720p\":${profile.prefer720p},\"maxVideoBitrateKbps\":${profile.maxVideoBitrateKbps}});\n"
    }
}

/** Estado de suspensión temporal de los servicios de cast mientras Xbox está activo. */
class CastServicesLifecycleState {
    var isSuspended: Boolean = false
        private set

    /** Marca los servicios como suspendidos; devuelve true solo en la transición inicial. */
    fun markSuspendedForXbox(): Boolean {
        if (isSuspended) return false
        isSuspended = true
        return true
    }

    /** Consume la marca al volver a standby; devuelve true si corresponde reactivar servicios. */
    fun consumeResumeFromXbox(): Boolean {
        if (!isSuspended) return false
        isSuspended = false
        return true
    }
}
