package com.omnicast.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XboxDestinationsTest {
    @Test
    fun usesPlayXboxComForCloudGaming() {
        assertEquals("https://play.xbox.com/es-ES", XboxDestinations.CLOUD_GAMING_URL)
        assertEquals("https://play.xbox.com/remoteplay", XboxDestinations.REMOTE_PLAY_URL)
    }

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

    @Test
    fun validatesXboxHttpsUrlAndStartUrlEdgeCases() {
        val allowed = listOf(
            "https://xbox.com/play",
            "HTTPS://PLAY.XBOX.COM/remoteplay",
            "https://play.xbox.com:443/play"
        )
        for (url in allowed) {
            assertTrue(url, XboxDestinations.isXboxHttpsUrl(url))
            assertEquals(url, XboxDestinations.resolveStartUrl(url))
        }

        val rejected = listOf(
            "https://xbox.com@evil.com/play",
            "https://play.xbox.com:8443/play",
            "https://play.xbox.com.evil.com/play",
            "https://.xbox.com/play",
            "//play.xbox.com",
            "file:///etc/passwd",
            "data:text/html,<h1>x</h1>",
            "intent://play.xbox.com/#Intent;scheme=https;end"
        )
        for (url in rejected) {
            assertFalse(url, XboxDestinations.isXboxHttpsUrl(url))
            assertEquals(XboxDestinations.CLOUD_GAMING_URL, XboxDestinations.resolveStartUrl(url))
        }
    }

    @Test
    fun restrictsWebViewNavigationToXboxAndMicrosoftAuthHosts() {
        assertTrue(XboxDestinations.isAllowedNavigationUrl("https://login.live.com/oauth20_authorize.srf"))
        assertTrue(XboxDestinations.isAllowedNavigationUrl("https://login.microsoftonline.com/common/oauth2/v2.0/authorize"))
        assertTrue(XboxDestinations.isAllowedNavigationUrl("https://account.microsoft.com/devices"))
        assertTrue(XboxDestinations.isAllowedNavigationUrl("https://play.xbox.com/es-ES"))

        assertFalse(XboxDestinations.isAllowedNavigationUrl("http://login.live.com/oauth20_authorize.srf"))
        assertFalse(XboxDestinations.isAllowedNavigationUrl("https://evil.com"))
        assertFalse(XboxDestinations.isAllowedNavigationUrl("file:///etc/passwd"))
        assertFalse(XboxDestinations.isAllowedNavigationUrl("https://xbox.com@evil.com"))
    }
}
