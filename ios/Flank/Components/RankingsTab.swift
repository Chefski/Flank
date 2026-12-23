//
//  RankingsTab.swift
//  Flank
//
//  Created by Patryk Radziszewski on 23/04/2024.
//

import SwiftUI

/// A ranked team: place, logo, name and record. Opens the team.
struct RankingsTab: View {
    let team: Rankings

    /// Wide enough for the three digits long lists get to.
    @ScaledMetric(relativeTo: .body) private var rankWidth: CGFloat = 32

    var body: some View {
        NavigationLink {
            RankedTeamProfileView(team: team)
        } label: {
            ListRow(title: team.team) {
                HStack(spacing: 8) {
                    Text(team.rank)
                        .font(.body.weight(.semibold).monospacedDigit())
                        .foregroundStyle(Color.inkSoft)
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                        .frame(width: rankWidth, alignment: .leading)
                    TeamMark(image: team.image, name: team.team, size: ListRowMetrics.visual)
                }
            } trailing: {
                Text(team.record)
                    .foregroundStyle(Color.inkSoft)
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(team.accessibilitySummary)
        }
        .buttonStyle(PressableStyle(.row))
        .marksOpenPage(team.team_id.map(FlankPage.team))
        .accessibilityHint("Opens the team")
    }
}

extension Rankings {
    /// Stays the same when a refresh changes a team's record or place.
    var rowID: String { team_id.map(String.init) ?? "\(team)|\(country)" }

    var image: V3Image {
        V3Image(
            url: ProfilePicture.real(logo),
            lightURL: ProfilePicture.real(logo_light),
            darkURL: ProfilePicture.real(logo_dark)
        )
    }

    var accessibilitySummary: String {
        String(localized: "Rank \(rank), \(team), record \(record)")
    }
}

/// The full team profile for a ranking row. Uses the id the rankings API sends; older
/// payloads have none, so the id is looked up by name (once per team; see
/// `RankedTeamDirectory`).
struct RankedTeamProfileView: View {
    let team: Rankings

    @State private var teamID: Int?

    init(team: Rankings) {
        self.team = team
        // Known ids open the profile straight away, without a frame of the loading
        // view first.
        _teamID = State(initialValue: team.team_id ?? RankedTeamDirectory.cachedID(for: team.team))
    }
    @State private var failure: Failure?
    @State private var attempt = 0

    private enum Failure: Equatable {
        case notFound
        case network(message: String, retryable: Bool)
    }

    var body: some View {
        Group {
            if let teamID {
                TeamProfileView(teamID: teamID, name: team.team, logo: team.logo_light ?? team.logo)
            } else {
                ScrollView {
                    VStack(alignment: .leading, spacing: 0) {
                        TeamProfileHeader(name: team.team, image: team.image, isLoading: failure == nil)
                        if let failure {
                            failureView(failure)
                        } else {
                            SkeletonRows()
                        }
                    }
                    .padding(.horizontal, Space.gutter)
                }
                .detailScreen(title: team.team, picture: {
                    TeamMark(image: team.image, name: team.team, size: 28)
                })
            }
        }
        .task(id: attempt) {
            await resolve()
        }
    }

    @ViewBuilder
    private func failureView(_ failure: Failure) -> some View {
        switch failure {
        case .notFound:
            EmptyState(
                .magnifier,
                title: "Team not found",
                message: "VLR.GG search has no team named \(team.team).",
                actionTitle: "Try again",
                action: retry
            )
        case .network(let message, let retryable):
            FailureState(title: "Team unavailable", message: message, retryable: retryable, retry: retry)
        }
    }

    private func retry() {
        failure = nil
        attempt += 1
    }

    private func resolve() async {
        guard teamID == nil else { return }
        if let id = team.team_id {
            teamID = id
            return
        }
        do {
            let id = try await RankedTeamDirectory.resolveID(for: team.team)
            guard !Task.isCancelled else { return }
            if let id {
                teamID = id
            } else {
                failure = .notFound
            }
        } catch is CancellationError {
            return
        } catch {
            guard !Task.isCancelled else { return }
            let message = (error as? LocalizedError)?.errorDescription ?? error.localizedDescription
            failure = .network(message: message, retryable: (error as? VLRAPIError)?.isRetryable ?? true)
        }
    }
}

struct RankingsTab_Preview: PreviewProvider {
    static var previews: some View {
        let team = Rankings(
            rank: "1",
            team: "Sentinels",
            country: "Canada",
            last_played: "Last Played Date",
            last_played_team: "Opponent Team Name",
            last_played_team_logo: "URL to Opponent Team Logo",
            record: "3-1",
            earnings: "$1,346,854",
            logo: "//owcdn.net/img/62875027c8e06.png",
            logo_light: "//owcdn.net/img/62875027c8e06.png",
            logo_dark: nil
        )
        
        return NavigationStack { RankingsTab(team: team).padding() }
    }
}
