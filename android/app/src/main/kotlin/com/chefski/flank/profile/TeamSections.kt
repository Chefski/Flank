package com.chefski.flank.profile

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.chefski.flank.R
import com.chefski.flank.data.model.TeamProfileSection
import com.chefski.flank.data.store.RefreshFailure
import com.chefski.flank.data.store.TeamSectionState
import com.chefski.flank.design.FailureState
import com.chefski.flank.design.Notice
import com.chefski.flank.design.gutter

// The sections of a team's page that load the first time they are opened.

/** Says that what is below is from before the last pull. */
internal fun LazyListScope.refreshNotice(section: TeamProfileSection, failure: RefreshFailure?, modifier: Modifier) {
    if (failure == null) return
    part("${section.name} notice", modifier.gutter().padding(top = SectionTop)) {
        Notice(
            if (failure.isOffline) "Offline — couldn’t refresh" else "Couldn’t refresh",
            icon = if (failure.isOffline) R.drawable.ic_offline else R.drawable.ic_cloud_alert,
            detail = failure.message,
        )
    }
}

/** What a section shows of its state: a placeholder, why it failed, or its [content]. */
internal fun <Value> LazyListScope.loadedSection(
    name: String,
    state: TeamSectionState<Value>,
    failureTitle: String,
    modifier: Modifier,
    onRetry: () -> Unit,
    skeleton: @Composable () -> Unit,
    content: LazyListScope.(Value) -> Unit,
) {
    when (state) {
        TeamSectionState.Idle, TeamSectionState.Loading -> part("$name loading", modifier.gutter(), holdsPage = true, content = skeleton)
        is TeamSectionState.Failed -> part("$name failure", modifier.gutter(), holdsPage = true) {
            FailureState(failureTitle, state.message, state.retryable, onRetry = onRetry)
        }
        is TeamSectionState.Loaded -> content(state.value)
    }
}
