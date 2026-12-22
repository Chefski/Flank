//
//  SearchView.swift
//  Flank
//

import BetterSafariView
import SwiftUI

/// Global search across VLR.GG teams, players and events, plus matches already
/// loaded by the Matches tab.
///
/// The search field belongs to this tab's navigation stack, not the root `TabView`:
/// there, tabs without a field of their own (News, Events) showed this one too, and
/// closing Search left it open on the tab behind.
struct SearchView: View {
    /// Rows shown per section before "Show all".
    private static let collapsedRowLimit = 5

    @StateObject private var viewModel = SearchViewModel()
    @State private var query = ""
    @Environment(\.colorScheme) private var colorScheme
    @State private var favorites = FavoriteTeamsStore.shared
    @State private var path: [SearchDestination] = []
    @State private var retryToken = 0
    @State private var expandedSections: Set<SearchCategory> = []
    @State private var lastTaskQuery = ""
    /// A series (or other non-event) hit being shown on VLR.GG.
    @State private var safariEntity: SearchEntity?

    private var trimmedQuery: String { SearchQuery.normalized(query) }

    var body: some View {
        NavigationStack(path: $path) {
            content
                .navigationTitle("Search")
                .navigationDestination(for: SearchDestination.self) { destination in
                    destinationView(destination)
                }
                // Rows push values instead of carrying a tap gesture: a gesture on a
                // NavigationLink inside a List swallows the tap, so nothing opened.
                // The query is saved once the push has happened.
                .onChange(of: path.count) { oldCount, newCount in
                    if oldCount == 0, newCount > 0 {
                        recordCurrentQuery()
                    }
                }
                .task(id: "\(trimmedQuery)|\(retryToken)") {
                    // A new query waits out the debounce; a retry of the same query doesn't.
                    let isNewQuery = trimmedQuery != lastTaskQuery
                    lastTaskQuery = trimmedQuery
                    if isNewQuery {
                        expandedSections = []
                    }
                    await viewModel.search(trimmedQuery, debounce: isNewQuery)
                }
                .onAppear {
                    viewModel.reloadLocalMatches()
                    viewModel.reloadSuggestions()
                }
                .safariView(item: $safariEntity) { entity in
                    SafariView(
                        url: entity.url ?? VLRAPI.websiteURL,
                        configuration: SafariView.Configuration(
                            entersReaderIfAvailable: false,
                            barCollapsingEnabled: true
                        )
                    )
                    .preferredBarAccentColor(.clear)
                    .preferredControlAccentColor(.accentColor)
                    .dismissButtonStyle(.done)
                }
        }
        .searchable(text: $query, prompt: "Teams, players, events")
        // Outside `.searchable`: attached inside the stack, it never fired.
        .onSubmit(of: .search) {
            viewModel.recordRecentSearch(query)
        }
        .textInputAutocapitalization(.never)
        .autocorrectionDisabled()
    }

    // MARK: - States

    @ViewBuilder
    private var content: some View {
        if trimmedQuery.isEmpty {
            recentSearchesContent
        } else if trimmedQuery.count < SearchQuery.minimumLength {
            ContentUnavailableView(
                "Keep typing",
                systemImage: "character.cursor.ibeam",
                description: Text("Enter at least \(SearchQuery.minimumLength) characters to search.")
            )
        } else if !viewModel.sections.isEmpty {
            // Earlier results stay up while the next query waits out the debounce.
            resultsList
        } else if viewModel.resultsQuery == trimmedQuery, case .failed(let message, let retryable) = viewModel.state {
            ListFailureView(title: "Search unavailable", message: message, retryable: retryable) {
                retry()
            }
        } else if viewModel.resultsQuery == trimmedQuery, viewModel.state == .empty {
            ContentUnavailableView.search(text: trimmedQuery)
        } else {
            ProgressView("Searching…")
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    /// True while the list on screen doesn't yet answer the current query.
    private var isSearching: Bool {
        viewModel.resultsQuery != trimmedQuery || viewModel.state == .loading
    }

    private var hasSuggestions: Bool {
        !viewModel.recentSearches.isEmpty
            || !favorites.teams.isEmpty
            || !viewModel.suggestedEvents.isEmpty
            || !viewModel.topTeams.isEmpty
    }

    /// The empty query: recent searches, then favourite teams, events happening now
    /// and the top-ranked teams, all from data already on the device.
    @ViewBuilder
    private var recentSearchesContent: some View {
        if !hasSuggestions {
            ContentUnavailableView(
                "Search VLR.GG",
                systemImage: "magnifyingglass",
                description: Text("Find teams, players, events and matches.")
            )
        } else {
            List {
                if !viewModel.recentSearches.isEmpty {
                    Section {
                        ForEach(viewModel.recentSearches, id: \.self) { recent in
                            Button {
                                query = recent
                            } label: {
                                Label(recent, systemImage: "clock.arrow.circlepath")
                                    .foregroundStyle(.primary)
                            }
                            .accessibilityLabel("Search for \(recent)")
                            .swipeActions {
                                Button("Remove", role: .destructive) {
                                    viewModel.removeRecentSearch(recent)
                                }
                            }
                        }
                    } header: {
                        HStack {
                            Text("Recent Searches")
                                .font(.headline)
                            Spacer()
                            Button("Clear") {
                                viewModel.clearRecentSearches()
                            }
                            .font(.subheadline)
                            .foregroundStyle(Color.accentColor)
                            .textCase(nil)
                            .accessibilityLabel("Clear recent searches")
                        }
                    }
                }

                if !favorites.teams.isEmpty {
                    Section(header: Text("Favourite Teams").font(.headline)) {
                        ForEach(favorites.teams) { team in
                            NavigationLink(value: SearchDestination.team(id: team.id, name: team.name, logo: team.logo)) {
                                SuggestionRow(
                                    title: team.name,
                                    image: VLRAPI.imageURL(from: team.logo),
                                    placeholderSymbol: "star.fill"
                                )
                            }
                            .accessibilityHint("Opens team profile")
                        }
                    }
                }

                if !viewModel.suggestedEvents.isEmpty {
                    Section(header: Text("Happening Now").font(.headline)) {
                        ForEach(viewModel.suggestedEvents) { event in
                            NavigationLink(
                                value: SearchDestination.event(
                                    id: event.id,
                                    name: event.name,
                                    logo: event.image.preferred(for: .light)
                                )
                            ) {
                                SuggestionRow(
                                    title: EventNameFormatter.cardName(event.name),
                                    subtitle: event.detail,
                                    image: VLRAPI.imageURL(from: event.image.preferred(for: colorScheme)),
                                    placeholderSymbol: "trophy.fill",
                                    isLive: event.isLive
                                )
                            }
                            .accessibilityHint("Opens event details")
                        }
                    }
                }

                if !viewModel.topTeams.isEmpty {
                    Section {
                        ForEach(viewModel.topTeams, id: \.self) { team in
                            NavigationLink(value: SearchDestination.rankedTeam(team)) {
                                SuggestionRow(
                                    title: team.team,
                                    subtitle: team.record,
                                    image: VLRAPI.imageURL(from: VLRAPI.preferredLogo(
                                        fallback: team.logo,
                                        light: team.logo_light,
                                        dark: team.logo_dark,
                                        for: colorScheme
                                    )),
                                    placeholderSymbol: "person.2.fill",
                                    rank: team.rank
                                )
                            }
                            .accessibilityHint("Opens team profile")
                        }
                    } header: {
                        Text("Top Ranked · \(Self.regionName(viewModel.topTeamsRegion))")
                            .font(.headline)
                    }
                }
            }
        }
    }

    /// Names for the Rankings region codes (see `RankingsView`).
    private static func regionName(_ code: String) -> String {
        switch code {
        case "na": String(localized: "North America")
        case "eu": String(localized: "Europe")
        case "br": String(localized: "Brazil")
        case "ap": String(localized: "Asia-Pacific")
        case "la-s": String(localized: "LA South")
        case "la-n": String(localized: "LA North")
        case "kr": String(localized: "Korea")
        case "cn": String(localized: "China")
        case "gc": String(localized: "Game Changers")
        case "mn": String(localized: "MENA")
        default: code.uppercased()
        }
    }

    @ViewBuilder
    private func destinationView(_ destination: SearchDestination) -> some View {
        switch destination {
        case .team(let id, let name, let logo):
            TeamProfileView(teamID: id, name: name, logo: logo)
        case .player(let id, let name):
            PlayerProfileView(playerID: id, name: name)
        case .event(let id, let name, let logo):
            EventDetailView(eventID: id, name: name, logo: logo)
        case .match(let match):
            MatchDetailView(match: match)
        case .rankedTeam(let team):
            RankedTeamProfileView(team: team)
        }
    }

    private var resultsList: some View {
        List {
            if isSearching {
                HStack(spacing: 10) {
                    ProgressView()
                    Text("Searching VLR.GG…")
                        .foregroundStyle(.secondary)
                }
                .accessibilityElement(children: .combine)
            } else if case .failed(let message, let retryable) = viewModel.state {
                Section {
                    VStack(alignment: .leading, spacing: 8) {
                        Label("Couldn’t search VLR.GG", systemImage: "wifi.exclamationmark")
                            .font(.subheadline.weight(.semibold))
                        Text(message)
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                        if retryable {
                            Button("Try Again") { retry() }
                                .buttonStyle(.bordered)
                        }
                    }
                    .padding(.vertical, 4)
                }
            }

            ForEach(viewModel.sections) { section in
                Section {
                    rows(for: section)
                    if section.count > Self.collapsedRowLimit {
                        let isExpanded = expandedSections.contains(section.category)
                        Button {
                            withAnimation {
                                if isExpanded {
                                    expandedSections.remove(section.category)
                                } else {
                                    expandedSections.insert(section.category)
                                }
                            }
                        } label: {
                            HStack(spacing: 4) {
                                Text(isExpanded ? "Show fewer" : "Show all \(section.count)")
                                Image(systemName: isExpanded ? "chevron.up" : "chevron.down")
                                    .font(.caption.weight(.semibold))
                                    .accessibilityHidden(true)
                            }
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(Color.accentColor)
                        }
                        .accessibilityLabel(
                            isExpanded
                                ? "Show fewer \(section.category.title.lowercased())"
                                : "Show all \(section.count) \(section.category.title.lowercased())"
                        )
                    }
                } header: {
                    Text(section.category.title)
                        .font(.headline)
                } footer: {
                    if section.category == .matches {
                        Text("From matches loaded in the Matches tab.")
                            .font(.footnote)
                    }
                }
            }
        }
        .scrollDismissesKeyboard(.immediately)
    }

    @ViewBuilder
    private func rows(for section: SearchSection) -> some View {
        let limit = expandedSections.contains(section.category) ? Int.max : Self.collapsedRowLimit
        switch section.rows {
        case .entities(let entities):
            ForEach(entities.prefix(limit)) { entity in
                entityRow(entity)
            }
        case .matches(let matches):
            ForEach(matches.prefix(limit)) { match in
                NavigationLink(value: SearchDestination.match(match)) {
                    SearchMatchRow(match: match)
                }
                .accessibilityHint("Opens match details")
            }
        }
    }

    @ViewBuilder
    private func entityRow(_ entity: SearchEntity) -> some View {
        switch entity.category {
        case .teams, .players, .events where entity.opensEventDetail:
            if let destination = SearchDestination(entity) {
                NavigationLink(value: destination) {
                    SearchEntityRow(entity: entity)
                }
                .accessibilityHint(accessibilityHint(for: entity.category))
            }
        case .events:
            // Series have no page in the app; show them on VLR.GG.
            Button {
                recordCurrentQuery()
                safariEntity = entity
            } label: {
                SearchEntityRow(entity: entity, opensExternally: true)
            }
            .foregroundStyle(.primary)
            .accessibilityHint("Opens the series on VLR.GG")
        case .matches:
            EmptyView()
        }
    }

    private func accessibilityHint(for category: SearchCategory) -> String {
        switch category {
        case .teams: String(localized: "Opens team profile")
        case .players: String(localized: "Opens player profile")
        case .events: String(localized: "Opens event details")
        case .matches: String(localized: "Opens match details")
        }
    }

    private func recordCurrentQuery() {
        viewModel.recordRecentSearch(trimmedQuery)
    }

    private func retry() {
        retryToken += 1
    }
}

// MARK: - Rows

private struct SearchEntityRow: View {
    let entity: SearchEntity
    /// Shows an external-link mark in place of a disclosure chevron.
    var opensExternally = false

    var body: some View {
        HStack(spacing: 12) {
            SearchThumbnail(
                url: VLRAPI.imageURL(from: entity.image),
                placeholderSymbol: placeholderSymbol,
                isCircular: entity.category == .players
            )

            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 6) {
                    Text(entity.name)
                        .font(.body.weight(.semibold))
                        .lineLimit(1)
                    if entity.isInactive {
                        Text("Inactive")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(.quaternary, in: Capsule())
                    }
                }
                if let subtitle = entity.subtitle {
                    Text(subtitle)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }

            Spacer(minLength: 0)

            if opensExternally {
                Image(systemName: "arrow.up.right.square")
                    .font(.body.weight(.semibold))
                    .foregroundStyle(.tertiary)
                    .accessibilityHidden(true)
            }
        }
        .contentShape(.rect)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityText)
    }

    private var placeholderSymbol: String {
        switch entity.category {
        case .teams: "person.2.fill"
        case .players: "person.fill"
        case .events, .matches: "trophy.fill"
        }
    }

    private var accessibilityText: String {
        let kind = entity.eventKind == .series ? String(localized: "Series") : nil
        return [entity.name, kind, entity.isInactive ? "Inactive" : nil, entity.subtitle]
            .compactMap { $0 }
            .joined(separator: ", ")
    }
}

/// A favourite team, event or ranked team offered before anything is typed.
private struct SuggestionRow: View {
    let title: String
    var subtitle: String?
    let image: URL?
    let placeholderSymbol: String
    var isLive = false
    var rank: String?

    var body: some View {
        HStack(spacing: 12) {
            if let rank {
                Text(rank)
                    .font(.subheadline.weight(.bold).monospacedDigit())
                    .foregroundStyle(.secondary)
                    .frame(minWidth: 18, alignment: .leading)
            }

            SearchThumbnail(url: image, placeholderSymbol: placeholderSymbol, isCircular: false)

            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.body.weight(.semibold))
                    .lineLimit(1)
                if let subtitle, !subtitle.isEmpty {
                    Text(subtitle)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }

            Spacer(minLength: 0)

            if isLive {
                Text("LIVE")
                    .font(.caption2.weight(.heavy))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 6)
                    .padding(.vertical, 2)
                    .background(.red, in: Capsule())
            }
        }
        .contentShape(.rect)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityText)
    }

    private var accessibilityText: String {
        [
            rank.map { String(localized: "Rank \($0)") },
            title,
            isLive ? String(localized: "Live") : nil,
            subtitle,
        ]
        .compactMap { $0 }
        .joined(separator: ", ")
    }
}

private struct SearchMatchRow: View {
    @Environment(\.colorScheme) private var colorScheme
    let match: V3Match

    private var title: String {
        let names = match.teams.map(\.name)
        return names.isEmpty ? match.event.name : names.joined(separator: " vs ")
    }

    private var subtitle: String {
        var parts = [match.event.name]
        if let series = match.event.series, !series.isEmpty {
            parts.append(series)
        }
        return parts.joined(separator: " · ")
    }

    private var statusText: String? {
        switch match.status {
        case .live:
            return "Live"
        case .completed:
            guard let first = match.firstTeam?.score, let second = match.secondTeam?.score else {
                return "Final"
            }
            return "\(first)–\(second)"
        case .scheduled:
            return match.display.relative ?? match.display.date
        case .unknown:
            return nil
        }
    }

    var body: some View {
        HStack(spacing: 12) {
            SearchThumbnail(
                url: VLRAPI.imageURL(from: match.event.image.preferred(for: colorScheme)),
                placeholderSymbol: "gamecontroller.fill",
                isCircular: false
            )

            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.body.weight(.semibold))
                    .lineLimit(1)
                Text(subtitle)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }

            Spacer(minLength: 0)
            if let statusText {
                Text(statusText)
                    .font(.footnote.weight(.semibold).monospacedDigit())
                    .foregroundStyle(match.status == .live ? .red : .secondary)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel([title, subtitle, statusText].compactMap { $0 }.joined(separator: ", "))
    }
}

private struct SearchThumbnail: View {
    let url: URL?
    let placeholderSymbol: String
    let isCircular: Bool

    var body: some View {
        AsyncImage(url: url) { image in
            if isCircular {
                image
                    .resizable()
                    .aspectRatio(contentMode: .fill)
            } else {
                // Saved logos can be a single theme's variant (a favourite keeps the
                // one it was starred with), so a white mark would vanish on a light row.
                image
                    .resizable()
                    .aspectRatio(contentMode: .fit)
                    .logoContrast(for: url?.absoluteString)
            }
        } placeholder: {
            Image(systemName: placeholderSymbol)
                .foregroundStyle(.secondary)
        }
        .frame(width: 40, height: 40)
        // Player photos sit in a filled circle; team, event and match logos are
        // shown bare, like everywhere else in the app.
        .background(isCircular ? AnyShapeStyle(.quaternary.opacity(0.6)) : AnyShapeStyle(.clear))
        .clipShape(isCircular ? AnyShape(Circle()) : AnyShape(Rectangle()))
        .accessibilityHidden(true)
    }
}

#Preview {
    SearchView()
}
