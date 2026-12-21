package com.vrcframe.app.data.model

import android.net.Uri

sealed interface ProcessResult {
    data class Success(
        val outputUri: Uri,
        val displayName: String,
        val isLivePhoto: Boolean = false,
    ) : ProcessResult

    data class Error(
        val message: String,
        val cause: Throwable? = null,
    ) : ProcessResult
}
