//
//  RankingsTab.swift
//  Flank
//
//  Created by Patryk Radziszewski on 23/04/2024.
//

import SwiftUI

struct RankingsTab: View {
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    private static let fallbackColor = Color(red: 0.35, green: 0.35, blue: 0.35)

    @State private var primaryTeamColor: Color
    @Namespace private var transitionNamespace

    let team: Rankings

    private let transitionID = "ranked-team"

    init(team: Rankings) {
        self.team = team
        // Start from an already-sampled colour so scrolling back doesn't flash the fallback.
        // The dark logo is a guess here; the task below corrects it for the real scheme.
        let cached = LogoColorSampler.cachedColors(
            for: VLRAPI.preferredLogo(fallback: team.logo, light: team.logo_light, dark: team.logo_dark, for: .dark)
        ) ?? LogoColorSampler.cachedColors(
            for: VLRAPI.preferredLogo(fallback: team.logo, light: team.logo_light, dark: team.logo_dark, for: .light)
        )
        _primaryTeamColor = State(initialValue: Self.tint(from: cached) ?? Self.fallbackColor)
    }

    private var logo: String? {
        VLRAPI.preferredLogo(
            fallback: team.logo,
            light: team.logo_light,
            dark: team.logo_dark,
            for: colorScheme
        )
    }

    /// A light wash of the team's colour; kept faint so names and records stay legible.
    private var teamTint: Color {
        primaryTeamColor.opacity(colorScheme == .dark ? 0.2 : 0.09)
    }

    var body: some View {
        NavigationLink {
            RankedTeamProfileView(team: team, source: "rankings")
                .navigationTransition(.zoom(sourceID: transitionID, in: transitionNamespace))
        } label: {
            row
        }
        .buttonStyle(.plain)
        .matchedTransitionSource(id: transitionID, in: transitionNamespace) { source in
            source.clipShape(.rect(cornerRadius: 20))
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Rank \(team.rank), \(team.team), record \(team.record)")
        .accessibilityHint("Opens team profile")
        .accessibilityAddTraits(.isButton)
    }

    private var row: some View {
        HStack(spacing: 14) {
            Text(team.rank)
                .font(.body.weight(.bold).monospacedDigit())
                .frame(minWidth: 24, alignment: .leading)
            AsyncImage(
                url: VLRAPI.imageURL(from: logo),
                content: { image in
                    image.resizable()
                        .aspectRatio(contentMode: .fit)
                },
                placeholder: {
                    Image(systemName: "person.2.fill")
                        .resizable()
                        .aspectRatio(contentMode: .fit)
                        .foregroundStyle(.secondary)
                        .padding(4)
                }
            )
            .frame(width: 35, height: 35)
            .task(id: logo) {
                if let color = Self.tint(from: await LogoColorSampler.colors(for: logo)),
                   !Task.isCancelled {
                    primaryTeamColor = color
                }
            }
            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 4) {
                    teamName
                    record
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            } else {
                teamName
                    .lineLimit(1)
                Spacer(minLength: 8)
                record
            }
            Image(systemName: "chevron.right")
                .font(.footnote.weight(.semibold))
                .foregroundStyle(.tertiary)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 18)
        .background {
            ZStack {
                RoundedRectangle(cornerRadius: 20, style: .continuous)
                    .fill(.thinMaterial)
                RoundedRectangle(cornerRadius: 20, style: .continuous)
                    .fill(teamTint)
            }
        }
        .overlay(
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .inset(by: 0.5)
                .stroke(.primary.opacity(0.1), lineWidth: 1)
        )
        .contentShape(.rect(cornerRadius: 20))
    }

    private var teamName: some View {
        Text(team.team)
            .font(.headline)
    }

    private var record: some View {
        Text(team.record)
            .font(.headline.monospacedDigit())
            .foregroundStyle(.secondary)
    }

    /// Card tint for a logo's colours; near-black logos get grey so the tint stays visible.
    private static func tint(from colors: LogoColors?) -> Color? {
        guard let background = colors?.background else { return nil }
        return background.isCloseToBlack() ? .gray : Color(background)
    }
}

/// The full team profile for a ranking row. Uses the id the rankings API sends; older
/// payloads have none, so the id is looked up by name (once per team; see
/// `RankedTeamDirectory`).
struct RankedTeamProfileView: View {
    @Environment(\.colorScheme) private var colorScheme
    let team: Rankings
    var source = "rankings"

    @State private var teamID: Int?

    init(team: Rankings, source: String = "rankings") {
        self.team = team
        self.source = source
        // Known ids open the profile straight away, so the zoom transition doesn't
        // land on the loading view for a frame first.
        _teamID = State(initialValue: team.team_id ?? RankedTeamDirectory.cachedID(for: team.team))
    }
    @State private var failure: Failure?
    @State private var attempt = 0

    private enum Failure: Equatable {
        case notFound
        case network(message: String, retryable: Bool)
    }

    private var logo: String? {
        VLRAPI.preferredLogo(fallback: team.logo, light: team.logo_light, dark: team.logo_dark, for: colorScheme)
    }

    var body: some View {
        Group {
            if let teamID {
                TeamProfileView(teamID: teamID, name: team.team, logo: team.logo_light ?? team.logo, source: source)
            } else if let failure {
                failureView(failure)
                    .navigationTitle(team.team)
                    .navigationBarTitleDisplayMode(.inline)
            } else {
                loadingView
                    .navigationTitle(team.team)
                    .navigationBarTitleDisplayMode(.inline)
            }
        }
        .task(id: attempt) {
            await resolve()
        }
    }

    private var loadingView: some View {
        VStack(spacing: 16) {
            AsyncImage(url: VLRAPI.imageURL(from: logo)) { image in
                image.resizable().aspectRatio(contentMode: .fit)
            } placeholder: {
                Color.clear
            }
            .frame(width: 96, height: 96)
            .accessibilityHidden(true)
            ProgressView("Loading \(team.team)…")
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    @ViewBuilder
    private func failureView(_ failure: Failure) -> some View {
        switch failure {
        case .notFound:
            ContentUnavailableView {
                Label("Team not found", systemImage: "person.2.slash")
            } description: {
                Text("VLR.GG search has no team named \(team.team).")
            } actions: {
                Button("Try Again") { retry() }
                    .buttonStyle(.bordered)
            }
        case .network(let message, let retryable):
            ListFailureView(title: "Team unavailable", message: message, retryable: retryable) {
                retry()
            }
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

extension UIColor {
    func isCloseToBlack() -> Bool {
        // Define a threshold value for darkness (adjust as needed)
        let darknessThreshold: CGFloat = 0.2
        
        // Calculate the luminance and saturation of the color
        var hue: CGFloat = 0
        var saturation: CGFloat = 0
        var brightness: CGFloat = 0
        getHue(&hue, saturation: &saturation, brightness: &brightness, alpha: nil)
        
        // Check if the color is close to black based on luminance and saturation
        return brightness < darknessThreshold && saturation < 0.1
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
