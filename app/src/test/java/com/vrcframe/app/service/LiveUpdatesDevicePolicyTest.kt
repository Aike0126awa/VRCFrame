package com.vrcframe.app.service

import com.vrcframe.app.data.model.LiveUpdatesMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveUpdatesDevicePolicyTest {

    @Test
    fun resolveSupportTier_colorOsDevicesOnApi36_returnsVerified() {
        assertEquals(
            LiveUpdatesSupportTier.VERIFIED,
            LiveUpdatesDevicePolicy.resolveSupportTier(
                sdkInt = 36,
                manufacturer = "OPPO",
                brand = "OPPO",
                display = "ColorOS 17",
                hasOplusMarker = true,
            ),
        )
        assertEquals(
            LiveUpdatesSupportTier.VERIFIED,
            LiveUpdatesDevicePolicy.resolveSupportTier(
                sdkInt = 36,
                manufacturer = "OnePlus",
                brand = "OnePlus",
                hasOplusMarker = true,
            ),
        )
        assertEquals(
            LiveUpdatesSupportTier.VERIFIED,
            LiveUpdatesDevicePolicy.resolveSupportTier(
                sdkInt = 36,
                manufacturer = "realme",
                brand = "realme",
                hasOplusMarker = true,
            ),
        )
    }

    @Test
    fun resolveSupportTier_pixelSamsungAospOnApi36_returnsNativeUnverified() {
        assertEquals(
            LiveUpdatesSupportTier.NATIVE_UNVERIFIED,
            LiveUpdatesDevicePolicy.resolveSupportTier(
                sdkInt = 36,
                manufacturer = "Google",
                brand = "google",
                display = "BP2A.250605.031",
            ),
        )
        assertEquals(
            LiveUpdatesSupportTier.NATIVE_UNVERIFIED,
            LiveUpdatesDevicePolicy.resolveSupportTier(
                sdkInt = 36,
                manufacturer = "samsung",
                brand = "samsung",
                display = "BP2A.250605.031.S9380ZCU1AYE1",
            ),
        )
        assertEquals(
            LiveUpdatesSupportTier.NATIVE_UNVERIFIED,
            LiveUpdatesDevicePolicy.resolveSupportTier(
                sdkInt = 36,
                manufacturer = "AOSP",
                brand = "generic",
                display = "aosp_arm64-userdebug 16",
            ),
        )
    }

    @Test
    fun resolveSupportTier_xiaomiHyperOsOnApi36_returnsUnsupported() {
        assertEquals(
            LiveUpdatesSupportTier.UNSUPPORTED,
            LiveUpdatesDevicePolicy.resolveSupportTier(
                sdkInt = 36,
                manufacturer = "Xiaomi",
                brand = "Xiaomi",
                display = "OS3.0.1.0.WOCCNXM",
                hasMiuiOrHyperOsMarker = true,
            ),
        )
        assertEquals(
            LiveUpdatesSupportTier.UNSUPPORTED,
            LiveUpdatesDevicePolicy.resolveSupportTier(
                sdkInt = 36,
                manufacturer = "Xiaomi",
                brand = "Redmi",
                display = "HyperOS 3.0",
            ),
        )
        assertEquals(
            LiveUpdatesSupportTier.UNSUPPORTED,
            LiveUpdatesDevicePolicy.resolveSupportTier(
                sdkInt = 36,
                manufacturer = "Xiaomi",
                brand = "POCO",
            ),
        )
    }

    @Test
    fun resolveSupportTier_belowApi36_alwaysReturnsUnsupported() {
        assertEquals(
            LiveUpdatesSupportTier.UNSUPPORTED,
            LiveUpdatesDevicePolicy.resolveSupportTier(
                sdkInt = 35,
                manufacturer = "OPPO",
                brand = "OPPO",
                hasOplusMarker = true,
            ),
        )
        assertEquals(
            LiveUpdatesSupportTier.UNSUPPORTED,
            LiveUpdatesDevicePolicy.resolveSupportTier(
                sdkInt = 35,
                manufacturer = "Google",
                brand = "google",
            ),
        )
        assertEquals(
            LiveUpdatesSupportTier.UNSUPPORTED,
            LiveUpdatesDevicePolicy.resolveSupportTier(
                sdkInt = 26,
                manufacturer = "samsung",
                brand = "samsung",
            ),
        )
    }

    @Test
    fun shouldUseLiveUpdates_respectsModeAndApiLevel() {
        // AUTO attempts the public API on verified and unverified native systems.
        assertTrue(
            LiveUpdatesDevicePolicy.shouldUseLiveUpdates(
                tier = LiveUpdatesSupportTier.VERIFIED,
                mode = LiveUpdatesMode.AUTO,
                sdkInt = 36,
            ),
        )
        assertTrue(
            LiveUpdatesDevicePolicy.shouldUseLiveUpdates(
                tier = LiveUpdatesSupportTier.NATIVE_UNVERIFIED,
                mode = LiveUpdatesMode.AUTO,
                sdkInt = 36,
            ),
        )
        assertFalse(
            LiveUpdatesDevicePolicy.shouldUseLiveUpdates(
                tier = LiveUpdatesSupportTier.UNSUPPORTED,
                mode = LiveUpdatesMode.AUTO,
                sdkInt = 36,
            ),
        )

        // FORCE_ENABLE: enabled on any API 36+ device, disabled below API 36
        assertTrue(
            LiveUpdatesDevicePolicy.shouldUseLiveUpdates(
                tier = LiveUpdatesSupportTier.NATIVE_UNVERIFIED,
                mode = LiveUpdatesMode.FORCE_ENABLE,
                sdkInt = 36,
            ),
        )
        assertTrue(
            LiveUpdatesDevicePolicy.shouldUseLiveUpdates(
                tier = LiveUpdatesSupportTier.UNSUPPORTED,
                mode = LiveUpdatesMode.FORCE_ENABLE,
                sdkInt = 36,
            ),
        )
        assertFalse(
            LiveUpdatesDevicePolicy.shouldUseLiveUpdates(
                tier = LiveUpdatesSupportTier.UNSUPPORTED,
                mode = LiveUpdatesMode.FORCE_ENABLE,
                sdkInt = 35,
            ),
        )

        // CLASSIC_ONLY: always disabled
        assertFalse(
            LiveUpdatesDevicePolicy.shouldUseLiveUpdates(
                tier = LiveUpdatesSupportTier.VERIFIED,
                mode = LiveUpdatesMode.CLASSIC_ONLY,
                sdkInt = 36,
            ),
        )
    }

    @Test
    fun shouldPromptForPromotedNotificationPermission_neverDisturbsUnsupportedOrClassic() {
        assertTrue(
            LiveUpdatesDevicePolicy.shouldPromptForPromotedNotificationPermission(
                tier = LiveUpdatesSupportTier.VERIFIED,
                mode = LiveUpdatesMode.AUTO,
                sdkInt = 36,
            ),
        )
        assertTrue(
            LiveUpdatesDevicePolicy.shouldPromptForPromotedNotificationPermission(
                tier = LiveUpdatesSupportTier.UNSUPPORTED,
                mode = LiveUpdatesMode.FORCE_ENABLE,
                sdkInt = 36,
            ),
        )
        assertFalse(
            LiveUpdatesDevicePolicy.shouldPromptForPromotedNotificationPermission(
                tier = LiveUpdatesSupportTier.UNSUPPORTED,
                mode = LiveUpdatesMode.AUTO,
                sdkInt = 36,
            ),
        )
        assertTrue(
            LiveUpdatesDevicePolicy.shouldPromptForPromotedNotificationPermission(
                tier = LiveUpdatesSupportTier.NATIVE_UNVERIFIED,
                mode = LiveUpdatesMode.AUTO,
                sdkInt = 36,
            ),
        )
        assertFalse(
            LiveUpdatesDevicePolicy.shouldPromptForPromotedNotificationPermission(
                tier = LiveUpdatesSupportTier.VERIFIED,
                mode = LiveUpdatesMode.CLASSIC_ONLY,
                sdkInt = 36,
            ),
        )
    }

    @Test
    fun isOplusRom_detectsColorOsOxygenOsRealmeUi_andExcludesAosp() {
        // China / Global ColorOS, OxygenOS, realme UI via ro.build.version.oplusrom
        assertTrue(
            LiveUpdatesDevicePolicy.isOplusRom(
                oplusRomVersion = "V17.0.0",
                oppoRomVersion = "",
                hasOplusSystemPackage = false,
            ),
        )
        // Legacy / alternate ro.build.version.opporom
        assertTrue(
            LiveUpdatesDevicePolicy.isOplusRom(
                oplusRomVersion = "",
                oppoRomVersion = "V16.0",
                hasOplusSystemPackage = false,
            ),
        )
        // Oplus system package fallback (e.g. com.oplus.notificationmanager / com.oplus.battery)
        assertTrue(
            LiveUpdatesDevicePolicy.isOplusRom(
                oplusRomVersion = "",
                oppoRomVersion = "",
                hasOplusSystemPackage = true,
            ),
        )
        // AOSP / LineageOS flashed on OnePlus/OPPO (or Pixel/Samsung/Xiaomi): no Oplus markers
        assertFalse(
            LiveUpdatesDevicePolicy.isOplusRom(
                oplusRomVersion = "",
                oppoRomVersion = "   ",
                hasOplusSystemPackage = false,
            ),
        )
    }

    @Test
    fun usesAppNotificationSettingsForBanner_defaultsToAppPageForChineseOems_andChannelPageForAosp() {
        // ColorOS / Oplus
        assertTrue(
            LiveUpdatesDevicePolicy.usesAppNotificationSettingsForBanner(
                manufacturer = "OPPO",
                brand = "OPPO",
                hasOplusRom = true,
            ),
        )
        // HarmonyOS 4.2 / EMUI
        assertTrue(
            LiveUpdatesDevicePolicy.usesAppNotificationSettingsForBanner(
                manufacturer = "HUAWEI",
                brand = "HUAWEI",
                harmonyVersion = "4.2.0",
                emuiVersion = "EmotionUI_14.2.0",
            ),
        )
        // MagicOS
        assertTrue(
            LiveUpdatesDevicePolicy.usesAppNotificationSettingsForBanner(
                manufacturer = "HONOR",
                brand = "HONOR",
                magicVersion = "8.0.0",
            ),
        )
        // HyperOS / MIUI
        assertTrue(
            LiveUpdatesDevicePolicy.usesAppNotificationSettingsForBanner(
                manufacturer = "Xiaomi",
                brand = "Xiaomi",
                hyperOsVersion = "OS2.0.1.0",
            ),
        )
        // OriginOS / FuntouchOS
        assertTrue(
            LiveUpdatesDevicePolicy.usesAppNotificationSettingsForBanner(
                manufacturer = "vivo",
                brand = "vivo",
                vivoOsVersion = "15.0",
            ),
        )
        // Flyme
        assertTrue(
            LiveUpdatesDevicePolicy.usesAppNotificationSettingsForBanner(
                manufacturer = "meizu",
                brand = "meizu",
                displayId = "Flyme 11.0.0.0A",
            ),
        )
        // Unknown OEM defaults safely to app-level notification settings
        assertTrue(
            LiveUpdatesDevicePolicy.usesAppNotificationSettingsForBanner(
                manufacturer = "SomeCustomOem",
                brand = "SomeCustomOem",
            ),
        )

        // Google Pixel -> channel page
        assertFalse(
            LiveUpdatesDevicePolicy.usesAppNotificationSettingsForBanner(
                manufacturer = "Google",
                brand = "google",
                display = "BP2A.250605.031",
            ),
        )
        // Samsung One UI -> channel page
        assertFalse(
            LiveUpdatesDevicePolicy.usesAppNotificationSettingsForBanner(
                manufacturer = "samsung",
                brand = "samsung",
            ),
        )
        // Generic AOSP -> channel page
        assertFalse(
            LiveUpdatesDevicePolicy.usesAppNotificationSettingsForBanner(
                manufacturer = "AOSP",
                brand = "generic",
                display = "aosp_arm64-userdebug 16",
            ),
        )
        // OnePlus flashed with LineageOS (no Oplus marker) -> channel page
        assertFalse(
            LiveUpdatesDevicePolicy.usesAppNotificationSettingsForBanner(
                manufacturer = "OnePlus",
                brand = "OnePlus",
                display = "lineage_OP60EDL1-userdebug",
                hasOplusRom = false,
            ),
        )
    }

    @Test
    fun isHarmonyOrEmuiRom_detectsHuaweiHarmonyAndEmuiOnly() {
        assertTrue(
            LiveUpdatesDevicePolicy.isHarmonyOrEmuiRom(
                harmonyVersion = "4.2.0",
                emuiVersion = "EmotionUI_14.2.0",
            ),
        )
        assertTrue(
            LiveUpdatesDevicePolicy.isHarmonyOrEmuiRom(
                harmonyVersion = "",
                emuiVersion = "EmotionUI_12.0.0",
            ),
        )
        assertFalse(
            LiveUpdatesDevicePolicy.isHarmonyOrEmuiRom(
                harmonyVersion = "",
                emuiVersion = "  ",
            ),
        )
    }

    @Test
    fun nativeDevicesAttemptPromotionOnlyOnAndroid16AndAbove() {
        for (brand in listOf("Samsung", "Google", "Nothing")) {
            for (sdk in listOf(35, 36, 37)) {
                val tier = LiveUpdatesDevicePolicy.resolveSupportTier(sdk, brand, brand)
                assertEquals("$brand API $sdk", sdk >= 36,
                    LiveUpdatesDevicePolicy.shouldUseLiveUpdates(tier, LiveUpdatesMode.AUTO, sdk))
                assertFalse(LiveUpdatesDevicePolicy.shouldUseLiveUpdates(tier, LiveUpdatesMode.CLASSIC_ONLY, sdk))
            }
        }
    }

    @Test
    fun nowBarGuideIsLimitedToModernSamsungFirmware() {
        fun visible(sdk: Int = 36, maker: String = "Samsung", display: String = "",
                    fingerprint: String = "samsung/product/model", feature: Boolean = false) =
            LiveUpdatesDevicePolicy.showOneUiNowBarGuide(sdk, maker, display, fingerprint, feature)

        assertTrue(visible())
        assertTrue(visible(sdk = 37, fingerprint = "", feature = true))
        assertFalse(visible(sdk = 35, feature = true))
        assertFalse(visible(display = "LineageOS", feature = true))
        assertFalse(visible(fingerprint = "generic/aosp/device"))
        assertFalse(visible(fingerprint = "generic/product/device"))
        for (brand in listOf("OnePlus", "OPPO", "realme", "Google", "Nothing", "Xiaomi")) {
            assertFalse(visible(maker = brand, feature = true))
        }
    }
}
