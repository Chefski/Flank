package com.chefski.flank.data.store

import com.chefski.flank.data.api.userMessage
import com.chefski.flank.data.model.Identifiable

/**
 * Paging for a list that loads older pages as the user scrolls (results, news).
 *
 * The list's store does the fetching; this decides which page is next, drops answers that
 * belong to a list that has since been refreshed, and filters out items that moved to a later
 * page because newer ones were added on top. Every step returns the paging that follows.
 */
@ConsistentCopyVisibility
data class ListPaging private constructor(
    /** The last page the API accepts. */
    val maximumPage: Int,
    val isLoadingMore: Boolean,
    /**
     * False until a first page has loaded this session: the offline copy can be days old, and
     * today's page 2 doesn't continue it.
     */
    val canLoadMore: Boolean,
    val error: String?,
    private val nextPage: Int,
    private val repeatedPages: Int,
    /** Bumped by each refresh, so an older page can't append to the list it replaced. */
    private val generation: Int,
    private val lastAppliedRefresh: Int,
    private val refreshesInFlight: Int,
) {
    constructor(maximumPage: Int) : this(
        maximumPage = maximumPage,
        isLoadingMore = false,
        canLoadMore = false,
        error = null,
        nextPage = 2,
        repeatedPages = 0,
        generation = 0,
        lastAppliedRefresh = 0,
        refreshesInFlight = 0,
    )

    /** One page to fetch, tied to the list it extends. */
    class Request internal constructor(val page: Int, internal val generation: Int)

    class RefreshStart(val paging: ListPaging, val refresh: Int)
    class FirstPage<Item>(val paging: ListPaging, val items: List<Item>)
    class PageStart(val paging: ListPaging, val request: Request)
    class LoadedPage<Item>(val paging: ListPaging, val newItems: List<Item>)

    val isRefreshing: Boolean get() = refreshesInFlight > 0

    /** Starts a first-page fetch. Balance it with [endRefresh]. */
    fun beginRefresh(): RefreshStart {
        val refresh = generation + 1
        return RefreshStart(
            copy(
                generation = refresh,
                refreshesInFlight = refreshesInFlight + 1,
                // An older page still in flight belongs to the old list and will be dropped.
                isLoadingMore = false,
            ),
            refresh,
        )
    }

    fun endRefresh(): ListPaging = copy(refreshesInFlight = refreshesInFlight - 1)

    fun isLatestRefresh(refresh: Int): Boolean = refresh == generation

    /**
     * The list after a first page arrived, or null when a newer refresh already landed.
     *
     * @param keepingOlderPages Put new items on top of the loaded pages instead of going back
     *   to page 1, so returning to a list doesn't lose the user's place.
     * @param hasNext Whether the API says more pages follow; null when it doesn't say.
     */
    fun <Item : Identifiable> applyFirstPage(
        response: List<Item>,
        refresh: Int,
        items: List<Item>,
        keepingOlderPages: Boolean,
        hasNext: Boolean? = null,
    ): FirstPage<Item>? {
        if (refresh <= lastAppliedRefresh) return null
        val applied = copy(lastAppliedRefresh = refresh, error = null)

        val firstPage = response.distinctBy { it.id }
        if (keepingOlderPages && nextPage > 2) {
            val newest = firstPage.mapTo(HashSet()) { it.id }
            // Without any overlap there are unloaded items between the two, so start over.
            if (items.any { it.id in newest }) {
                return FirstPage(applied, firstPage + items.filter { it.id !in newest })
            }
        }
        return FirstPage(
            applied.copy(
                nextPage = 2,
                repeatedPages = 0,
                canLoadMore = firstPage.isNotEmpty() && hasNext != false && 2 <= maximumPage,
            ),
            firstPage,
        )
    }

    /**
     * The next page to fetch, or null when there is none or a load is already running.
     *
     * @param automatic The user scrolled rather than tapped. After a failure, or several pages
     *   with nothing new, only a tap goes on, so scrolling around can't hammer the API.
     */
    fun beginPage(automatic: Boolean): PageStart? {
        if (!canLoadMore || isLoadingMore || isRefreshing) return null
        if (automatic && (error != null || repeatedPages >= REPEATED_PAGE_LIMIT)) return null
        return PageStart(
            copy(isLoadingMore = true, error = null, repeatedPages = if (automatic) repeatedPages else 0),
            Request(nextPage, generation),
        )
    }

    /** Whether the list [request] was made for is still the one on screen. */
    fun isCurrent(request: Request): Boolean = request.generation == generation

    /** Records a loaded page and says which items in it aren't listed yet. */
    fun <Item : Identifiable> finishPage(
        response: List<Item>,
        request: Request,
        items: List<Item>,
        hasNext: Boolean? = null,
    ): LoadedPage<Item> {
        if (!isCurrent(request)) return LoadedPage(this, emptyList())
        val known = items.mapTo(HashSet()) { it.id }
        val newItems = response.distinctBy { it.id }.filter { it.id !in known }
        val next = request.page + 1
        return LoadedPage(
            copy(
                isLoadingMore = false,
                nextPage = next,
                repeatedPages = if (newItems.isEmpty()) repeatedPages + 1 else 0,
                canLoadMore = response.isNotEmpty() && hasNext != false && next <= maximumPage,
            ),
            newItems,
        )
    }

    /** @param failure Null when the load was cancelled, which is nobody's fault. */
    fun failPage(failure: Throwable?, request: Request): ListPaging =
        if (isCurrent(request)) copy(isLoadingMore = false, error = failure?.userMessage) else this

    private companion object {
        /**
         * How many pages in a row may hold nothing new before loading waits for a tap. Items
         * added since the pages loaded push known ones down, possibly by several pages, so
         * repeated pages aren't the end of the list.
         */
        const val REPEATED_PAGE_LIMIT = 3
    }
}

/** Whether [item] is close enough to the end that the next page should start loading. */
fun <Item : Identifiable> List<Item>.isNearEnd(item: Item, count: Int = 8): Boolean =
    subList((size - count).coerceAtLeast(0), size).any { it.id == item.id }
