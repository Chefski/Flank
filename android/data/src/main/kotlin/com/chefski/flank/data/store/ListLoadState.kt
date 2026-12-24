package com.chefski.flank.data.store

import com.chefski.flank.data.api.VlrApiException
import com.chefski.flank.data.api.canRetry
import com.chefski.flank.data.api.userMessage

/** Shared load state for list screens (matches, news, rankings, stats). */
sealed interface ListLoadState {
    data object Idle : ListLoadState
    data object Loading : ListLoadState
    data object Loaded : ListLoadState
    data object Empty : ListLoadState

    /**
     * A refresh failed, so the saved copy stays on screen. [isOffline] is true only when the
     * connection was the problem, not the server or the data.
     */
    data class ShowingSaved(val message: String, val isOffline: Boolean) : ListLoadState

    data class Failed(val message: String, val retryable: Boolean) : ListLoadState

    val isShowingSaved: Boolean get() = this is ShowingSaved
    val isFailed: Boolean get() = this is Failed

    /** The last refresh failed, whether or not saved content is on screen. */
    val isFailing: Boolean get() = isShowingSaved || isFailed

    /** Nothing has come of the first load yet. */
    val isFirstLoad: Boolean get() = this == Idle || this == Loading

    companion object {
        /**
         * The state after a failed load. Content already on screen stays visible with a
         * notice saying why; otherwise the screen shows an error with an optional retry.
         */
        fun afterFailure(error: Throwable, hasContent: Boolean): ListLoadState =
            if (hasContent) {
                ShowingSaved(error.userMessage, (error as? VlrApiException)?.isOffline ?: false)
            } else {
                Failed(error.userMessage, error.canRetry)
            }

        internal fun of(items: List<*>): ListLoadState = if (items.isEmpty()) Empty else Loaded
    }
}

/** Why a refresh failed while saved content stays on screen. */
data class RefreshFailure(
    val message: String,
    /** True only when the connection was the problem, not the server or the data. */
    val isOffline: Boolean,
) {
    constructor(error: Throwable) : this(error.userMessage, (error as? VlrApiException)?.isOffline ?: false)
}
