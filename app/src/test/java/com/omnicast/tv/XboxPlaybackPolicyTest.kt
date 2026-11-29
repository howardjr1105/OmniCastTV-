package com.omnicast.tv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XboxPlaybackPolicyTest {
    @Test
    fun debouncesRapidXboxLaunches() {
        assertTrue(XboxPlaybackPolicy.shouldAllowLaunch(lastLaunchElapsedMs = -1L, nowElapsedMs = 100L))
        assertFalse(XboxPlaybackPolicy.shouldAllowLaunch(lastLaunchElapsedMs = 1000L, nowElapsedMs = 1400L))
        assertFalse(XboxPlaybackPolicy.shouldAllowLaunch(lastLaunchElapsedMs = 1000L, nowElapsedMs = 1799L))
        assertTrue(XboxPlaybackPolicy.shouldAllowLaunch(lastLaunchElapsedMs = 1000L, nowElapsedMs = 1800L))
    }

    @Test
    fun logsOnlyErrorWebConsoleMessages() {
        assertTrue(XboxPlaybackPolicy.shouldLogConsoleLevel("ERROR"))
        assertFalse(XboxPlaybackPolicy.shouldLogConsoleLevel("WARNING"))
        assertFalse(XboxPlaybackPolicy.shouldLogConsoleLevel("LOG"))
        assertFalse(XboxPlaybackPolicy.shouldLogConsoleLevel("DEBUG"))
        assertFalse(XboxPlaybackPolicy.shouldLogConsoleLevel(null))
    }

    @Test
    fun suspendsAndResumesCastServicesIdempotently() {
        val state = CastServicesLifecycleState()
        assertFalse(state.isSuspended)
        assertFalse(state.consumeResumeFromXbox())

        assertTrue(state.markSuspendedForXbox())
        assertTrue(state.isSuspended)
        assertFalse(state.markSuspendedForXbox())

        assertTrue(state.consumeResumeFromXbox())
        assertFalse(state.isSuspended)
        assertFalse(state.consumeResumeFromXbox())
    }

    @Test
    fun releasesIdleExoPlayerOnModerateMemoryTrim() {
        assertTrue(XboxPlaybackPolicy.shouldReleaseIdleExoPlayerOnTrim(trimLevel = 60, isPlayingExoMedia = false))
        assertFalse(XboxPlaybackPolicy.shouldReleaseIdleExoPlayerOnTrim(trimLevel = 40, isPlayingExoMedia = false))
        assertFalse(XboxPlaybackPolicy.shouldReleaseIdleExoPlayerOnTrim(trimLevel = 80, isPlayingExoMedia = true))
    }
}
