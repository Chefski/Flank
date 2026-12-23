package com.chefski.flank.profile

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.chefski.flank.design.DetailScreen
import com.chefski.flank.nav.Page

/** One team. */
@Composable
fun TeamScreen(page: Page.Team) = DetailScreen(page.name) { item { Text(page.name) } }

/** A ranked team whose id has to be looked up first. */
@Composable
fun RankedTeamScreen(page: Page.RankedTeam) = DetailScreen(page.name) { item { Text(page.name) } }
