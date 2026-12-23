//
//  SearchResultList.swift
//  Flank
//

import SwiftUI

/// Hits grouped by kind, each group cut short until asked for more.
struct SearchResultList: View {
    /// Rows shown per section before "Show all".
    private static let collapsedRowLimit = 5

    /// Values rather than the view model, so the list keeps its rows while it fades out.
    let sections: [SearchSection]
    let state: ListLoadState
    /// Whether these rows answer an earlier query than the one in the field.
    let isStale: Bool
    @Binding var expandedSections: Set<SearchCategory>
    let openSeries: (SearchEntity) -> Void
    let retry: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(alignment: .leading, spacing: Space.section) {
            if !isStale {
                if state == .loading {
                    // Matches come from the device and are here first; the rest goes above.
                    SkeletonRows(count: 3, showsTrailing: false)
                } else if case .failed(let message, let retryable) = state {
                    VStack(alignment: .leading, spacing: 8) {
                        Notice("Couldn’t search VLR.GG", detail: message)
                        if retryable {
                            Button("Try again", action: retry)
                                .buttonStyle(.pillSmallQuiet)
                        }
                    }
                }
            }

            ForEach(sections) { section in
                self.section(section)
            }
            .opacity(isStale ? 0.4 : 1)
            .animation(Motion.unless(reduceMotion, Motion.settle), value: isStale)
        }
        .padding(.horizontal, Space.gutter)
    }

    private func section(_ section: SearchSection) -> some View {
        let isExpanded = expandedSections.contains(section.category)
        return VStack(alignment: .leading, spacing: 4) {
            SectionTitle(section.category.title)
            rows(for: section, limit: isExpanded ? Int.max : Self.collapsedRowLimit)
            if section.count > Self.collapsedRowLimit {
                Button(isExpanded ? "Show fewer" : "Show all \(section.count)") {
                    withAnimation(Motion.unless(reduceMotion, Motion.resize(isExpanding: !isExpanded))) {
                        if isExpanded {
                            expandedSections.remove(section.category)
                        } else {
                            expandedSections.insert(section.category)
                        }
                    }
                }
                .buttonStyle(.pillSmallQuiet)
                .padding(.top, 4)
                .accessibilityLabel(
                    isExpanded
                        ? "Show fewer \(section.category.title.lowercased())"
                        : "Show all \(section.count) \(section.category.title.lowercased())"
                )
            }
            if section.category == .matches {
                Text("From matches loaded in the Matches tab.")
                    .font(.footnote)
                    .foregroundStyle(Color.inkSoft)
                    .padding(.top, 4)
            }
        }
    }

    @ViewBuilder
    private func rows(for section: SearchSection, limit: Int) -> some View {
        switch section.rows {
        case .entities(let entities):
            ForEach(entities.prefix(limit)) { entity in
                entityRow(entity)
                    .transition(.makingWay(reduceMotion: reduceMotion))
            }
        case .matches(let matches):
            ForEach(matches.prefix(limit)) { match in
                NavigationLink(value: SearchDestination.match(match)) {
                    let facts = MatchFacts(match)
                    MatchRowLabel(facts: facts, note: note(facts))
                }
                .buttonStyle(PressableStyle(.row))
                .marksOpenPage(.match(match.id))
                .accessibilityHint("Opens the match")
                .transition(.makingWay(reduceMotion: reduceMotion))
            }
        }
    }

    /// Hits come from any day, and there are no day headings here to say which.
    private func note(_ facts: MatchFacts) -> String? {
        guard facts.status != .live, let date = facts.startsAt else { return nil }
        let isNear = abs(date.timeIntervalSinceNow) < 48 * 3600
        let day = isNear ? MatchDay.title(for: date) : date.formatted(.dateTime.day().month(.abbreviated))
        return "\(day) · \(facts.eventLine(hidesName: false))"
    }

    @ViewBuilder
    private func entityRow(_ entity: SearchEntity) -> some View {
        if let destination = SearchDestination(entity) {
            NavigationLink(value: destination) {
                SearchEntityRow(entity: entity)
            }
            .buttonStyle(PressableStyle(.row))
            .marksOpenPage(destination.page)
            .accessibilityHint(accessibilityHint(for: entity.category))
        } else if entity.category == .events {
            // Series have no page in the app; show them on VLR.GG.
            Button { openSeries(entity) } label: {
                SearchEntityRow(entity: entity, opensExternally: true)
            }
            .buttonStyle(PressableStyle(.row))
            .accessibilityHint("Opens the series on VLR.GG")
        }
    }

    private func accessibilityHint(for category: SearchCategory) -> String {
        switch category {
        case .teams: String(localized: "Opens the team")
        case .players: String(localized: "Opens the player")
        case .events: String(localized: "Opens the event")
        case .matches: String(localized: "Opens the match")
        }
    }
}

private struct SearchEntityRow: View {
    let entity: SearchEntity
    /// Shows that the row leaves the app.
    var opensExternally = false

    var body: some View {
        ListRow(title: entity.name, subtitle: entity.subtitle) {
            picture
        } trailing: {
            if entity.isInactive {
                Text("Inactive")
                    .font(.subheadline)
                    .foregroundStyle(Color.inkSoft)
            } else if opensExternally {
                Image(systemName: "arrow.up.right")
                    .font(.system(size: 14, weight: .bold))
                    .foregroundStyle(Color.inkSoft)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityText)
    }

    @ViewBuilder
    private var picture: some View {
        switch entity.category {
        case .teams:
            TeamMark(
                image: V3Image(url: entity.image, lightURL: nil, darkURL: nil),
                name: entity.name,
                size: ListRowMetrics.visual
            )
        case .players:
            RoundThumb(.person, url: entity.image, name: entity.name)
        case .events, .matches:
            RoundThumb(.event, url: entity.image)
        }
    }

    private var accessibilityText: String {
        let kind = entity.eventKind == .series ? String(localized: "Series") : nil
        return [entity.name, kind, entity.isInactive ? String(localized: "Inactive") : nil, entity.subtitle]
            .compactMap { $0 }
            .joined(separator: ", ")
    }
}
