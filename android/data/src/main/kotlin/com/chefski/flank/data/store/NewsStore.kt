package com.chefski.flank.data.store

import com.chefski.flank.data.api.VlrApiClient
import com.chefski.flank.data.api.canRetry
import com.chefski.flank.data.api.userMessage
import com.chefski.flank.data.facts.NativeArticleSection
import com.chefski.flank.data.model.V3NewsArticle
import com.chefski.flank.data.model.V3NewsSummary
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

data class NewsState(
    val articles: List<V3NewsSummary> = emptyList(),
    val loadState: ListLoadState = ListLoadState.Idle,
    /** Older pages. The API rejects pages above 500. */
    val paging: ListPaging = ListPaging(maximumPage = 500),
)

/** The news list. The first page is kept offline. */
class NewsStore(
    private val client: VlrApiClient,
    private val cache: ListCache,
) {
    private val _state = MutableStateFlow(NewsState())
    val state: StateFlow<NewsState> = _state.asStateFlow()

    private val cacheKey = "v3.news.page.1"
    private val saved = Once()

    /** Shows the offline copy until something newer arrives. */
    suspend fun loadSaved() = saved.run {
        val articles = cache.load<List<V3NewsSummary>>(cacheKey)?.distinctBy { it.id } ?: return@run
        _state.update { it.copy(articles = articles, loadState = ListLoadState.of(articles)) }
    }

    /**
     * @param keepingOlderPages Add new articles on top of the pages already loaded instead of
     *   going back to page 1.
     */
    suspend fun fetch(keepingOlderPages: Boolean = false) {
        loadSaved()
        val refresh = _state.change { state ->
            val start = state.paging.beginRefresh()
            val loadState = if (state.articles.isEmpty()) ListLoadState.Loading else state.loadState
            state.copy(loadState = loadState, paging = start.paging) to start.refresh
        }
        attempt(onCancel = { _state.update { it.copy(paging = it.paging.endRefresh()) } }) { client.fetchNews() }
            .onSuccess { page ->
                val isApplied = _state.change { state ->
                    val ended = state.copy(paging = state.paging.endRefresh())
                    val first = ended.paging.applyFirstPage(
                        page.articles, refresh, state.articles, keepingOlderPages, page.meta.hasNext,
                    ) ?: return@change ended to false
                    ended.copy(
                        articles = first.items,
                        loadState = ListLoadState.of(first.items),
                        paging = first.paging,
                    ) to true
                }
                if (isApplied) cache.save(page.articles, cacheKey)
            }
            .onFailure { error ->
                _state.update { state ->
                    state.copy(
                        loadState = if (state.paging.isLatestRefresh(refresh)) {
                            ListLoadState.afterFailure(error, hasContent = state.articles.isNotEmpty())
                        } else {
                            state.loadState
                        },
                        paging = state.paging.endRefresh(),
                    )
                }
            }
    }

    /**
     * Loads the next page of older articles onto the end of the list.
     *
     * @param automatic The user scrolled near the end rather than tapping.
     */
    suspend fun loadMore(automatic: Boolean = false) {
        var next = beginPage(automatic)
        while (next != null) {
            val request = next
            attempt(onCancel = { failPage(null, request) }) { client.fetchNews(request.page) }
                .onFailure {
                    failPage(it, request)
                    return
                }
                .onSuccess { page ->
                    val addsSomething = _state.change { state ->
                        if (!state.paging.isCurrent(request)) return@change state to true
                        val loaded =
                            state.paging.finishPage(page.articles, request, state.articles, page.meta.hasNext)
                        state.copy(articles = state.articles + loaded.newItems, paging = loaded.paging) to
                            loaded.newItems.isNotEmpty()
                    }
                    // A page of articles already listed adds nothing to scroll to: go on.
                    if (addsSomething) return
                }
            next = beginPage(automatic = true)
        }
    }

    private fun beginPage(automatic: Boolean): ListPaging.Request? = _state.change { state ->
        val start = state.paging.beginPage(automatic) ?: return@change state to null
        state.copy(paging = start.paging) to start.request
    }

    private fun failPage(error: Throwable?, request: ListPaging.Request) =
        _state.update { it.copy(paging = it.paging.failPage(error, request)) }
}

sealed interface NewsArticleState {
    data object Loading : NewsArticleState

    /** @property sections What to show of the article; empty when it has no text. */
    data class Loaded(
        val article: V3NewsArticle,
        val sections: List<NativeArticleSection>,
    ) : NewsArticleState

    data class Failed(val message: String, val retryable: Boolean) : NewsArticleState
}

/** One story. */
class NewsArticleStore(
    val articleId: Int,
    private val client: VlrApiClient,
    private val parsingDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val _state = MutableStateFlow<NewsArticleState>(NewsArticleState.Loading)
    val state: StateFlow<NewsArticleState> = _state.asStateFlow()

    /** Loads the article once; after a failure this tries again. */
    suspend fun load() {
        if (state.value is NewsArticleState.Loaded) return
        _state.value = NewsArticleState.Loading
        attempt {
            val article = client.fetchNewsArticle(articleId)
            val sections = withContext(parsingDispatcher) { NativeArticleSection.of(article.content) }
            NewsArticleState.Loaded(article, sections)
        }
            .onSuccess { _state.value = it }
            .onFailure { _state.value = NewsArticleState.Failed(it.userMessage, it.canRetry) }
    }
}
