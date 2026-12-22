package com.vrcframe.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vrcframe.app.data.model.AppLanguage
import com.vrcframe.app.data.model.DateFormatStyle
import com.vrcframe.app.data.model.LiveUpdatesMode
import com.vrcframe.app.data.model.LocationGranularity
import com.vrcframe.app.data.model.WatermarkLanguage
import com.vrcframe.app.data.model.WatermarkSettings
import com.vrcframe.app.service.AutoWatermarkProgressNotifier
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "vrcframe_settings"
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val AUTHOR_NAME = stringPreferencesKey("author_name")
        val DATE_FORMAT = stringPreferencesKey("date_format")
        val LOCATION_GRANULARITY = stringPreferencesKey("location_granularity")
        val FALLBACK_LOCATION = stringPreferencesKey("fallback_location")
        val JPEG_QUALITY = intPreferencesKey("jpeg_quality")
        val PRESERVE_LIVE_PHOTO = booleanPreferencesKey("preserve_live_photo")
        val AUTO_WATERMARK_ENABLED = booleanPreferencesKey("auto_watermark_enabled")
        val ALLOW_ONLINE_GEOCODING = booleanPreferencesKey("allow_online_geocoding")
        val OVERLAY_BUBBLE_ENABLED = booleanPreferencesKey("overlay_bubble_enabled")
        val LIVE_UPDATES_MODE = stringPreferencesKey("live_updates_mode")
        val HAS_SHOWN_NATIVE_UNVERIFIED_DIALOG =
            booleanPreferencesKey("has_shown_native_unverified_dialog")
        val HAS_COMPLETED_ONBOARDING_PERMISSIONS =
            booleanPreferencesKey("has_completed_onboarding_permissions")
        val APP_LANGUAGE = stringPreferencesKey("app_language")
        val WATERMARK_LANGUAGE = stringPreferencesKey("watermark_language")
        val PROCESSED_MEDIA_IDS = stringPreferencesKey("processed_media_ids")
    }

    val settingsFlow: Flow<WatermarkSettings> = context.settingsDataStore.data.map { prefs ->
        WatermarkSettings(
            authorName = prefs[Keys.AUTHOR_NAME] ?: "VRCPhotographer",
            dateFormat = DateFormatStyle.fromName(prefs[Keys.DATE_FORMAT]),
            locationGranularity = LocationGranularity.fromName(prefs[Keys.LOCATION_GRANULARITY]),
            fallbackLocation = prefs[Keys.FALLBACK_LOCATION] ?: "",
            jpegQuality = (prefs[Keys.JPEG_QUALITY] ?: 95).coerceIn(70, 100),
            preserveLivePhoto = prefs[Keys.PRESERVE_LIVE_PHOTO] ?: true,
            autoWatermarkEnabled = prefs[Keys.AUTO_WATERMARK_ENABLED] ?: false,
            allowOnlineGeocoding = prefs[Keys.ALLOW_ONLINE_GEOCODING] ?: false,
            overlayBubbleEnabled = prefs[Keys.OVERLAY_BUBBLE_ENABLED] ?: true,
            liveUpdatesMode = LiveUpdatesMode.fromName(prefs[Keys.LIVE_UPDATES_MODE]),
            hasShownNativeUnverifiedDialog =
                prefs[Keys.HAS_SHOWN_NATIVE_UNVERIFIED_DIALOG] ?: false,
            hasCompletedOnboardingPermissions =
                prefs[Keys.HAS_COMPLETED_ONBOARDING_PERMISSIONS] ?: false,
            appLanguage = AppLanguage.fromName(prefs[Keys.APP_LANGUAGE]),
            watermarkLanguage = WatermarkLanguage.fromName(prefs[Keys.WATERMARK_LANGUAGE]),
        )
    }

    suspend fun getSettings(): WatermarkSettings = settingsFlow.first()

    suspend fun updateAuthorName(name: String) {
        context.settingsDataStore.edit { it[Keys.AUTHOR_NAME] = name }
    }

    suspend fun updateDateFormat(style: DateFormatStyle) {
        context.settingsDataStore.edit { it[Keys.DATE_FORMAT] = style.name }
    }

    suspend fun updateLocationGranularity(granularity: LocationGranularity) {
        context.settingsDataStore.edit { it[Keys.LOCATION_GRANULARITY] = granularity.name }
    }

    suspend fun updateFallbackLocation(location: String) {
        context.settingsDataStore.edit { it[Keys.FALLBACK_LOCATION] = location }
    }

    suspend fun updateJpegQuality(quality: Int) {
        context.settingsDataStore.edit { it[Keys.JPEG_QUALITY] = quality.coerceIn(70, 100) }
    }

    suspend fun updatePreserveLivePhoto(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.PRESERVE_LIVE_PHOTO] = enabled }
    }

    suspend fun updateAutoWatermarkEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.AUTO_WATERMARK_ENABLED] = enabled }
    }

    suspend fun updateAllowOnlineGeocoding(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.ALLOW_ONLINE_GEOCODING] = enabled }
    }

    suspend fun updateOverlayBubbleEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.OVERLAY_BUBBLE_ENABLED] = enabled }
    }

    suspend fun updateLiveUpdatesMode(mode: LiveUpdatesMode) {
        AutoWatermarkProgressNotifier.setLiveUpdatesMode(mode)
        context.settingsDataStore.edit { it[Keys.LIVE_UPDATES_MODE] = mode.name }
    }

    suspend fun markNativeUnverifiedDialogShown() {
        context.settingsDataStore.edit { it[Keys.HAS_SHOWN_NATIVE_UNVERIFIED_DIALOG] = true }
    }

    suspend fun markOnboardingPermissionsCompleted() {
        context.settingsDataStore.edit { it[Keys.HAS_COMPLETED_ONBOARDING_PERMISSIONS] = true }
    }

    suspend fun updateAppLanguage(language: AppLanguage) {
        context.settingsDataStore.edit { it[Keys.APP_LANGUAGE] = language.name }
    }

    suspend fun updateWatermarkLanguage(language: WatermarkLanguage) {
        context.settingsDataStore.edit { it[Keys.WATERMARK_LANGUAGE] = language.name }
    }

    suspend fun isMediaIdProcessed(mediaId: Long): Boolean {
        val csv = context.settingsDataStore.data.first()[Keys.PROCESSED_MEDIA_IDS]
        return parseIdSet(csv).contains(mediaId)
    }

    suspend fun markMediaIdProcessed(mediaId: Long) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.PROCESSED_MEDIA_IDS] = appendBoundedMediaId(
                existingCsv = prefs[Keys.PROCESSED_MEDIA_IDS],
                newId = mediaId,
                maxEntries = MAX_PROCESSED_MEDIA_IDS,
            )
        }
    }

    companion object {
        const val MAX_PROCESSED_MEDIA_IDS = 500

        internal fun parseIdSet(csv: String?): Set<Long> {
            if (csv.isNullOrBlank()) return emptySet()
            val result = LinkedHashSet<Long>()
            csv.split(',').forEach { token ->
                token.trim().toLongOrNull()?.let { result.add(it) }
            }
            return result
        }

        /**
         * Maintains an insertion-ordered (LRU-like) bounded set of processed MediaStore IDs.
         * Moves re-inserted IDs to the tail and evicts oldest entries beyond [maxEntries].
         */
        internal fun appendBoundedMediaId(
            existingCsv: String?,
            newId: Long,
            maxEntries: Int = MAX_PROCESSED_MEDIA_IDS,
        ): String {
            val ordered = LinkedHashSet<Long>()
            if (!existingCsv.isNullOrBlank()) {
                existingCsv.split(',').forEach { token ->
                    token.trim().toLongOrNull()?.let { ordered.add(it) }
                }
            }
            ordered.remove(newId)
            ordered.add(newId)
            while (ordered.size > maxEntries) {
                val oldest = ordered.firstOrNull() ?: break
                ordered.remove(oldest)
            }
            return ordered.joinToString(",")
        }
    }
}
