//
//  MatchLiveActivity.swift
//  FlankWidgets
//

import ActivityKit
import SwiftUI
import WidgetKit

/// A followed match on the Lock Screen and in the Dynamic Island: who plays, the score in
/// maps, and a tile for each map. No team colour, as it would say who leads.
struct MatchLiveActivity: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: MatchActivityAttributes.self) { context in
            LockScreenMatch(match: FollowedMatch(context))
                .widgetURL(MatchLink.url(matchID: context.attributes.matchID))
        } dynamicIsland: { context in
            let match = FollowedMatch(context)
            return DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    ExpandedTeam(match: match, position: 0)
                }
                DynamicIslandExpandedRegion(.trailing) {
                    ExpandedTeam(match: match, position: 1)
                }
                DynamicIslandExpandedRegion(.center) {
                    VStack(spacing: 0) {
                        SeriesScore(match: match, size: 34)
                        if match.showsStatusWithMaps {
                            StatusLine(match: match, font: .caption)
                        }
                    }
                    .frame(maxHeight: .infinity)
                }
                DynamicIslandExpandedRegion(.bottom) {
                    if match.maps.isEmpty {
                        StatusLine(match: match)
                            .padding(.top, 4)
                    } else {
                        MapTiles(match: match)
                            .padding(.top, 4)
                    }
                }
            } compactLeading: {
                CompactTeam(match: match, position: 0)
            } compactTrailing: {
                CompactTeam(match: match, position: 1)
            } minimal: {
                MinimalMatch(match: match)
            }
            .widgetURL(MatchLink.url(matchID: context.attributes.matchID))
        }
    }
}

/// What the views may show of an activity: the score is already gone if it is a spoiler.
struct FollowedMatch {
    let attributes: MatchActivityAttributes
    let phase: MatchActivityAttributes.Phase
    let score: (first: Int, second: Int)?
    /// Empty while the score is hidden: a third map says the first two were split.
    let maps: [MatchActivityAttributes.Map]
    let isScoreHidden: Bool
    let isStale: Bool
    let status: String

    init(_ context: ActivityViewContext<MatchActivityAttributes>) {
        self.init(
            attributes: context.attributes,
            state: context.state,
            isStale: context.isStale,
            hidesScore: SpoilerSetting.hidesScore(ofMatch: context.attributes.matchID)
        )
    }

    init(
        attributes: MatchActivityAttributes,
        state: MatchActivityAttributes.ContentState,
        isStale: Bool,
        hidesScore: Bool
    ) {
        self.attributes = attributes
        phase = state.knownPhase
        let hasStarted = ![.scheduled, .delayed].contains(phase)
        isScoreHidden = hasStarted && hidesScore
        score = hasStarted && !hidesScore ? state.score : nil
        maps = isScoreHidden ? [] : (state.maps ?? []).filter { $0.name?.isEmpty == false }
        self.isStale = isStale
        status = state.statusText(bestOf: attributes.bestOf, isStale: isStale)
    }

    /// Old numbers step back, so they don't pass for the current ones.
    var scoreOpacity: Double { isStale && phase != .ended ? 0.5 : 1 }

    /// With tiles there, the dot on one of them already says that the match is live.
    var showsStatusWithMaps: Bool { !maps.isEmpty && !isLive }

    var isLive: Bool { (phase == .live || phase == .break) && !isStale }

    func score(of position: Int) -> Int? {
        score.map { position == 0 ? $0.first : $0.second }
    }

    var spoken: String {
        let names = [attributes.team(0).name, attributes.team(1).name]
        let teams = if let score {
            "\(names[0]) \(score.first), \(names[1]) \(score.second)"
        } else {
            String(localized: "\(names[0]) versus \(names[1])")
        }
        let map = maps.first { $0.knownStatus == .live }.map { map in
            [map.name, map.rounds.map { String(localized: "\($0.first) to \($0.second)") }]
                .compactMap { $0 }.joined(separator: " ")
        }
        return [teams, isScoreHidden ? String(localized: "score hidden") : nil, status, map]
            .compactMap { $0 }.joined(separator: ", ")
    }
}

// MARK: - Lock Screen

private struct LockScreenMatch: View {
    let match: FollowedMatch

    var body: some View {
        VStack(spacing: 8) {
            HStack(spacing: 10) {
                team(0)
                SeriesScore(match: match, size: 38)
                    .layoutPriority(1)
                team(1)
            }
            if match.maps.isEmpty {
                StatusLine(match: match)
            } else {
                if match.showsStatusWithMaps {
                    StatusLine(match: match, font: .footnote)
                }
                MapTiles(match: match)
            }
        }
        .padding(16)
        // The system may cut off what is taller than 160 points.
        .dynamicTypeSize(...DynamicTypeSize.xLarge)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(match.spoken)
    }

    private func team(_ position: Int) -> some View {
        HStack(spacing: 8) {
            if position == 0 { TeamLogo(team: match.attributes.team(0), size: 36) }
            Text(match.attributes.team(position).name)
                .font(.headline.weight(.bold))
                .multilineTextAlignment(position == 0 ? .leading : .trailing)
                .lineLimit(2)
                .minimumScaleFactor(0.7)
                .frame(maxWidth: .infinity, alignment: position == 0 ? .leading : .trailing)
            if position == 1 { TeamLogo(team: match.attributes.team(1), size: 36) }
        }
        .environment(\.layoutDirection, .leftToRight)
    }
}

// MARK: - Dynamic Island

private struct ExpandedTeam: View {
    let match: FollowedMatch
    let position: Int

    var body: some View {
        HStack(spacing: 8) {
            if position == 0 { TeamLogo(team: match.attributes.team(0), size: 34) }
            Text(match.attributes.team(position).shortName)
                .font(.title3.weight(.bold))
                .lineLimit(1)
                .minimumScaleFactor(0.6)
            if position == 1 { TeamLogo(team: match.attributes.team(1), size: 34) }
        }
        .frame(maxHeight: .infinity)
        .padding(.horizontal, 4)
        // The centre starts under the camera, so the score is a little further down.
        .offset(y: 9)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(match.attributes.team(position).name)
    }
}

/// The team beside the camera, its number on the inside: "JL 1 ● 0 MIR".
private struct CompactTeam: View {
    let match: FollowedMatch
    let position: Int

    var body: some View {
        HStack(spacing: 5) {
            if position == 1 { number }
            Text(match.attributes.team(position).shortName)
                .foregroundStyle(match.score(of: position) == nil ? .primary : .secondary)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
            if position == 0 { number }
        }
        .font(.subheadline.weight(.bold))
        .padding(.horizontal, 3)
        .accessibilityElement(children: .ignore)
        // One side says it all; the other would only repeat half of it.
        .accessibilityLabel(match.spoken)
        .accessibilityHidden(position == 1)
    }

    @ViewBuilder
    private var number: some View {
        if let score = match.score(of: position) {
            Digit(value: score)
                .opacity(match.scoreOpacity)
        }
    }
}

/// One of several activities: the score, or a dot while there is none to show.
private struct MinimalMatch: View {
    let match: FollowedMatch

    var body: some View {
        Group {
            if let score = match.score {
                Text(verbatim: "\(score.first)–\(score.second)")
                    .font(.footnote.weight(.bold))
                    .monospacedDigit()
                    .minimumScaleFactor(0.7)
                    .opacity(match.scoreOpacity)
            } else {
                Image(systemName: match.isScoreHidden ? "eye.slash.fill" : "circle.fill")
                    .font(.system(size: match.isScoreHidden ? 12 : 8))
                    .foregroundStyle(match.isLive ? Color.live : .secondary)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(match.spoken)
    }
}

// MARK: - Maps

/// The series from left to right: maps played, the one that is on, and those to come.
private struct MapTiles: View {
    let match: FollowedMatch

    var body: some View {
        let nextIndex = match.maps.firstIndex { $0.knownStatus == .next }
        HStack(spacing: match.maps.count > 3 ? 4 : 6) {
            ForEach(Array(match.maps.enumerated()), id: \.offset) { index, map in
                MapTile(
                    map: map,
                    isLive: match.isLive && map.knownStatus == .live,
                    isNext: index == nextIndex,
                    number: index + 1,
                    scoreOpacity: match.scoreOpacity
                )
            }
        }
        .environment(\.layoutDirection, .leftToRight)
    }
}

/// A map on its own picture. The brighter the picture, the more it matters now.
private struct MapTile: View {
    let map: MatchActivityAttributes.Map
    let isLive: Bool
    let isNext: Bool
    let number: Int
    let scoreOpacity: Double

    private var isToCome: Bool { map.knownStatus == .next || map.knownStatus == .skipped }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 4) {
                if isLive {
                    Circle()
                        .fill(Color.live)
                        .frame(width: 6, height: 6)
                }
                Text(map.name ?? "")
            }
            .font(.caption.weight(.semibold))
            value
                .font(.subheadline.weight(.bold))
                .monospacedDigit()
        }
        .lineLimit(1)
        .minimumScaleFactor(0.7)
        .foregroundStyle(.white.opacity(isToCome ? 0.75 : 1))
        .shadow(color: .black.opacity(0.5), radius: 2)
        .padding(.horizontal, 5)
        .frame(maxWidth: .infinity, minHeight: 46)
        .background { picture }
        .clipShape(.rect(cornerRadius: 15, style: .continuous))
    }

    @ViewBuilder
    private var value: some View {
        if let rounds = map.rounds {
            let isDecided = map.knownStatus == .played
            HStack(spacing: 1) {
                Digit(value: rounds.first)
                    .opacity(isDecided && rounds.first < rounds.second ? 0.65 : 1)
                Text(verbatim: "–").opacity(0.65)
                Digit(value: rounds.second)
                    .opacity(isDecided && rounds.second < rounds.first ? 0.65 : 1)
            }
            .opacity(scoreOpacity)
        } else if map.knownStatus == .skipped {
            Text(verbatim: "–")
        } else {
            isNext ? Text("Next") : Text("Map \(number)")
        }
    }

    private var picture: some View {
        // Always dark, with or without a picture, so the white text can be read.
        Rectangle()
            .fill(Color(white: 0.17))
            .overlay {
                if let image = MatchActivityArt.image(MatchActivityArt.mapFile(map.name ?? "")) {
                    Image(uiImage: isToCome ? MatchActivityArt.grey(image) : image)
                        .resizable()
                        .scaledToFill()
                }
            }
            // Before it is darkened: what sticks out would stay bright along the edges.
            .clipped()
            .overlay { Rectangle().fill(.black.opacity(isLive ? 0.42 : 0.62)) }
    }
}

// MARK: - Pieces

/// A logo, or the team's initial until the app has saved one.
private struct TeamLogo: View {
    let team: MatchActivityAttributes.Team
    let size: CGFloat

    @Environment(\.colorScheme) private var colorScheme

    private var logo: UIImage? {
        MatchActivityArt.image(team.id.flatMap { MatchActivityArt.logoFile(teamID: $0, isDark: colorScheme == .dark) })
    }

    var body: some View {
        Group {
            if let logo {
                Image(uiImage: logo)
                    .resizable()
                    .scaledToFit()
            } else {
                Text(team.shortName.prefix(1))
                    .font(.allo(fixedSize: size * 0.7).weight(.bold))
                    .foregroundStyle(.secondary)
            }
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}

private struct SeriesScore: View {
    let match: FollowedMatch
    let size: CGFloat

    var body: some View {
        if let score = match.score {
            HStack(spacing: 5) {
                Digit(value: score.first)
                Text(verbatim: "–").foregroundStyle(.secondary)
                Digit(value: score.second)
            }
            .font(.allo(fixedSize: size).weight(.bold))
            .opacity(match.scoreOpacity)
            .environment(\.layoutDirection, .leftToRight)
        } else {
            Text("vs")
                .font(.title3.weight(.semibold))
                .foregroundStyle(.secondary)
        }
    }
}

private struct Digit: View {
    let value: Int

    var body: some View {
        Text(value, format: .number)
            .monospacedDigit()
            .contentTransition(.numericText(value: Double(value)))
    }
}

private struct StatusLine: View {
    let match: FollowedMatch
    var font: Font = .subheadline

    var body: some View {
        HStack(spacing: 6) {
            if match.isLive {
                Image(systemName: "circle.fill")
                    .font(.system(size: 7))
                    .foregroundStyle(Color.live)
            }
            Text(match.status)
            if match.isScoreHidden {
                Image(systemName: "eye.slash.fill")
                    .imageScale(.small)
            }
        }
        .font(font.weight(.semibold))
        .foregroundStyle(.secondary)
        .lineLimit(1)
        .minimumScaleFactor(0.8)
    }
}

// MARK: - Previews

private extension MatchActivityAttributes {
    static let sample = MatchActivityAttributes(
        matchID: 1,
        eventName: "Champions Tour",
        bestOf: 3,
        teams: [.init(name: "Team One", tag: "ONE"), .init(name: "Team Two", tag: "TWO")]
    )
}

private extension MatchActivityAttributes.ContentState {
    static func sample(
        _ phase: MatchActivityAttributes.Phase, _ series: [Int]? = nil, maps: [MatchActivityAttributes.Map]? = nil
    ) -> Self {
        .init(phase: phase.rawValue, series: series, maps: maps, updatedAt: Int(Date.now.timeIntervalSince1970))
    }

    static let second = sample(.live, [0, 1], maps: [
        .init(name: "Corrode", score: [10, 13], status: "played"),
        .init(name: "Abyss", score: [8, 9], status: "live"),
        .init(name: "Pearl", status: "next")
    ])
    static let final = sample(.ended, [2, 0], maps: [
        .init(name: "Corrode", score: [13, 10], status: "played"),
        .init(name: "Abyss", score: [13, 9], status: "played"),
        .init(name: "Pearl", status: "skipped")
    ])
}

#Preview("Lock Screen", as: .content, using: MatchActivityAttributes.sample) {
    MatchLiveActivity()
} contentStates: {
    MatchActivityAttributes.ContentState.sample(.scheduled)
    MatchActivityAttributes.ContentState.second
    MatchActivityAttributes.ContentState.final
}

#Preview("Island", as: .dynamicIsland(.expanded), using: MatchActivityAttributes.sample) {
    MatchLiveActivity()
} contentStates: {
    MatchActivityAttributes.ContentState.second
    MatchActivityAttributes.ContentState.final
}
