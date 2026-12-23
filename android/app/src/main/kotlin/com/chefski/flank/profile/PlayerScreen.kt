package com.chefski.flank.profile

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.chefski.flank.design.DetailScreen
import com.chefski.flank.nav.Page

/** One player. */
@Composable
fun PlayerScreen(page: Page.Player) = DetailScreen(page.name) { item { Text(page.name) } }
