package com.vrcframe.app.service

import android.content.Context
import android.os.Build
import com.vrcframe.app.data.model.LiveUpdatesMode

enum class LiveUpdatesSupportTier {
    /** Real-device verified OEM ROM (OPPO / OnePlus / realme ColorOS 16+ / 17). */
    VERIFIED,

    /** Android 16+ device with native Live Updates support, not yet verified on real hardware. */
    NATIVE_UNVERIFIED,

    /** Below Android 16, or known incompatible / proprietary live-window ROM (e.g. HyperOS / MIUI). */
    UNSUPPORTED,
}

/**
 * Cross-OEM compatibility policy for Android 16+ (API 36+) Live Updates notifications.
 */
object LiveUpdatesDevicePolicy {

    const val MIN_LIVE_UPDATES_SDK = 36

    private val OPLUS_BRANDS = setOf("oppo", "oneplus", "realme")
    private val OPLUS_SYSTEM_PACKAGES = listOf(
        "com.oplus.notificationmanager",
        "com.oplus.battery",
    )
    private val XIAOMI_BRANDS = setOf("xiaomi", "redmi", "poco", "blackshark")
    private val OTHER_PROPRIETARY_BRANDS = setOf("huawei", "honor", "meizu", "vivo", "iqoo")
    private val CHANNEL_BANNER_FRIENDLY_BRANDS = setOf(
        "google",
        "samsung",
        "sony",
        "nothing",
        "motorola",
        "nokia",
        "hmd",
        "asus",
        "fairphone",
        "aosp",
        "android",
        "generic",
    )
    private val CUSTOM_AOSP_MARKERS = listOf(
        "lineage",
        "aosp",
        "crdroid",
        "evolution",
        "pixelos",
        "calyxos",
        "grapheneos",
        "pixelexperience",
    )

    /**
     * Accurately identifies Oplus-based ROMs (China/Global ColorOS, OxygenOS, realme UI)
     * without misclassifying OPPO/OnePlus/realme devices flashed with AOSP/custom ROMs.
     */
    fun isOplusRom(context: Context): Boolean {
        val oplusRomVersion = readSystemProperty("ro.build.version.oplusrom")
        val oppoRomVersion = readSystemProperty("ro.build.version.opporom")
        val hasOplusPkg = OPLUS_SYSTEM_PACKAGES.any { pkg ->
            runCatching {
                context.packageManager.getPackageInfo(pkg, 0)
                true
            }.getOrDefault(false)
        }
        return isOplusRom(
            oplusRomVersion = oplusRomVersion,
            oppoRomVersion = oppoRomVersion,
            hasOplusSystemPackage = hasOplusPkg,
        )
    }

    fun isOplusRom(
        oplusRomVersion: String = "",
        oppoRomVersion: String = "",
        hasOplusSystemPackage: Boolean = false,
    ): Boolean {
        return oplusRomVersion.isNotBlank() ||
            oppoRomVersion.isNotBlank() ||
            hasOplusSystemPackage
    }

    /**
     * Identifies Huawei HarmonyOS / EMUI ROMs where Huawei's NotificationAllChannelSettingsActivity
     * (containing the real banner switch) is guarded by signature|privileged ACCESS_INTERFACE
     * permission and AOSP's ACTION_APP_NOTIFICATION_SETTINGS opens a legacy screen without it.
     */
    fun isHarmonyOrEmuiRom(context: Context): Boolean {
        return isHarmonyOrEmuiRom(
            harmonyVersion = readSystemProperty("hw_sc.build.platform.version"),
            emuiVersion = readSystemProperty("ro.build.version.emui"),
        )
    }

    fun isHarmonyOrEmuiRom(
        harmonyVersion: String = "",
        emuiVersion: String = "",
    ): Boolean {
        return harmonyVersion.isNotBlank() || emuiVersion.isNotBlank()
    }

    /**
     * Determines whether banner (heads-up) notification toggles live on the app-level notification
     * settings screen ([android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS]) rather than
     * the per-channel sub-screen ([android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS]).
     *
     * Defaults to `true` (app-level) so Chinese OEM ROMs (ColorOS, HarmonyOS/EMUI, MagicOS,
     * HyperOS/MIUI, OriginOS, Flyme, etc.) never land on a sub-channel screen lacking banner toggles.
     * Returns `false` only for explicitly recognized stock/AOSP/One UI environments without OEM markers.
     */
    fun usesAppNotificationSettingsForBanner(context: Context): Boolean {
        return usesAppNotificationSettingsForBanner(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            brand = Build.BRAND.orEmpty(),
            display = Build.DISPLAY.orEmpty(),
            fingerprint = Build.FINGERPRINT.orEmpty(),
            hasOplusRom = isOplusRom(context),
            harmonyVersion = readSystemProperty("hw_sc.build.platform.version"),
            emuiVersion = readSystemProperty("ro.build.version.emui"),
            magicVersion = readSystemProperty("ro.build.version.magic"),
            hyperOsVersion = readSystemProperty("ro.mi.os.version.name"),
            miuiVersion = readSystemProperty("ro.miui.ui.version.name"),
            vivoOsVersion = readSystemProperty("ro.vivo.os.version"),
            displayId = readSystemProperty("ro.build.display.id"),
        )
    }

    fun usesAppNotificationSettingsForBanner(
        manufacturer: String = "",
        brand: String = "",
        display: String = "",
        fingerprint: String = "",
        hasOplusRom: Boolean = false,
        harmonyVersion: String = "",
        emuiVersion: String = "",
        magicVersion: String = "",
        hyperOsVersion: String = "",
        miuiVersion: String = "",
        vivoOsVersion: String = "",
        displayId: String = "",
    ): Boolean {
        val mfr = manufacturer.trim().lowercase()
        val brd = brand.trim().lowercase()
        val disp = display.trim().lowercase()
        val fp = fingerprint.trim().lowercase()
        val dispId = displayId.trim().lowercase()

        val hasChineseOemMarker = hasOplusRom ||
            harmonyVersion.isNotBlank() ||
            emuiVersion.isNotBlank() ||
            magicVersion.isNotBlank() ||
            hyperOsVersion.isNotBlank() ||
            miuiVersion.isNotBlank() ||
            vivoOsVersion.isNotBlank() ||
            dispId.contains("flyme") ||
            disp.contains("flyme")
        if (hasChineseOemMarker) {
            return true
        }

        val isCustomAosp = CUSTOM_AOSP_MARKERS.any { marker ->
            disp.contains(marker) || fp.contains(marker) || dispId.contains(marker)
        }
        val isChannelFriendlyBrand =
            mfr in CHANNEL_BANNER_FRIENDLY_BRANDS || brd in CHANNEL_BANNER_FRIENDLY_BRANDS
        if (isCustomAosp || isChannelFriendlyBrand) {
            return false
        }

        return true
    }

    /** UI hint only. This does not change the promotion policy or require a Samsung SDK. */
    fun showOneUiNowBarGuide(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < MIN_LIVE_UPDATES_SDK ||
            !Build.MANUFACTURER.equals("samsung", ignoreCase = true)
        ) return false
        return showOneUiNowBarGuide(
            Build.VERSION.SDK_INT, Build.MANUFACTURER, Build.DISPLAY, Build.FINGERPRINT,
            hasOneUiFeature = context.packageManager.hasSystemFeature("com.samsung.feature.samsung_experience_mobile") ||
                context.packageManager.hasSystemFeature("com.samsung.feature.samsung_experience_mobile_lite"),
        )
    }

    internal fun showOneUiNowBarGuide(
        sdk: Int,
        manufacturer: String,
        display: String,
        fingerprint: String,
        hasOneUiFeature: Boolean,
    ): Boolean {
        if (sdk < MIN_LIVE_UPDATES_SDK || !manufacturer.equals("samsung", ignoreCase = true)) return false
        val build = "$display $fingerprint".lowercase()
        if (CUSTOM_AOSP_MARKERS.any { it in build }) return false
        return hasOneUiFeature || fingerprint.startsWith("samsung/", ignoreCase = true)
    }

    fun resolveSupportTier(context: Context): LiveUpdatesSupportTier {
        val hasOplusMarker = isOplusRom(context)
        val hasMiuiOrHyperOsMarker = readSystemProperty("ro.mi.os.version.name").isNotEmpty() ||
            readSystemProperty("ro.miui.ui.version.name").isNotEmpty()

        return resolveSupportTier(
            sdkInt = Build.VERSION.SDK_INT,
            manufacturer = Build.MANUFACTURER.orEmpty(),
            brand = Build.BRAND.orEmpty(),
            display = Build.DISPLAY.orEmpty(),
            fingerprint = Build.FINGERPRINT.orEmpty(),
            hasOplusMarker = hasOplusMarker,
            hasMiuiOrHyperOsMarker = hasMiuiOrHyperOsMarker,
        )
    }

    fun resolveSupportTier(
        sdkInt: Int,
        manufacturer: String,
        brand: String,
        display: String = "",
        fingerprint: String = "",
        hasOplusMarker: Boolean = false,
        hasMiuiOrHyperOsMarker: Boolean = false,
    ): LiveUpdatesSupportTier {
        if (sdkInt < MIN_LIVE_UPDATES_SDK) {
            return LiveUpdatesSupportTier.UNSUPPORTED
        }

        val mfr = manufacturer.trim().lowercase()
        val brd = brand.trim().lowercase()
        val disp = display.trim().lowercase()
        val fp = fingerprint.trim().lowercase()

        // Known incompatible / proprietary live-window systems (Xiaomi HyperOS / MIUI, etc.)
        val isXiaomiFamily = mfr in XIAOMI_BRANDS ||
            brd in XIAOMI_BRANDS ||
            hasMiuiOrHyperOsMarker ||
            disp.contains("hyperos") ||
            disp.contains("miui") ||
            fp.contains("hyperos") ||
            fp.contains("miui")
        if (isXiaomiFamily) {
            return LiveUpdatesSupportTier.UNSUPPORTED
        }

        val isOtherProprietary = mfr in OTHER_PROPRIETARY_BRANDS ||
            brd in OTHER_PROPRIETARY_BRANDS ||
            disp.contains("harmonyos") ||
            disp.contains("magicos") ||
            disp.contains("originos") ||
            disp.contains("flyme")
        if (isOtherProprietary) {
            return LiveUpdatesSupportTier.UNSUPPORTED
        }

        // Verified ColorOS 16+ / 17 devices (OPPO / OnePlus / realme)
        val isOplusBrand = mfr in OPLUS_BRANDS || brd in OPLUS_BRANDS
        if (hasOplusMarker || isOplusBrand) {
            val isCustomAospRom = !hasOplusMarker && CUSTOM_AOSP_MARKERS.any { marker ->
                disp.contains(marker) || fp.contains(marker)
            }
            return if (isCustomAospRom) {
                LiveUpdatesSupportTier.NATIVE_UNVERIFIED
            } else {
                LiveUpdatesSupportTier.VERIFIED
            }
        }

        // Remaining Android 16+ devices (Google Pixel, Samsung One UI 8+, AOSP/near-stock, etc.)
        return LiveUpdatesSupportTier.NATIVE_UNVERIFIED
    }

    fun shouldUseLiveUpdates(
        tier: LiveUpdatesSupportTier,
        mode: LiveUpdatesMode,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): Boolean {
        if (sdkInt < MIN_LIVE_UPDATES_SDK) return false
        return when (mode) {
            LiveUpdatesMode.AUTO -> tier != LiveUpdatesSupportTier.UNSUPPORTED
            LiveUpdatesMode.FORCE_ENABLE -> true
            LiveUpdatesMode.CLASSIC_ONLY -> false
        }
    }

    fun shouldPromptForPromotedNotificationPermission(
        tier: LiveUpdatesSupportTier,
        mode: LiveUpdatesMode,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): Boolean = shouldUseLiveUpdates(tier = tier, mode = mode, sdkInt = sdkInt)

    private fun readSystemProperty(key: String): String {
        return runCatching {
            val clazz = Class.forName("android.os.SystemProperties")
            val method = clazz.getMethod("get", String::class.java, String::class.java)
            (method.invoke(null, key, "") as? String).orEmpty().trim()
        }.getOrDefault("")
    }
}
