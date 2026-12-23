//
//  FavoriteTeamsViews.swift
//  Flank
//

import SwiftUI

/// A round star that fills in when a team is followed. For the team page's toolbar and
/// anywhere a team is listed.
struct FavoriteTeamButton: View {
    let teamID: Int
    let name: String
    let logo: String?

    private var store: FavoriteTeamsStore { .shared }

    var body: some View {
        let isFavorite = store.isFavorite(teamID)
        CircleIconButton(
            systemImage: isFavorite ? "star.fill" : "star",
            label: isFavorite ? "Remove \(name) from favourites" : "Add \(name) to favourites",
            isOn: isFavorite,
            tint: .brand
        ) {
            store.toggle(teamID: teamID, name: name, logo: logo)
        }
    }
}

/// The teams someone follows, each leading to its page, with a star to let go of it.
struct FavoriteTeamsSection: View {
    /// Teams stay listed after their star is tapped off, until Settings is opened again.
    /// The row doesn't vanish under the finger, and a slip is undone with another tap.
    @State private var listed: [FavoriteTeam] = []

    private var store: FavoriteTeamsStore { .shared }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            SectionTitle("Favourite teams")
                .padding(.bottom, 4)

            if listed.isEmpty, store.teams.isEmpty {
                EmptyState(
                    .star,
                    title: "No favourites yet",
                    message: "Open a team from Search, Rankings or a match, then tap its star."
                )
                // The drawing brings its own air.
                .padding(.vertical, -12)
            } else {
                ForEach(listed) { team in
                    FavoriteTeamRow(team: team)
                }
            }

            Text(
                store.isSyncingWithiCloud
                    ? "Synced across your devices with iCloud."
                    : "Saved on this device. Sign in to iCloud to sync them."
            )
            .font(.footnote)
            .foregroundStyle(Color.inkSoft)
            .padding(.top, 8)
        }
        .onChange(of: store.teams, initial: true) { _, teams in
            let fresh = Dictionary(teams.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
            let known = Set(listed.map(\.id))
            listed = listed.map { fresh[$0.id] ?? $0 } + teams.filter { !known.contains($0.id) }
        }
    }
}

private struct FavoriteTeamRow: View {
    let team: FavoriteTeam

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let isFavorite = FavoriteTeamsStore.shared.isFavorite(team.id)
        HStack(spacing: 12) {
            NavigationLink {
                TeamProfileView(teamID: team.id, name: team.name, logo: team.logo)
            } label: {
                ListRow(title: team.name) {
                    TeamMark(
                        image: V3Image(url: team.logo, lightURL: nil, darkURL: nil),
                        name: team.name,
                        size: ListRowMetrics.visual
                    )
                    // The saved logo is the one for dark backgrounds, so it brings its own.
                    .environment(\.colorScheme, .dark)
                }
                .opacity(isFavorite ? 1 : 0.6)
                .animation(Motion.unless(reduceMotion, Motion.select), value: isFavorite)
            }
            .buttonStyle(PressableStyle(.row))
            .accessibilityHint("Opens the team")

            FavoriteTeamButton(teamID: team.id, name: team.name, logo: team.logo)
        }
    }
}
