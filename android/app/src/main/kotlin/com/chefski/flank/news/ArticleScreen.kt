package com.chefski.flank.news

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.chefski.flank.design.DetailScreen
import com.chefski.flank.nav.Page

/** One story. */
@Composable
fun ArticleScreen(page: Page.Article) = DetailScreen(null) { item { Text(page.id) } }
