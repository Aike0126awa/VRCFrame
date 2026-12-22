package com.vrcframe.app.ui.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vrcframe.app.data.model.AppLanguage
import com.vrcframe.app.data.model.DateFormatStyle
import com.vrcframe.app.data.model.LiveUpdatesMode
import com.vrcframe.app.data.model.LocationGranularity
import com.vrcframe.app.data.model.WatermarkLanguage
import com.vrcframe.app.data.model.WatermarkSettings
import com.vrcframe.app.data.prefs.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = SettingsRepository(application)

    private val _isSettingsLoaded = MutableStateFlow(false)
    val isSettingsLoaded: StateFlow<Boolean> = _isSettingsLoaded.asStateFlow()

    val settings: StateFlow<WatermarkSettings> = repository.settingsFlow
        .onEach { _isSettingsLoaded.value = true }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = WatermarkSettings(),
        )

    fun setAuthorName(name: String) = viewModelScope.launch {
        repository.updateAuthorName(name)
    }

    fun setDateFormat(style: DateFormatStyle) = viewModelScope.launch {
        repository.updateDateFormat(style)
    }

    fun setLocationGranularity(granularity: LocationGranularity) = viewModelScope.launch {
        repository.updateLocationGranularity(granularity)
    }

    fun setFallbackLocation(location: String) = viewModelScope.launch {
        repository.updateFallbackLocation(location)
    }

    fun setJpegQuality(quality: Int) = viewModelScope.launch {
        repository.updateJpegQuality(quality)
    }

    fun setPreserveLivePhoto(enabled: Boolean) = viewModelScope.launch {
        repository.updatePreserveLivePhoto(enabled)
    }

    fun setAllowOnlineGeocoding(enabled: Boolean) = viewModelScope.launch {
        repository.updateAllowOnlineGeocoding(enabled)
    }

    fun setOverlayBubbleEnabled(enabled: Boolean) = viewModelScope.launch {
        repository.updateOverlayBubbleEnabled(enabled)
    }

    fun setLiveUpdatesMode(mode: LiveUpdatesMode) = viewModelScope.launch {
        repository.updateLiveUpdatesMode(mode)
    }

    fun markNativeUnverifiedDialogShown() = viewModelScope.launch {
        repository.markNativeUnverifiedDialogShown()
    }

    fun markOnboardingPermissionsCompleted() = viewModelScope.launch {
        repository.markOnboardingPermissionsCompleted()
    }

    fun setAppLanguage(language: AppLanguage) = viewModelScope.launch {
        repository.updateAppLanguage(language)
    }

    fun setWatermarkLanguage(language: WatermarkLanguage) = viewModelScope.launch {
        repository.updateWatermarkLanguage(language)
    }
}
