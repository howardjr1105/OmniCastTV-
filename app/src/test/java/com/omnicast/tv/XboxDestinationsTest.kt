package com.omnicast.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class XboxDestinationsTest {
    @Test
    fun defaultsToCloudGamingWhenUrlIsMissing() {
        assertEquals(XboxDestinations.CLOUD_GAMING_URL, XboxDestinations.resolveStartUrl(null))
        assertEquals(XboxDestinations.CLOUD_GAMING_URL, XboxDestinations.resolveStartUrl(""))
        assertEquals(XboxDestinations.CLOUD_GAMING_URL, XboxDestinations.resolveStartUrl("   "))
    }

    @Test
    fun allowsCloudGamingAndRemotePlayUrls() {
        assertEquals(
            XboxDestinations.CLOUD_GAMING_URL,
            XboxDestinations.resolveStartUrl(XboxDestinations.CLOUD_GAMING_URL)
        )
        assertEquals(
            XboxDestinations.REMOTE_PLAY_URL,
            XboxDestinations.resolveStartUrl(XboxDestinations.REMOTE_PLAY_URL)
        )
        assertEquals(
            XboxDestinations.REMOTE_PLAY_URL,
            XboxDestinations.resolveStartUrl("  ${XboxDestinations.REMOTE_PLAY_URL}  ")
        )
    }

    @Test
    fun rejectsNonXboxOrInsecureUrls() {
        assertEquals(
            XboxDestinations.CLOUD_GAMING_URL,
            XboxDestinations.resolveStartUrl("http://play.xbox.com/remoteplay")
        )
        assertEquals(
            XboxDestinations.CLOUD_GAMING_URL,
            XboxDestinations.resolveStartUrl("javascript:alert(1)")
        )
        assertEquals(
            XboxDestinations.CLOUD_GAMING_URL,
            XboxDestinations.resolveStartUrl("https://evil-xbox.com/remoteplay")
        )
        assertEquals(
            XboxDestinations.CLOUD_GAMING_URL,
            XboxDestinations.resolveStartUrl("https://example.com")
        )
        assertEquals(
            XboxDestinations.CLOUD_GAMING_URL,
            XboxDestinations.resolveStartUrl("not a valid uri")
        )
    }
}
