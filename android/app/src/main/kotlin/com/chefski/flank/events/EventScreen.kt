package com.chefski.flank.events

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.chefski.flank.design.DetailScreen
import com.chefski.flank.nav.Page

/** One event. */
@Composable
fun EventScreen(page: Page.Event) = DetailScreen(page.name) { item { Text(page.name) } }
