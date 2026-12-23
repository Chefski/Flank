//
//  NewsArticleView.swift
//  Flank
//

import SwiftUI

/// One story to read in peace. The headline is known from the list, so it is there from
/// the start and only the text below it has to load.
struct NewsArticleView: View {
    let summary: V3NewsSummary

    private let client: VLRAPIClient
    @State private var loadState: NewsArticleLoadState = .loading
    @State private var articleSections: [NativeArticleSection] = []
    @State private var retryToken = 0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    init(summary: V3NewsSummary, client: VLRAPIClient = .init()) {
        self.summary = summary
        self.client = client
    }

    private var article: V3NewsArticle? {
        if case .loaded(let article) = loadState { return article }
        return nil
    }

    private var externalURL: URL? {
        VLRAPI.pageURL(from: article?.url) ?? VLRAPI.pageURL(from: summary.url)
    }

    var body: some View {
        ScrollView {
            // Wide enough for the text to breathe, narrow enough to find the next line.
            VStack(alignment: .leading, spacing: 24) {
                header
                switch loadState {
                case .loading:
                    ArticleSkeleton()
                case .loaded(let article):
                    ArticleContent(article: article, sections: articleSections)
                        .transition(.opacity)
                case .failed(let message, let retryable):
                    FailureState(title: "Article unavailable", message: message, retryable: retryable) {
                        retryToken += 1
                    }
                }
                if !isLoading, let externalURL {
                    Link("Open on VLR.GG", destination: externalURL)
                        .buttonStyle(.pillQuiet)
                        .accessibilityHint("Opens the original article in your browser")
                        .padding(.top, 8)
                }
            }
            .frame(maxWidth: 640, alignment: .leading)
            .frame(maxWidth: .infinity)
            .padding(.horizontal, Space.gutter)
            .padding(.top, 8)
            .padding(.bottom, Space.section)
        }
        .detailScreen(title: article?.title ?? summary.title)
        .toolbar {
            if let externalURL {
                ToolbarItem(placement: .topBarTrailing) {
                    ShareLink(item: externalURL, subject: Text(article?.title ?? summary.title)) {
                        Label("Share article", systemImage: "square.and.arrow.up")
                            .labelStyle(.iconOnly)
                    }
                    .accessibilityHint("Opens the share sheet")
                }
            }
        }
        .task(id: "\(summary.id)-\(retryToken)") {
            await loadArticle()
        }
    }

    private var isLoading: Bool {
        if case .loading = loadState { return true }
        return false
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(article?.title ?? summary.title)
                .font(.title.weight(.bold))
                .foregroundStyle(Color.ink)
                .accessibilityAddTraits(.isHeader)
                .detailHeading()

            if let description = (article?.description ?? summary.description).nilIfBlank {
                Text(description)
                    .font(.body.weight(.medium))
                    .lineSpacing(4)
                    .foregroundStyle(Color.inkSoft)
            }

            if let byline {
                Text(byline)
                    .font(.subheadline)
                    .foregroundStyle(Color.inkSoft)
                    .contentTransition(reduceMotion ? .opacity : .numericText())
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    /// "raezeri · 14 December 2026 at 06:13". The list only knows the day.
    private var byline: String? {
        let author = article.flatMap { $0.author.name == "Unknown" ? nil : $0.author.name.nilIfBlank }
            ?? article?.author.handle.nilIfBlank
            ?? summary.authorHandle
        let date = article?.publishedAt?.formatted(date: .long, time: .shortened)
            ?? article?.relativeTime.nilIfBlank
            ?? summary.publishedDay()?.formatted(date: .long, time: .omitted)
        return [author, date].compactMap(\.nilIfBlank).joined(separator: " · ").nilIfBlank
    }

    @MainActor
    private func loadArticle() async {
        loadState = .loading
        articleSections = []
        do {
            let article = try await client.fetchNewsArticle(id: summary.id)
            try Task.checkCancellation()
            let sections = NativeArticleBody.makeSections(from: article.content)
            try Task.checkCancellation()
            withAnimation(Motion.unless(reduceMotion, Motion.settle)) {
                articleSections = sections
                loadState = .loaded(article)
            }
        } catch is CancellationError {
            return
        } catch {
            guard !Task.isCancelled else { return }
            loadState = .failed(
                message: (error as? LocalizedError)?.errorDescription ?? error.localizedDescription,
                retryable: (error as? VLRAPIError)?.isRetryable ?? true
            )
        }
    }
}

// MARK: - Content

private struct ArticleContent: View {
    let article: V3NewsArticle
    let sections: [NativeArticleSection]

    private var images: [V3ContentMedia] {
        article.content.media.filter {
            $0.type == "image" && VLRAPI.imageURL(from: $0.url) != nil
        }
    }

    private var embeds: [V3ContentMedia] {
        article.content.media.filter {
            $0.type == "embed" && VLRAPI.pageURL(from: $0.url) != nil
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 24) {
            if let hero = images.first {
                ArticleImage(media: hero)
            }

            if article.content.hasReadableBody, !sections.isEmpty {
                NativeArticleBody(sections: sections)
            } else {
                EmptyState(.newspaper, title: "No text to show", message: "Read this story on VLR.GG instead.")
            }

            ForEach(Array(images.dropFirst())) { media in
                ArticleImage(media: media)
            }

            if !embeds.isEmpty {
                ArticleEmbeds(media: embeds)
            }

            if let event = article.event, !event.name.isEmpty {
                ArticleEvent(event: event)
            }
        }
    }
}

/// As wide as the text, in its own proportions.
private struct ArticleImage: View {
    let media: V3ContentMedia

    var body: some View {
        RemoteImage(VLRAPI.imageURL(from: media.url), size: .wide, animation: Motion.settle) { phase in
            switch phase {
            case .success(let image):
                image
                    .resizable()
                    .scaledToFit()
            case .failure:
                placeholder
                    .overlay {
                        Label("Image unavailable", systemImage: "photo")
                            .font(.footnote.weight(.medium))
                            .foregroundStyle(Color.inkSoft)
                    }
            case .empty:
                placeholder
                    .overlay { BouncingDots() }
            }
        }
        .frame(maxWidth: .infinity)
        .clipShape(.rect(cornerRadius: Radius.medium, style: .continuous))
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(media.alt.nilIfBlank ?? String(localized: "Article image"))
        .accessibilityAddTraits(.isImage)
    }

    /// The shape nearly every VLR.GG photo has, so the text rarely moves.
    private var placeholder: some View {
        Color.surface.aspectRatio(860 / 450, contentMode: .fit)
    }
}

/// Clips and posts from the story. They play where they live.
private struct ArticleEmbeds: View {
    let media: [V3ContentMedia]

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            SectionTitle("Media")
                .padding(.bottom, 4)
            ForEach(Array(media.enumerated()), id: \.element.id) { index, item in
                if let destination = VLRAPI.pageURL(from: item.url) {
                    Link(destination: destination) {
                        ListRow(
                            title: item.alt.nilIfBlank ?? Self.title(for: destination),
                            subtitle: media.count > 1 ? String(localized: "\(index + 1) of \(media.count)") : nil
                        ) {
                            Image(systemName: "play.fill")
                                .font(.system(size: 15, weight: .bold))
                                .foregroundStyle(Color.ink)
                                .frame(width: ListRowMetrics.visual, height: ListRowMetrics.visual)
                                .background(Color.surface, in: .circle)
                        }
                    }
                    .buttonStyle(PressableStyle(.row))
                }
            }
        }
    }

    private static func title(for url: URL) -> String {
        let host = url.host()?.lowercased() ?? ""
        if host.hasSuffix("twitch.tv") { return String(localized: "Watch on Twitch") }
        if host.hasSuffix("youtube.com") || host.hasSuffix("youtu.be") { return String(localized: "Watch on YouTube") }
        return String(localized: "Open embedded media")
    }
}

/// The event the story is about.
private struct ArticleEvent: View {
    let event: V3EventRef

    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            SectionTitle("Event")
                .padding(.bottom, 4)
            if let id = event.id {
                NavigationLink {
                    EventDetailView(eventID: id, name: event.name, logo: event.image.preferred(for: colorScheme))
                } label: {
                    row
                }
                .buttonStyle(PressableStyle(.row))
            } else if let url = VLRAPI.pageURL(from: event.url) {
                Link(destination: url) { row }
                    .buttonStyle(PressableStyle(.row))
            } else {
                row
            }
        }
    }

    private var row: some View {
        ListRow(title: event.name) {
            RoundThumb(.event, image: event.image)
        }
    }
}

// MARK: - Loading

private struct ArticleSkeleton: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 24) {
            ForEach(0..<3, id: \.self) { paragraph in
                VStack(alignment: .leading, spacing: 7) {
                    ForEach(0..<4, id: \.self) { line in
                        SkeletonBar(width: line == 3 ? 180 : .infinity)
                    }
                }
                .font(.body)
                .opacity(1 - 0.28 * Double(paragraph))
            }
        }
        .skeletonGroup()
    }
}
