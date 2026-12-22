package com.vrcframe.app.data.prefs

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import com.vrcframe.app.data.model.AppLanguage
import java.util.Locale

/**
 * Manages per-app language selection across Android 8–16+.
 *
 * - Android 13+ (API 33+): delegates to system [LocaleManager] so in-app language stays in sync
 *   with Android's Per-App Language settings (`locales_config.xml`).
 * - Android 8–12 (API 26–32): persists to lightweight SharedPreferences and applies via
 *   [wrapBaseContext] in Activity `attachBaseContext`.
 */
object AppLocaleManager {

    private const val PREFS_NAME = "vrcframe_locale_prefs"
    private const val KEY_APP_LANGUAGE = "app_language"

    fun getSavedLanguageSync(context: Context): AppLanguage {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_APP_LANGUAGE, null)
        return AppLanguage.fromName(raw)
    }

    fun applyLanguage(context: Context, language: AppLanguage, activity: Activity? = null) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_APP_LANGUAGE, language.name)
            .apply()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val localeManager = context.getSystemService(LocaleManager::class.java)
            if (localeManager != null) {
                val targetList = if (language == AppLanguage.FOLLOW_SYSTEM) {
                    LocaleList.getEmptyLocaleList()
                } else {
                    LocaleList.forLanguageTags(language.languageTag)
                }
                localeManager.applicationLocales = targetList
                return
            }
        }

        // Pre-Android 13 fallback: update configuration & recreate Activity immediately
        activity?.recreate()
    }

    fun wrapBaseContext(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return base
        }
        val saved = getSavedLanguageSync(base)
        if (saved == AppLanguage.FOLLOW_SYSTEM) {
            return base
        }
        val locale = Locale.forLanguageTag(saved.languageTag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLocales(LocaleList(locale))
        return base.createConfigurationContext(config)
    }
}
