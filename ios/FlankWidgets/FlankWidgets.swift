//
//  FlankWidgets.swift
//  FlankWidgets
//

import SwiftUI
import WidgetKit

@main
struct FlankWidgetBundle: WidgetBundle {
    var body: some Widget {
        NextMatchWidget()
        LiveScoresWidget()
        MatchLiveActivity()
    }
}

struct NextMatchWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "NextMatch", provider: MatchWidgetProvider(showsLive: false)) { entry in
            MatchWidgetView(entry: entry)
                .containerBackground(Color.canvas, for: .widget)
        }
        .configurationDisplayName("Next Match")
        .description("The next match to start, with your favourite teams first.")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}

struct LiveScoresWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "LiveScores", provider: MatchWidgetProvider(showsLive: true)) { entry in
            MatchWidgetView(entry: entry)
                .containerBackground(Color.canvas, for: .widget)
        }
        .configurationDisplayName("Live Scores")
        .description("Scores of live matches, with your favourite teams first. Updates every 15 minutes or so.")
        .supportedFamilies([.systemSmall, .systemMedium, .systemLarge])
    }
}

struct MatchWidgetView: View {
    let entry: MatchWidgetEntry

    @Environment(\.widgetFamily) private var family

    /// The one match a tap opens. Small widgets have a single tap target; bigger ones
    /// link each live match separately.
    private var onlyMatch: WidgetMatch? {
        entry.live.isEmpty ? entry.next : (entry.live.count == 1 || family == .systemSmall ? entry.live[0] : nil)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            header
            // A list reads from the top; a single match sits in the middle.
            if family != .systemLarge || entry.live.count < 2 { Spacer(minLength: 0) }
            content
            Spacer(minLength: 0)
            footer
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .widgetURL(onlyMatch.flatMap { MatchLink.url(matchID: $0.id) })
    }

    @ViewBuilder
    private var header: some View {
        HStack(spacing: 5) {
            if entry.live.isEmpty {
                Text(entry.isNothingLive ? "Nothing live · Next" : "Next match")
                    .foregroundStyle(Color.inkSoft)
            } else {
                Image(systemName: "circle.fill")
                    .font(.system(size: 6))
                    .foregroundStyle(Color.live)
                    .accessibilityHidden(true)
                Text("Live")
                    .foregroundStyle(Color.live)
            }
        }
        .font(.caption.weight(.semibold))
        .lineLimit(1)
        .widgetAccentable()
    }

    @ViewBuilder
    private var content: some View {
        if !entry.live.isEmpty {
            if family == .systemSmall || entry.live.count == 1 {
                MatchTeams(match: entry.live[0], logos: entry.logos, showsScore: !entry.hidesScores)
                EventLine(match: entry.live[0])
            } else {
                VStack(spacing: family == .systemLarge ? 12 : 8) {
                    ForEach(entry.live) { match in
                        if let url = MatchLink.url(matchID: match.id) {
                            Link(destination: url) {
                                VStack(alignment: .leading, spacing: 2) {
                                    if family == .systemLarge { EventLine(match: match) }
                                    LiveMatchRow(match: match, logos: entry.logos, showsScore: !entry.hidesScores)
                                }
                            }
                        }
                    }
                }
            }
        } else if let next = entry.next {
            if family == .systemSmall {
                MatchTeams(match: next, logos: entry.logos, showsScore: false)
                startText
            } else {
                // Beside the teams: under them it doesn't fit a medium widget's height.
                HStack(spacing: 12) {
                    MatchTeams(match: next, logos: entry.logos, showsScore: false, logoSize: 26)
                    startText
                }
                EventLine(match: next)
            }
        } else if !entry.hasUpcomingList {
            Text("Couldn’t load matches. Open Flank to try again.")
                .font(.footnote)
                .foregroundStyle(Color.inkSoft)
        } else {
            Text("No matches scheduled")
                .font(.footnote)
                .foregroundStyle(Color.inkSoft)
        }
    }

    private var startText: some View {
        Text(entry.nextStart.text(at: entry.date))
            .font(.subheadline.weight(.semibold))
            .lineLimit(1)
            .minimumScaleFactor(0.75)
    }

    /// Always says how old the data is: the system decides when a widget refreshes, so
    /// even live scores lag.
    @ViewBuilder
    private var footer: some View {
        if let updatedAt = entry.updatedAt {
            // A date too once the time alone would read as today's.
            let isToday = Calendar.current.isDate(updatedAt, inSameDayAs: entry.date)
            // Formatted here: the system would redraw a live date in its own size and clock style.
            Text("Updated \(updatedAt.formatted(isToday ? .dateTime.hour().minute() : .dateTime.day().month().hour().minute()))")
                // Not `.caption2`: on big phones it grows past `.caption` with a custom font.
                .font(.custom(AppFont.regular, size: 11, relativeTo: .caption))
                .foregroundStyle(Color.inkSoft)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
        }
    }
}

/// Both teams of the widget's only match, one under the other.
private struct MatchTeams: View {
    let match: WidgetMatch
    let logos: [URL: UIImage]
    let showsScore: Bool
    var logoSize: CGFloat = 30

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            row(match.firstTeam)
            row(match.secondTeam)
        }
    }

    private func row(_ team: WidgetMatch.Team?) -> some View {
        HStack(spacing: 8) {
            TeamLogo(team: team, logos: logos, size: logoSize)
            Text(team?.displayName ?? "TBD")
                .font(.subheadline.weight(.semibold))
                .lineLimit(1)
                .minimumScaleFactor(0.75)
                .frame(maxWidth: .infinity, alignment: .leading)
            if showsScore {
                Text(team?.score.map(String.init) ?? "–")
                    .font(.title3.weight(.bold))
                    .monospacedDigit()
            }
        }
        .accessibilityElement(children: .combine)
    }
}

/// One live match on a single line.
private struct LiveMatchRow: View {
    let match: WidgetMatch
    let logos: [URL: UIImage]
    let showsScore: Bool

    var body: some View {
        HStack(spacing: 6) {
            TeamLogo(team: match.firstTeam, logos: logos, size: 26)
            name(match.firstTeam, alignment: .leading)
            Text(showsScore
                ? "\(score(match.firstTeam)) – \(score(match.secondTeam))"
                : String(localized: "vs"))
                .font(.body.weight(.bold))
                .monospacedDigit()
                .fixedSize()
            name(match.secondTeam, alignment: .trailing)
            TeamLogo(team: match.secondTeam, logos: logos, size: 26)
        }
        .foregroundStyle(Color.ink)
        .accessibilityElement(children: .combine)
    }

    private func name(_ team: WidgetMatch.Team?, alignment: Alignment) -> some View {
        Text(team?.displayName ?? "TBD")
            .font(.footnote.weight(.semibold))
            .lineLimit(1)
            .minimumScaleFactor(0.75)
            .frame(maxWidth: .infinity, alignment: alignment)
    }

    private func score(_ team: WidgetMatch.Team?) -> String {
        team?.score.map(String.init) ?? "–"
    }
}

private struct EventLine: View {
    let match: WidgetMatch

    var body: some View {
        if let name = match.event?.name, !name.isEmpty {
            Text([name, match.event?.stage].compactMap { $0 }.joined(separator: " · "))
                .font(.caption)
                .foregroundStyle(Color.inkSoft)
                .lineLimit(1)
        }
    }
}

/// A logo in a soft circle, like `TeamMark` in the app.
private struct TeamLogo: View {
    let team: WidgetMatch.Team?
    let logos: [URL: UIImage]
    let size: CGFloat

    @Environment(\.colorScheme) private var colorScheme

    private var image: UIImage? {
        team?.logo(dark: colorScheme == .dark).flatMap { logos[$0] }
    }

    /// A question mark for a team that isn't decided yet.
    private var initial: String {
        guard let name = team?.displayName, name != "TBD", let first = name.first else { return "?" }
        return String(first).uppercased()
    }

    var body: some View {
        Group {
            if let image {
                Image(uiImage: image)
                    .resizable()
                    .widgetAccentedRenderingMode(.fullColor)
                    .scaledToFit()
            } else {
                Text(initial)
                    .font(.allo(fixedSize: size * 0.42).weight(.semibold))
                    .foregroundStyle(Color.inkSoft)
            }
        }
        // Room for a square logo's corners inside the circle.
        .padding(size * 0.17)
        .frame(width: size, height: size)
        .background(Color.surface, in: .circle)
        .accessibilityHidden(true)
    }
}

#Preview("Next match", as: .systemSmall) {
    NextMatchWidget()
} timeline: {
    MatchWidgetEntry.sample(showsLive: false)
    MatchWidgetEntry(date: .now, hasUpcomingList: false)
}

#Preview("Live scores", as: .systemMedium) {
    LiveScoresWidget()
} timeline: {
    MatchWidgetEntry.sample(showsLive: true)
}
