package com.ismeetpandey.droidpad.hid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControllerProfileTest {

    @Test
    fun allProfilesHaveNonBlankBtAndSdpIdentityFields() {
        for (profile in ControllerProfile.values()) {
            assertTrue("${profile.id} btDeviceName blank", profile.btDeviceName.isNotBlank())
            assertTrue("${profile.id} sdpName blank", profile.sdpName.isNotBlank())
            assertTrue("${profile.id} sdpProvider blank", profile.sdpProvider.isNotBlank())
        }
    }

    @Test
    fun profileBtDeviceAndSdpNamesMatchExpectedControllerIdentities() {
        assertEquals("Xbox Wireless Controller", ControllerProfile.UNIVERSAL_XBOX.btDeviceName)
        assertEquals("Xbox Wireless Controller", ControllerProfile.UNIVERSAL_XBOX.sdpName)
        assertEquals("Microsoft", ControllerProfile.UNIVERSAL_XBOX.sdpProvider)

        assertEquals("DualSense Wireless Controller", ControllerProfile.PLAYSTATION_STYLE.btDeviceName)
        assertEquals("Wireless Controller", ControllerProfile.PLAYSTATION_STYLE.sdpName)
        assertEquals("Sony Interactive", ControllerProfile.PLAYSTATION_STYLE.sdpProvider)

        assertEquals("Pro Controller", ControllerProfile.SWITCH_STYLE.btDeviceName)
        assertEquals("Pro Controller", ControllerProfile.SWITCH_STYLE.sdpName)
        assertEquals("Nintendo", ControllerProfile.SWITCH_STYLE.sdpProvider)

        assertEquals("DroidPad Controller", ControllerProfile.MOBILE_ARCADE.btDeviceName)
        assertEquals("DroidPad Wireless Controller", ControllerProfile.MOBILE_ARCADE.sdpName)
        assertEquals("DroidPad", ControllerProfile.MOBILE_ARCADE.sdpProvider)
    }

    @Test
    fun isSpoofedBtNameMatchesOnlySpoofedControllerNames() {
        for (profile in ControllerProfile.values()) {
            assertTrue(
                "Expected ${profile.btDeviceName} to be recognized as spoofed",
                ControllerProfile.isSpoofedBtName(profile.btDeviceName)
            )
        }

        assertFalse(ControllerProfile.isSpoofedBtName(null))
        assertFalse(ControllerProfile.isSpoofedBtName(""))
        assertFalse(ControllerProfile.isSpoofedBtName("   "))
        assertFalse(ControllerProfile.isSpoofedBtName("RMX3870"))
        assertFalse(ControllerProfile.isSpoofedBtName("Ismeet's Phone"))
    }

    @Test
    fun autoBestProfileDefaultsToUniversalXbox() {
        assertEquals(ControllerProfile.UNIVERSAL_XBOX, ControllerProfile.AUTO_BEST_PROFILE)
    }

    @Test
    fun requiresRestartForIdentityChangeDetectsProfileOrSpoofChanges() {
        assertFalse(
            ControllerProfile.requiresRestartForIdentityChange(
                currentEffectiveProfile = ControllerProfile.UNIVERSAL_XBOX,
                targetProfile = ControllerProfile.UNIVERSAL_XBOX,
                currentSpoofEnabled = true,
                targetSpoofEnabled = true
            )
        )
        assertTrue(
            ControllerProfile.requiresRestartForIdentityChange(
                currentEffectiveProfile = ControllerProfile.UNIVERSAL_XBOX,
                targetProfile = ControllerProfile.PLAYSTATION_STYLE,
                currentSpoofEnabled = true,
                targetSpoofEnabled = true
            )
        )
        assertTrue(
            ControllerProfile.requiresRestartForIdentityChange(
                currentEffectiveProfile = ControllerProfile.UNIVERSAL_XBOX,
                targetProfile = ControllerProfile.UNIVERSAL_XBOX,
                currentSpoofEnabled = true,
                targetSpoofEnabled = false
            )
        )
    }
}
