//
//  NewsView.swift
//  Flank
//
//  Created by Patryk Radziszewski on 22/04/2024.
//

import Foundation
import SwiftUI

/// The News tab: the latest story big, then headlines by day.
struct NewsView: View {
    @StateObject private var news = ShowNews()

    var body: some View {
        TabNavigation(.news) {
            ScreenScaffold("News") {
                LazyVStack(alignment: .leading, spacing: 0) {
                    content
                }
                .padding(.horizontal, Space.gutter)
            }
            .entranceScope()
            .refreshable {
                await news.fetch()
            }
        }
        .task {
            // Runs again on the way back from an article, so keep the pages loaded.
            await news.fetch(keepingOlderPages: true)
        }
    }

    @ViewBuilder
    private var content: some View {
        switch news.state {
        case .idle, .loading:
            NewsSkeleton()

        case .failed(let message, let retryable):
            FailureState(title: "News unavailable", message: message, retryable: retryable) {
                Task { await news.fetch() }
            }

        case .empty:
            EmptyState(.newspaper, title: "No news yet", message: "New stories from VLR.GG will show up here.")

        case .loaded, .showingSaved:
            if case .showingSaved(let message, let isOffline) = news.state {
                savedNotice(message: message, isOffline: isOffline)
            }
            if let lead = news.articles.first {
                NewsLeadStory(news: lead)
                    .padding(.top, 6)
                    .appearIn(index: 0)
                    .onAppear { loadMoreIfNeeded(at: lead) }
            }
            stories
            PagingFooter(paging: news.paging, title: "Load older news") { automatic in
                Task { await news.loadMore(automatic: automatic) }
            }
        }
    }

    private var stories: some View {
        let articles = news.articles.dropFirst()
        let entranceOrder = Dictionary(
            articles.prefix(7).enumerated().map { ($1.id, $0 + 1) },
            uniquingKeysWith: { first, _ in first }
        )
        return ForEach(NewsDaySection.group(Array(articles))) { section in
            SectionTitle(section.title())
                .padding(.top, 28)
                .padding(.bottom, 4)
                .appearIn(index: section.articles.first.flatMap { entranceOrder[$0.id] } ?? .max)

            ForEach(section.articles) { article in
                NewsTab(news: article)
                    .appearIn(index: entranceOrder[article.id] ?? .max)
                    .onAppear { loadMoreIfNeeded(at: article) }
            }
        }
    }

    private func loadMoreIfNeeded(at article: V3NewsSummary) {
        if news.articles.isNearEnd(article) {
            Task { await news.loadMore(automatic: true) }
        }
    }

    private func savedNotice(message: String, isOffline: Bool) -> some View {
        HStack(spacing: 12) {
            SavedDataNotice(
                offlineText: "Offline — showing saved news",
                failedText: "Couldn’t refresh — showing saved news",
                message: message,
                isOffline: isOffline
            )
            Button("Retry") {
                Task { await news.fetch() }
            }
            .buttonStyle(.pillSmallQuiet)
        }
        .padding(.vertical, 4)
    }
}

enum NativeArticleSectionKind: Equatable {
    case paragraph
    case heading
    /// `marker` is the bullet or number, or nil when this continues the item above.
    /// `depth` is 1 for a top-level list.
    case listItem(marker: String?, depth: Int)
}

/// One run of article HTML that is shown as its own section.
struct NativeArticleBlock: Equatable {
    static let bullet = "•"

    let kind: NativeArticleSectionKind
    let html: String

    private struct OpenList {
        let isOrdered: Bool
        var nextNumber: Int
    }

    private struct OpenTag {
        let name: String
        let isHidden: Bool
        /// A list item's bullet or number, until its first text takes it.
        var marker: String?

        var isList: Bool { name == "ul" || name == "ol" }
    }

    /// Splits an article into blocks, in order.
    ///
    /// Text belongs to the innermost block tag around it and is cut wherever a block tag
    /// starts or ends, so nested tags (a paragraph in a quote, a list in a list item)
    /// never repeat it. Text outside every block tag is a paragraph, and hidden blocks
    /// are skipped.
    static func blocks(in html: String) -> [NativeArticleBlock] {
        guard let expression = try? NSRegularExpression(
            pattern: #"<(/?)(p|h[1-6]|blockquote|div|ul|ol|li)\b([^>]*)>"#,
            options: .caseInsensitive
        ) else { return [] }
        let source = html as NSString
        var blocks: [NativeArticleBlock] = []
        var openTags: [OpenTag] = []
        var lists: [OpenList] = []
        var position = 0

        func close(through index: Int) {
            lists.removeLast(openTags[index...].count(where: \.isList))
            openTags.removeSubrange(index...)
        }

        func addText(upTo end: Int) {
            guard end > position, openTags.last?.isHidden != true else { return }
            let text = source.substring(with: NSRange(location: position, length: end - position))
            let isBlank = text
                .replacingOccurrences(of: "<[^>]*>|&nbsp;|&#160;", with: "", options: .regularExpression)
                .trimmingCharacters(in: .whitespacesAndNewlines)
                .isEmpty
            guard !isBlank else { return }

            var kind = NativeArticleSectionKind.paragraph
            var wrapper = "p"
            if !lists.isEmpty {
                let item = openTags.lastIndex { $0.name == "li" }
                kind = .listItem(marker: item.flatMap { openTags[$0].marker }, depth: lists.count)
                if let item { openTags[item].marker = nil }
            } else if let tag = openTags.last(where: { $0.name.hasPrefix("h") })?.name {
                kind = .heading
                wrapper = tag
            }
            blocks.append(NativeArticleBlock(kind: kind, html: "<\(wrapper)>\(text)</\(wrapper)>"))
        }

        for match in expression.matches(in: html, range: NSRange(location: 0, length: source.length)) {
            addText(upTo: match.range.location)
            position = NSMaxRange(match.range)

            let tag = source.substring(with: match.range(at: 2)).lowercased()
            let attributes = source.substring(with: match.range(at: 3))
            if match.range(at: 1).length > 0 {
                if let index = openTags.lastIndex(where: { $0.name == tag }) {
                    close(through: index)
                }
                continue
            }

            var marker: String?
            switch tag {
            case "ul", "ol":
                // `Int32`, like browsers: an absurd start falls back to 1.
                let start = attributes.firstMatch(of: /(?i)\bstart\s*=\s*["']?(-?\d+)/).flatMap { Int32($0.1) }
                lists.append(OpenList(isOrdered: tag == "ol", nextNumber: start.map(Int.init) ?? 1))
            case "li":
                // The end tag is optional: a new item closes the one before it.
                if let index = openTags.lastIndex(where: { $0.name == "li" || $0.isList }),
                   !openTags[index].isList {
                    close(through: index)
                }
                if let list = lists.last {
                    marker = list.isOrdered ? "\(list.nextNumber)." : bullet
                    lists[lists.count - 1].nextNumber += 1
                }
            default:
                break
            }
            openTags.append(OpenTag(
                name: tag,
                isHidden: openTags.last?.isHidden == true || hides(attributes),
                marker: marker
            ))
        }
        addText(upTo: source.length)
        return blocks
    }

    /// Whether a tag with these attributes is hidden: VLR.GG's hover cards, `hidden`, or
    /// an inline `display: none`.
    private static func hides(_ attributes: String) -> Bool {
        attributes.range(
            of: #"\sclass="([^"]*\s)?article-ref-card[\s"]|\shidden(=|$)|\sstyle="[^"]*display\s*:\s*none"#,
            options: [.regularExpression, .caseInsensitive]
        ) != nil
    }
}

struct NativeArticleSection: Identifiable {
    let id: Int
    let kind: NativeArticleSectionKind
    let text: AttributedString
}

struct NativeArticleBody: View {
    let sections: [NativeArticleSection]

    var body: some View {
        VStack(alignment: .leading, spacing: 20) {
            ForEach(sections) { section in
                switch section.kind {
                case .paragraph:
                    Text(section.text)
                        .font(.body)
                        .lineSpacing(7)
                        .frame(maxWidth: .infinity, alignment: .leading)
                case .heading:
                    Text(section.text)
                        .font(.title3.bold())
                        .lineSpacing(3)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.top, 12)
                        .accessibilityAddTraits(.isHeader)
                case .listItem(let marker, let depth):
                    HStack(alignment: .firstTextBaseline, spacing: 10) {
                        Text(marker ?? "")
                            .font(.body.monospacedDigit())
                            .foregroundStyle(Color.inkSoft)
                            .frame(minWidth: 14, alignment: .leading)
                            .accessibilityHidden(marker == nil || marker == NativeArticleBlock.bullet)
                        Text(section.text)
                            .font(.body)
                            .lineSpacing(7)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .padding(.leading, CGFloat(depth - 1) * 24)
                    // Items belong together more than paragraphs do.
                    .padding(.top, marker == nil ? 0 : -8)
                }
            }
        }
        .foregroundStyle(Color.ink)
        .textSelection(.enabled)
    }

    static func makeSections(from content: V3ArticleContent) -> [NativeArticleSection] {
        let descriptors = NativeArticleBlock.blocks(in: content.html).enumerated().map { index, block in
            SectionDescriptor(id: index, kind: block.kind, html: block.html)
        }

        if let imported = importMarkedDocument(descriptors) {
            let importedText = imported.string as NSString
            let sections = descriptors.compactMap { descriptor -> NativeArticleSection? in
                let start = importedText.range(of: descriptor.startMarker)
                let end = importedText.range(of: descriptor.endMarker)
                guard start.location != NSNotFound,
                      end.location != NSNotFound else {
                    return nil
                }

                let contentStart = NSMaxRange(start)
                guard end.location >= contentStart else { return nil }
                let range = NSRange(location: contentStart, length: end.location - contentStart)
                let block = imported.attributedSubstring(from: range)
                guard let text = format(block, as: descriptor.kind) else { return nil }
                return NativeArticleSection(id: descriptor.id, kind: descriptor.kind, text: text)
            }
            if !sections.isEmpty {
                return sections
            }
        }

        let fallback = content.text
            .split(whereSeparator: \Character.isNewline)
            .joined(separator: " ")
        guard !fallback.isEmpty else { return [] }
        return [
            NativeArticleSection(
                id: 0,
                kind: .paragraph,
                text: makeLinkedFallback(fallback, links: content.links)
            )
        ]
    }

    private static func importMarkedDocument(
        _ descriptors: [SectionDescriptor]
    ) -> NSAttributedString? {
        guard !descriptors.isEmpty else { return nil }
        let style = """
        <style>
        .article-ref-card, img, iframe, video, source { display: none !important; }
        body { font-family: -apple-system; font-size: 17px; line-height: 1.55; }
        </style>
        """
        let markedBody = descriptors.map { descriptor in
            "<div>\(descriptor.startMarker)</div>\(descriptor.html)<div>\(descriptor.endMarker)</div>"
        }.joined()
        let document = "<html><head>\(style)</head><body>\(markedBody)</body></html>"
        return try? NSAttributedString(
            data: Data(document.utf8),
            options: [
                .documentType: NSAttributedString.DocumentType.html,
                .characterEncoding: String.Encoding.utf8.rawValue
            ],
            documentAttributes: nil
        )
    }

    private static func format(
        _ block: NSAttributedString,
        as kind: NativeArticleSectionKind
    ) -> AttributedString? {
        guard let trimmed = normalizeWhitespace(in: block) else { return nil }
        var attributed = AttributedString(trimmed)
        switch kind {
        case .paragraph, .listItem:
            attributed.font = .body
        case .heading:
            attributed.font = .title3.bold()
        }
        attributed.foregroundColor = .ink
        // The import underlines links itself, spaces included.
        attributed.uiKit.underlineStyle = nil
        let linkRanges = attributed.runs.compactMap { run in
            run.link == nil ? nil : run.range
        }
        for range in linkRanges {
            styleLink(in: &attributed, range)
        }
        return attributed
    }

    /// Ink with a soft underline: articles link every name, and that many coloured words
    /// would be all anyone sees.
    private static func styleLink(in text: inout AttributedString, _ range: Range<AttributedString.Index>) {
        // VLR.GG pads the names in its links, and a line under a space looks like a slip.
        let characters = text.characters[range]
        guard let start = characters.firstIndex(where: { !$0.isWhitespace }),
              let last = characters.lastIndex(where: { !$0.isWhitespace }) else { return }
        let range = start..<text.characters.index(after: last)
        text[range].foregroundColor = .ink
        text[range].swiftUI.underlineStyle = Text.LineStyle(pattern: .solid, color: .inkFaint)
    }

    private struct SectionDescriptor {
        let id: Int
        let kind: NativeArticleSectionKind
        let html: String

        var startMarker: String { "FLANK_SECTION_\(id)_START_7A3F" }
        var endMarker: String { "FLANK_SECTION_\(id)_END_7A3F" }
    }

    private static func normalizeWhitespace(
        in attributed: NSAttributedString
    ) -> NSAttributedString? {
        let normalized = NSMutableAttributedString(attributedString: attributed)
        let whitespace = try? NSRegularExpression(pattern: #"\s+"#)
        let whitespaceMatches = whitespace?.matches(
            in: normalized.string,
            range: NSRange(location: 0, length: normalized.length)
        ) ?? []
        for match in whitespaceMatches.reversed() {
            normalized.replaceCharacters(in: match.range, with: " ")
        }

        let beforePunctuation = try? NSRegularExpression(pattern: #"\s+(?=[,.;:!?])"#)
        let punctuationMatches = beforePunctuation?.matches(
            in: normalized.string,
            range: NSRange(location: 0, length: normalized.length)
        ) ?? []
        for match in punctuationMatches.reversed() {
            normalized.replaceCharacters(in: match.range, with: "")
        }

        let text = normalized.string
        let visibleCharacters = CharacterSet.whitespacesAndNewlines.inverted
        guard let start = text.rangeOfCharacter(from: visibleCharacters),
              let end = text.rangeOfCharacter(from: visibleCharacters, options: .backwards) else {
            return nil
        }
        return normalized.attributedSubstring(from: NSRange(start.lowerBound..<end.upperBound, in: text))
    }

    private static func makeLinkedFallback(
        _ fallback: String,
        links: [V3ContentLink]
    ) -> AttributedString {
        var attributed = AttributedString(fallback)
        for link in links {
            guard let label = link.text?.nilIfBlank,
                  let destination = VLRAPI.pageURL(from: link.url),
                  let range = attributed.range(of: label) else {
                continue
            }
            attributed[range].link = destination
            styleLink(in: &attributed, range)
        }
        return attributed
    }
}

#Preview {
    NewsView()
}
