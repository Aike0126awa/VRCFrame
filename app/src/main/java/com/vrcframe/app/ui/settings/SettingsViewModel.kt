package com.vrcframe.app.ui.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vrcframe.app.data.model.DateFormatStyle
import com.vrcframe.app.data.model.LocationGranularity
import com.vrcframe.app.data.model.WatermarkSettings
import com.vrcframe.app.data.prefs.SettingsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = SettingsRepository(application)

    val settings: StateFlow<WatermarkSettings> = repository.settingsFlow.stateIn(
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
}
