package com.chefski.flank.design

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Stands in for a part of a page that is all results while spoiler-free mode hides them, with
 * the button that shows it.
 */
@Composable
fun HiddenResults(title: String, message: String, actionTitle: String, modifier: Modifier = Modifier, onShow: () -> Unit) {
    EmptyState(Illustration.ClosedEye, title, modifier.gutter(), message = message, actionTitle = actionTitle, onAction = onShow)
}
