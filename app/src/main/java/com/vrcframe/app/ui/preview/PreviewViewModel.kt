package com.vrcframe.app.ui.preview

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vrcframe.app.data.media.ExifMetadataReader
import com.vrcframe.app.data.model.PhotoMetadata
import com.vrcframe.app.data.model.ProcessResult
import com.vrcframe.app.data.model.WatermarkRenderParams
import com.vrcframe.app.data.model.WatermarkSettings
import com.vrcframe.app.data.prefs.SettingsRepository
import com.vrcframe.app.engine.FrameRenderer
import com.vrcframe.app.engine.livephoto.LivePhotoProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PreviewUiState(
    val uris: List<Uri> = emptyList(),
    val currentIndex: Int = 0,
    val isFromExternalShare: Boolean = false,
    val metadata: PhotoMetadata? = null,
    val previewBitmap: Bitmap? = null,
    val authorName: String = "",
    val dateText: String = "",
    val locationText: String = "",
    val noteText: String = "",
    val preserveLivePhoto: Boolean = true,
    val isLoading: Boolean = false,
    val isExporting: Boolean = false,
    val exportProgressText: String? = null,
    val snackbarMessage: String? = null,
) {
    val currentUri: Uri? get() = uris.getOrNull(currentIndex)
    val hasPhoto: Boolean get() = currentUri != null
}

class PreviewViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepository = SettingsRepository(application)

    private val _uiState = MutableStateFlow(PreviewUiState())
    val uiState: StateFlow<PreviewUiState> = _uiState.asStateFlow()

    val settingsFlow = settingsRepository.settingsFlow

    private var cachedSourcePreview: Bitmap? = null
    private var renderJob: Job? = null
    private var loadJob: Job? = null

    fun setPhotos(uris: List<Uri>, fromExternalShare: Boolean = false) {
        if (uris.isEmpty()) return
        _uiState.update {
            it.copy(
                uris = uris,
                currentIndex = 0,
                isFromExternalShare = fromExternalShare,
                noteText = "",
            )
        }
        loadPhotoAt(0)
    }

    fun selectIndex(index: Int) {
        val list = _uiState.value.uris
        if (index !in list.indices || index == _uiState.value.currentIndex) return
        _uiState.update { it.copy(currentIndex = index, noteText = "") }
        loadPhotoAt(index)
    }

    fun clearPhotos() {
        loadJob?.cancel()
        renderJob?.cancel()
        cachedSourcePreview?.recycle()
        cachedSourcePreview = null
        _uiState.value = PreviewUiState()
    }

    private fun loadPhotoAt(index: Int) {
        val uri = _uiState.value.uris.getOrNull(index) ?: return
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val app = getApplication<Application>()
            val settings: WatermarkSettings = settingsRepository.getSettings()

            val rawMetadata = ExifMetadataReader.readMetadata(
                context = app,
                uri = uri,
                granularity = settings.locationGranularity,
                fallbackLocation = settings.fallbackLocation,
                allowOnlineGeocoding = settings.allowOnlineGeocoding,
            )
            val detectedLive = LivePhotoProcessor.detectIsLivePhoto(app, uri)
            val metadata = rawMetadata.copy(isLivePhoto = detectedLive)

            val previewSource = withContext(Dispatchers.IO) {
                FrameRenderer.decodeOrientedBitmap(
                    context = app,
                    uri = uri,
                    orientation = metadata.orientation,
                    maxEdgePx = PREVIEW_MAX_EDGE,
                )
            }

            cachedSourcePreview?.recycle()
            cachedSourcePreview = previewSource

            val formattedDate = ExifMetadataReader.formatDate(
                metadata.takenTimeMillis,
                settings.dateFormat,
            )

            _uiState.update {
                it.copy(
                    metadata = metadata,
                    authorName = settings.authorName,
                    dateText = formattedDate,
                    locationText = metadata.resolvedLocation,
                    preserveLivePhoto = settings.preserveLivePhoto,
                    isLoading = false,
                    snackbarMessage = if (previewSource == null) "无法读取该图片" else null,
                )
            }
            rerenderPreview()
        }
    }

    fun updateAuthorName(value: String) {
        _uiState.update { it.copy(authorName = value) }
        rerenderPreview()
    }

    fun updateDateText(value: String) {
        _uiState.update { it.copy(dateText = value) }
        rerenderPreview()
    }

    fun updateLocationText(value: String) {
        _uiState.update { it.copy(locationText = value) }
        rerenderPreview()
    }

    fun updateNoteText(value: String) {
        _uiState.update { it.copy(noteText = value) }
        rerenderPreview()
    }

    fun updatePreserveLivePhoto(enabled: Boolean) {
        _uiState.update { it.copy(preserveLivePhoto = enabled) }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    private fun rerenderPreview() {
        val src = cachedSourcePreview ?: return
        val state = _uiState.value
        val params = WatermarkRenderParams(
            authorName = state.authorName,
            dateText = state.dateText,
            locationText = state.locationText,
            noteText = state.noteText,
        )
        renderJob?.cancel()
        renderJob = viewModelScope.launch {
            val rendered = withContext(Dispatchers.Default) {
                FrameRenderer.renderStaticFramedBitmap(src, params)
            }
            _uiState.update { it.copy(previewBitmap = rendered) }
        }
    }

    fun exportCurrentPhoto() {
        val state = _uiState.value
        val uri = state.currentUri ?: return
        val metadata = state.metadata ?: return
        if (state.isExporting) return

        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true, exportProgressText = "正在导出原图...") }
            val settings = settingsRepository.getSettings()
            val params = WatermarkRenderParams(
                authorName = state.authorName,
                dateText = state.dateText,
                locationText = state.locationText,
                noteText = state.noteText,
            )
            val result = LivePhotoProcessor.processPhoto(
                context = getApplication(),
                sourceUri = uri,
                metadata = metadata,
                params = params,
                jpegQuality = settings.jpegQuality,
                preserveLivePhoto = state.preserveLivePhoto,
                onStageChange = { stage ->
                    _uiState.update { it.copy(exportProgressText = stage) }
                },
            )
            val message = when (result) {
                is ProcessResult.Success -> {
                    val tag = if (result.isLivePhoto) "实况照片" else "照片"
                    "已保存$tag 到 Pictures/VRCFrame/${result.displayName}"
                }
                is ProcessResult.Error -> "导出失败：${result.message}"
            }
            _uiState.update {
                it.copy(
                    isExporting = false,
                    exportProgressText = null,
                    snackbarMessage = message,
                )
            }
        }
    }

    fun exportAllPhotos() {
        val state = _uiState.value
        val uris = state.uris
        if (uris.isEmpty() || state.isExporting) return

        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            val app = getApplication<Application>()
            val settings = settingsRepository.getSettings()
            var successCount = 0
            var failCount = 0

            uris.forEachIndexed { idx, uri ->
                _uiState.update {
                    it.copy(exportProgressText = "正在导出 ${idx + 1} / ${uris.size}...")
                }
                val metadata = if (idx == state.currentIndex && state.metadata != null) {
                    state.metadata
                } else {
                    ExifMetadataReader.readMetadata(
                        context = app,
                        uri = uri,
                        granularity = settings.locationGranularity,
                        fallbackLocation = settings.fallbackLocation,
                        allowOnlineGeocoding = settings.allowOnlineGeocoding,
                    )
                }
                val params = if (idx == state.currentIndex) {
                    WatermarkRenderParams(
                        authorName = state.authorName,
                        dateText = state.dateText,
                        locationText = state.locationText,
                        noteText = state.noteText,
                    )
                } else {
                    WatermarkRenderParams(
                        authorName = state.authorName.ifBlank { settings.authorName },
                        dateText = ExifMetadataReader.formatDate(
                            metadata.takenTimeMillis,
                            settings.dateFormat,
                        ),
                        locationText = metadata.resolvedLocation,
                        noteText = "",
                    )
                }
                when (
                    LivePhotoProcessor.processPhoto(
                        context = app,
                        sourceUri = uri,
                        metadata = metadata,
                        params = params,
                        jpegQuality = settings.jpegQuality,
                        preserveLivePhoto = state.preserveLivePhoto,
                        onStageChange = { stage ->
                            _uiState.update {
                                it.copy(exportProgressText = "(${idx + 1}/${uris.size}) $stage")
                            }
                        },
                    )
                ) {
                    is ProcessResult.Success -> successCount++
                    is ProcessResult.Error -> failCount++
                }
            }

            val msg = if (failCount == 0) {
                "已全部导出 $successCount 张到 Pictures/VRCFrame/"
            } else {
                "导出完成：成功 $successCount 张，失败 $failCount 张"
            }
            _uiState.update {
                it.copy(
                    isExporting = false,
                    exportProgressText = null,
                    snackbarMessage = msg,
                )
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        cachedSourcePreview?.recycle()
        cachedSourcePreview = null
    }

    companion object {
        private const val PREVIEW_MAX_EDGE = 1600
    }
}
