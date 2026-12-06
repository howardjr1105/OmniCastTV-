package com.omnicast.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XboxPlaybackPolicyTest {
    @Test
    fun debouncesRapidXboxLaunches() {
        assertTrue(XboxPlaybackPolicy.shouldAllowLaunch(lastLaunchElapsedMs = -1L, nowElapsedMs = 100L))
        assertFalse(XboxPlaybackPolicy.shouldAllowLaunch(lastLaunchElapsedMs = 1000L, nowElapsedMs = 1000L))
        assertFalse(XboxPlaybackPolicy.shouldAllowLaunch(lastLaunchElapsedMs = 1000L, nowElapsedMs = 900L))
        assertFalse(XboxPlaybackPolicy.shouldAllowLaunch(lastLaunchElapsedMs = 1000L, nowElapsedMs = 1400L))
        assertFalse(XboxPlaybackPolicy.shouldAllowLaunch(lastLaunchElapsedMs = 1000L, nowElapsedMs = 1799L))
        assertTrue(XboxPlaybackPolicy.shouldAllowLaunch(lastLaunchElapsedMs = 1000L, nowElapsedMs = 1800L))
    }

    @Test
    fun logsOnlyErrorWebConsoleMessages() {
        assertTrue(XboxPlaybackPolicy.shouldLogConsoleLevel("ERROR"))
        assertFalse(XboxPlaybackPolicy.shouldLogConsoleLevel("error"))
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
        assertFalse(XboxPlaybackPolicy.shouldReleaseIdleExoPlayerOnTrim(trimLevel = 59, isPlayingExoMedia = false))
        assertFalse(XboxPlaybackPolicy.shouldReleaseIdleExoPlayerOnTrim(trimLevel = 40, isPlayingExoMedia = false))
        assertFalse(XboxPlaybackPolicy.shouldReleaseIdleExoPlayerOnTrim(trimLevel = 80, isPlayingExoMedia = true))
    }

    @Test
    fun resolvesConservativeStreamProfileForLowRamOr32BitDevices() {
        val chromecastHd = XboxPlaybackPolicy.resolveStreamProfile(
            totalRamBytes = 1_473_908_736L,
            is64Bit = false
        )
        assertTrue(chromecastHd.prefer720p)
        assertEquals(8000, chromecastHd.maxVideoBitrateKbps)

        val lowRam64BitTv = XboxPlaybackPolicy.resolveStreamProfile(
            totalRamBytes = 2_000_000_000L,
            is64Bit = true
        )
        assertTrue(lowRam64BitTv.prefer720p)
        assertEquals(8000, lowRam64BitTv.maxVideoBitrateKbps)

        val highRam32BitDevice = XboxPlaybackPolicy.resolveStreamProfile(
            totalRamBytes = 4_000_000_000L,
            is64Bit = false
        )
        assertTrue(highRam32BitDevice.prefer720p)
        assertEquals(8000, highRam32BitDevice.maxVideoBitrateKbps)
    }

    @Test
    fun resolvesHighQualityStreamProfileForPowerful64BitTv() {
        val powerful64BitTv = XboxPlaybackPolicy.resolveStreamProfile(
            totalRamBytes = 4_000_000_000L,
            is64Bit = true
        )
        assertFalse(powerful64BitTv.prefer720p)
        assertEquals(0, powerful64BitTv.maxVideoBitrateKbps)
    }

    @Test
    fun resolvesStreamProfileBoundariesForRamAnd64Bit() {
        val zeroRam = XboxPlaybackPolicy.resolveStreamProfile(totalRamBytes = 0L, is64Bit = true)
        assertTrue(zeroRam.prefer720p)
        assertEquals(8000, zeroRam.maxVideoBitrateKbps)

        val negativeRam = XboxPlaybackPolicy.resolveStreamProfile(totalRamBytes = -1L, is64Bit = true)
        assertTrue(negativeRam.prefer720p)
        assertEquals(8000, negativeRam.maxVideoBitrateKbps)

        val atThreshold = XboxPlaybackPolicy.resolveStreamProfile(totalRamBytes = 2_500_000_000L, is64Bit = true)
        assertTrue(atThreshold.prefer720p)
        assertEquals(8000, atThreshold.maxVideoBitrateKbps)

        val aboveThreshold = XboxPlaybackPolicy.resolveStreamProfile(totalRamBytes = 2_500_000_001L, is64Bit = true)
        assertFalse(aboveThreshold.prefer720p)
        assertEquals(0, aboveThreshold.maxVideoBitrateKbps)
    }

    @Test
    fun ignoresGamepadButtonBAsAndroidBackKey() {
        assertTrue(XboxPlaybackPolicy.shouldIgnoreGamepadBackKey(keyCode = 97))
        assertFalse(XboxPlaybackPolicy.shouldIgnoreGamepadBackKey(keyCode = 4))
    }

    @Test
    fun buildsOptimizerBootstrapScriptAsIsolatedIife() {
        val profile = XboxPlaybackPolicy.resolveStreamProfile(
            totalRamBytes = 1_473_908_736L,
            is64Bit = false
        )
        val rawJs = "console.log('optimizer');"
        val expected =
            "(function(__omnicastCfg){\ntry{Object.freeze(__omnicastCfg);}catch(_){}\n$rawJs\n})({\"prefer720p\":true,\"maxVideoBitrateKbps\":8000});\n"

        val script = XboxPlaybackPolicy.buildOptimizerBootstrapScript(profile, rawJs)

        assertEquals(expected, script)
        assertFalse(script.contains("window.__omnicastXboxConfig"))
    }

    @Test
    fun returnsEmptyBootstrapScriptWhenOptimizerJsIsBlank() {
        val profile = XboxPlaybackPolicy.resolveStreamProfile(
            totalRamBytes = 4_000_000_000L,
            is64Bit = true
        )

        assertEquals("", XboxPlaybackPolicy.buildOptimizerBootstrapScript(profile, ""))
        assertEquals("", XboxPlaybackPolicy.buildOptimizerBootstrapScript(profile, "   \n\t  "))
    }
}
