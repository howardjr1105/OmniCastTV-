package com.omnicast.tv

/** Políticas puras para el modo Xbox (pruebas JVM sin dependencias de Android). */
object XboxPlaybackPolicy {
    const val LAUNCH_DEBOUNCE_MS = 800L
    const val TRIM_MEMORY_MODERATE_LEVEL = 60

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
