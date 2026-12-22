//
//  NewsViewModel.swift
//  Flank
//

import Foundation

struct V3PageMeta: Codable, Hashable, Sendable {
    let source: String?
    let page: Int
    let totalPages: Int?
    let hasPrevious: Bool?
    let hasNext: Bool?

    enum CodingKeys: String, CodingKey {
        case source, page
        case totalPages = "total_pages"
        case hasPrevious = "has_previous"
        case hasNext = "has_next"
    }
}

struct V3NewsSummary: Codable, Hashable, Identifiable, Sendable {
    let id: Int
    let slug: String
    let title: String
    let description: String?
    let publishedDate: String?
    let authorHandle: String?
    let regionCode: String?
    let url: String

    enum CodingKeys: String, CodingKey {
        case id, slug, title, description, url
        case publishedDate = "published_date"
        case authorHandle = "author_handle"
        case regionCode = "region_code"
    }

    var formattedPublishedDate: String? {
        guard let publishedDate else { return nil }
        guard let date = publishedDay() else { return publishedDate }
        return date.formatted(date: .abbreviated, time: .omitted)
    }

    /// The publish date (a bare `YYYY-MM-DD`) as the start of that day.
    ///
    /// Always Gregorian: `calendar` (the user's) only supplies the time zone.
    func publishedDay(in userCalendar: Calendar = .current) -> Date? {
        guard let publishedDate else { return nil }
        let parts = publishedDate.split(separator: "-").compactMap { Int($0) }
        guard parts.count == 3 else { return nil }
        let calendar = Calendar.apiGregorian(timeZone: userCalendar.timeZone)
        return calendar.date(from: DateComponents(year: parts[0], month: parts[1], day: parts[2]))
    }

    /// The article's region as a flag, or `nil` for international and unknown regions,
    /// which VLR.GG marks "un" (or leaves out).
    var regionFlag: String? {
        guard let code = regionCode?.lowercased(), code != "un" else { return nil }
        return countryFlag(code)
    }

    /// The region's display name, e.g. "Japan", or `nil` alongside `regionFlag`.
    var regionName: String? {
        guard regionFlag != nil, let code = regionCode else { return nil }
        if code.lowercased() == "eu" { return String(localized: "Europe") }
        return Locale.current.localizedString(forRegionCode: code.uppercased())
    }
}

/// News articles that share a publish day, for the sectioned news list.
struct NewsDaySection: Identifiable, Equatable {
    /// Start of the day, or `nil` for articles without a usable date.
    let day: Date?
    let articles: [V3NewsSummary]

    var id: String { day.map { String($0.timeIntervalSince1970) } ?? "undated" }

    /// "Today", "Yesterday", the weekday within the past week, otherwise the date.
    func title(now: Date = .now, calendar: Calendar = .current) -> String {
        guard let day else { return String(localized: "Earlier") }
        // Compares days rather than counting them: where clocks change at midnight, a day
        // can start at 01:00 and would count as less than one day before the next.
        let daysAgo = (0...6).first { offset in
            calendar.date(byAdding: .day, value: -offset, to: now).map { calendar.isDate(day, inSameDayAs: $0) } ?? false
        }
        if daysAgo == 0 { return String(localized: "Today") }
        if daysAgo == 1 { return String(localized: "Yesterday") }
        let style = Date.FormatStyle(calendar: calendar, timeZone: calendar.timeZone)
        if daysAgo != nil {
            return day.formatted(style.weekday(.wide))
        }
        let sameYear = calendar.isDate(day, equalTo: now, toGranularity: .year)
        return sameYear
            ? day.formatted(style.weekday(.wide).day().month(.wide))
            : day.formatted(Date.FormatStyle(date: .long, time: .omitted, calendar: calendar, timeZone: calendar.timeZone))
    }

    /// Groups `articles` by publish day: one section per day, in the order the feed
    /// first reaches each day, keeping the feed's order inside a section. An article
    /// out of order (pinned or updated) joins its day's section rather than starting a
    /// second one, so section ids stay unique.
    static func group(_ articles: [V3NewsSummary], calendar: Calendar = .current) -> [NewsDaySection] {
        var days: [Date?] = []
        var articlesByDay: [Date?: [V3NewsSummary]] = [:]
        for article in articles {
            let day = article.publishedDay(in: calendar)
            if articlesByDay[day] == nil {
                days.append(day)
            }
            articlesByDay[day, default: []].append(article)
        }
        return days.map { NewsDaySection(day: $0, articles: articlesByDay[$0] ?? []) }
    }
}

struct V3NewsAuthor: Codable, Hashable, Sendable {
    let name: String
    let handle: String?
    let url: String?
    let avatarURL: String?

    enum CodingKeys: String, CodingKey {
        case name, handle, url
        case avatarURL = "avatar_url"
    }
}

struct V3ContentLink: Codable, Hashable, Identifiable, Sendable {
    let text: String?
    let url: String

    var id: String { "\(url)|\(text ?? "")" }
}

struct V3ContentMedia: Codable, Hashable, Identifiable, Sendable {
    let type: String
    let url: String
    let alt: String?

    var id: String { "\(type)|\(url)" }
}

struct V3ArticleContent: Codable, Hashable, Sendable {
    let html: String
    let text: String
    @DefaultEmpty var links: [V3ContentLink]
    @DefaultEmpty var media: [V3ContentMedia]

    var hasReadableBody: Bool {
        !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }
}

struct V3NewsArticle: Codable, Hashable, Identifiable, Sendable {
    let id: Int
    let slug: String
    let url: String
    let title: String
    let description: String?
    let publishedAt: Date?
    let relativeTime: String?
    let author: V3NewsAuthor
    let event: V3EventRef?
    let content: V3ArticleContent
    let commentsURL: String

    enum CodingKeys: String, CodingKey {
        case id, slug, url, title, description, author, event, content
        case publishedAt = "published_at"
        case relativeTime = "relative_time"
        case commentsURL = "comments_url"
    }
}

@MainActor
final class ShowNews: ObservableObject {
    @Published private(set) var articles: [V3NewsSummary] = []
    @Published private(set) var state: ListLoadState = .idle
    /// Older pages. The API rejects pages above 500.
    @Published private(set) var paging = ListPaging(maximumPage: 500)

    private let client: VLRAPIClient
    private let cache: ListCache
    private let cacheKey = "v3.news.page.1"

    init(client: VLRAPIClient = .init(), cache: ListCache = .shared) {
        self.client = client
        self.cache = cache
        loadCache()
    }

    /// - Parameter keepingOlderPages: Add new articles on top of the pages already loaded
    ///   instead of going back to page 1.
    func fetch(keepingOlderPages: Bool = false) async {
        if articles.isEmpty {
            state = .loading
        }
        let refresh = paging.beginRefresh()
        defer { paging.endRefresh() }

        do {
            let response = try await client.fetchNews(page: 1)
            try Task.checkCancellation()
            guard let updated = paging.applyFirstPage(
                response.articles,
                refresh: refresh,
                to: articles,
                keepingOlderPages: keepingOlderPages,
                hasNext: response.meta.hasNext
            ) else { return }
            articles = updated
            state = updated.isEmpty ? .empty : .loaded
            // Only the first page is kept offline.
            cache.save(response.articles, forKey: cacheKey)
        } catch is CancellationError {
            return
        } catch {
            guard !Task.isCancelled, paging.isLatestRefresh(refresh) else { return }
            state = .afterFailure(error, hasContent: !articles.isEmpty, surface: "news")
        }
    }

    /// Loads the next page of older articles onto the end of the list.
    ///
    /// - Parameter automatic: The user scrolled near the end rather than tapping.
    func loadMore(automatic: Bool = false) async {
        var next = paging.beginPage(automatic: automatic)
        while let request = next {
            do {
                let response = try await client.fetchNews(page: request.page)
                guard paging.isCurrent(request) else { return }
                let older = paging.finishPage(
                    response.articles,
                    for: request,
                    after: articles,
                    hasNext: response.meta.hasNext
                )
                articles += older
                // A page of articles already listed adds nothing to scroll to: go on.
                guard older.isEmpty else { return }
                next = paging.beginPage(automatic: true)
            } catch {
                paging.failPage(error, for: request)
                return
            }
        }
    }

    private func loadCache() {
        guard let cached = cache.load([V3NewsSummary].self, forKey: cacheKey) else { return }
        articles = cached
        state = cached.isEmpty ? .empty : .loaded
    }
}

enum NewsArticleLoadState {
    case loading
    case loaded(V3NewsArticle)
    case failed(message: String, retryable: Bool)
}
