//
//  SearchSuggestionList.swift
//  Flank
//

import SwiftUI

/// The empty query: recent searches, then favourite teams, events happening now and the
/// top-ranked teams, all from data already on the device.
struct SearchSuggestionList: View {
    @ObservedObject var viewModel: SearchViewModel
    let search: (String) -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var colorScheme
    @State private var favorites = FavoriteTeamsStore.shared
    @ScaledMetric(relativeTo: .footnote) private var teamWidth: CGFloat = 76

    private var hasSuggestions: Bool {
        !viewModel.recentSearches.isEmpty
            || !favorites.teams.isEmpty
            || !viewModel.suggestedEvents.isEmpty
            || !viewModel.topTeams.isEmpty
    }

    var body: some View {
        if hasSuggestions {
            VStack(alignment: .leading, spacing: Space.section) {
                if !viewModel.recentSearches.isEmpty { recents }
                if !favorites.teams.isEmpty { favouriteTeams }
                if !viewModel.suggestedEvents.isEmpty { events }
                if !viewModel.topTeams.isEmpty { topTeams }
            }
            .animation(Motion.unless(reduceMotion, Motion.move), value: viewModel.recentSearches)
        } else {
            EmptyState(
                .magnifier,
                title: "Search VLR.GG",
                message: "Find teams, players, events and matches."
            )
            .padding(.horizontal, Space.gutter)
        }
    }

    private var recents: some View {
        VStack(alignment: .leading, spacing: 8) {
            SectionTitle("Recent") {
                SectionAction("Clear") { viewModel.clearRecentSearches() }
                    .accessibilityLabel("Clear recent searches")
            }
            WordWrapLayout(spacing: 8) {
                ForEach(viewModel.recentSearches, id: \.self) { recent in
                    RecentSearchChip(text: recent) {
                        search(recent)
                    } remove: {
                        viewModel.removeRecentSearch(recent)
                    }
                    .transition(.clearingOut(scale: 0.8, reduceMotion: reduceMotion))
                }
            }
        }
        .padding(.horizontal, Space.gutter)
        .transition(.makingWay(reduceMotion: reduceMotion))
    }

    private var favouriteTeams: some View {
        VStack(alignment: .leading, spacing: 14) {
            SectionTitle("Your teams")
                .padding(.horizontal, Space.gutter)
            ScrollView(.horizontal) {
                HStack(alignment: .top, spacing: 8) {
                    ForEach(favorites.teams) { team in
                        NavigationLink(value: SearchDestination.team(id: team.id, name: team.name, logo: team.logo)) {
                            TeamToken(name: team.name, logo: team.logo)
                                .frame(width: teamWidth)
                        }
                        .buttonStyle(PressableStyle(.card))
                        .accessibilityHint("Opens the team")
                    }
                }
                // The marks, not their wider labels, line up with the page.
                .padding(.horizontal, max(Space.gutter - (teamWidth - TeamToken.markSize) / 2, 8))
            }
            .scrollIndicators(.hidden)
        }
    }

    private var events: some View {
        VStack(alignment: .leading, spacing: 4) {
            SectionTitle("Happening now")
            ForEach(viewModel.suggestedEvents) { event in
                NavigationLink(
                    value: SearchDestination.event(
                        id: event.id,
                        name: event.name,
                        logo: event.image.preferred(for: colorScheme)
                    )
                ) {
                    ListRow(title: EventNameFormatter.cardName(event.name), subtitle: eventDates(event.detail)) {
                        RoundThumb(.event, image: event.image)
                    } trailing: {
                        if event.isLive { EventLiveLabel() }
                    }
                }
                .buttonStyle(PressableStyle(.row))
                .accessibilityHint("Opens the event")
            }
        }
        .padding(.horizontal, Space.gutter)
    }

    private var topTeams: some View {
        VStack(alignment: .leading, spacing: 4) {
            SectionTitle("Top teams", trailing: Self.regionName(viewModel.topTeamsRegion))
            ForEach(viewModel.topTeams, id: \.self) { team in
                NavigationLink(value: SearchDestination.rankedTeam(team)) {
                    ListRow(title: team.team, subtitle: team.country.nilIfBlank) {
                        TeamMark(
                            image: V3Image(url: team.logo, lightURL: team.logo_light, darkURL: team.logo_dark),
                            name: team.team,
                            size: ListRowMetrics.visual
                        )
                    } trailing: {
                        Text(team.record)
                    }
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel(
                        [String(localized: "Rank \(team.rank)"), team.team, team.record].joined(separator: ", ")
                    )
                }
                .buttonStyle(PressableStyle(.row))
                .accessibilityHint("Opens the team")
            }
        }
        .padding(.horizontal, Space.gutter)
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
}

/// A past search. The word searches again, the cross forgets it.
private struct RecentSearchChip: View {
    let text: String
    let search: () -> Void
    let remove: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            Button(action: search) {
                Text(text)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(Color.ink)
                    .lineLimit(1)
                    .padding(.leading, 16)
                    .padding(.vertical, 9)
                    .frame(minHeight: 44)
            }
            .accessibilityLabel("Search for \(text)")
            .accessibilityAction(named: "Remove", remove)
            Button(action: remove) {
                Image(systemName: "xmark")
                    .font(.system(size: 9, weight: .black))
                    .foregroundStyle(Color.inkSoft)
                    .frame(width: 36, height: 44)
            }
            .accessibilityLabel("Remove \(text)")
        }
        .buttonStyle(PressableStyle(.card))
        // Drawn at 36pt, pressed at 44.
        .background {
            Capsule(style: .circular)
                .fill(Color.surface)
                .padding(.vertical, 4)
        }
    }
}
