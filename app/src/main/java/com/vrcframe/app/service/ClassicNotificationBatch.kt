package com.vrcframe.app.service

/** One notification identity across photos, relay waits, and completion. */
internal class ClassicNotificationBatch {
    data class Post(val tag: String, val silentFromStart: Boolean)

    var activeTag: String? = null
        private set

    fun next(completed: Boolean): Post {
        val previous = activeTag
        val tag = previous ?: "frame-" + System.nanoTime()
        activeTag = if (completed) null else tag
        // Changing setSilent mid-banner can cause AndroidX to change the group key.
        // Keep the same alert configuration and rely on setOnlyAlertOnce for updates.
        return Post(tag, silentFromStart = completed && previous == null)
    }

    fun cancel(): String? = activeTag.also { activeTag = null }
}
