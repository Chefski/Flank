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
    }
}

struct NextMatchWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "NextMatch", provider: MatchWidgetProvider(showsLive: false)) { entry in
            MatchWidgetView(entry: entry, showsLive: false)
                .containerBackground(.background, for: .widget)
        }
        .configurationDisplayName("Next Match")
        .description("The next match to start, with your favourite teams first.")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}

struct LiveScoresWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "LiveScores", provider: MatchWidgetProvider(showsLive: true)) { entry in
            MatchWidgetView(entry: entry, showsLive: true)
                .containerBackground(.background, for: .widget)
        }
        .configurationDisplayName("Live Scores")
        .description("Scores of live matches, with your favourite teams first. Updates every 15 minutes or so.")
        .supportedFamilies([.systemSmall, .systemMedium, .systemLarge])
    }
}

struct MatchWidgetView: View {
    let entry: MatchWidgetEntry
    let showsLive: Bool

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
                Text(showsLive && entry.updatedAt != nil ? "Nothing live · Next" : "Next match")
                    .foregroundStyle(.secondary)
            } else {
                Image(systemName: "circle.fill")
                    .font(.system(size: 6))
                    .foregroundStyle(.red)
                    .accessibilityHidden(true)
                Text("Live")
                    .foregroundStyle(.red)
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
                MatchTeams(match: entry.live[0], logos: entry.logos, showsScore: true)
                EventLine(match: entry.live[0])
            } else {
                VStack(spacing: family == .systemLarge ? 12 : 8) {
                    ForEach(entry.live) { match in
                        if let url = MatchLink.url(matchID: match.id) {
                            Link(destination: url) {
                                VStack(alignment: .leading, spacing: 2) {
                                    if family == .systemLarge { EventLine(match: match) }
                                    LiveMatchRow(match: match, logos: entry.logos)
                                }
                            }
                        }
                    }
                }
            }
        } else if let next = entry.next {
            MatchTeams(match: next, logos: entry.logos, showsScore: false)
            VStack(alignment: .leading, spacing: 1) {
                StartText(start: entry.nextStart, now: entry.date)
                    .font(.subheadline.weight(.semibold))
                if family != .systemSmall {
                    EventLine(match: next)
                }
            }
        } else if entry.updatedAt == nil {
            Text("Couldn’t load matches. Open Flank to try again.")
                .font(.footnote)
                .foregroundStyle(.secondary)
        } else {
            Text("No matches scheduled")
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
    }

    /// Always says how old the data is: the system decides when a widget refreshes, so
    /// even live scores lag.
    @ViewBuilder
    private var footer: some View {
        if let updatedAt = entry.updatedAt {
            // A date too once the time alone would read as today's.
            let isToday = Calendar.current.isDate(updatedAt, inSameDayAs: entry.date)
            Text("Updated \(updatedAt, format: isToday ? .dateTime.hour().minute() : .dateTime.day().month().hour().minute())")
                .font(.caption2)
                .foregroundStyle(.secondary)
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

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            row(match.firstTeam)
            row(match.secondTeam)
        }
    }

    private func row(_ team: WidgetMatch.Team?) -> some View {
        HStack(spacing: 8) {
            TeamLogo(team: team, logos: logos, size: 24)
            Text(team?.displayName ?? "TBD")
                .font(.subheadline.weight(.semibold))
                .lineLimit(1)
                .minimumScaleFactor(0.75)
            if showsScore {
                Spacer(minLength: 4)
                Text(team?.score.map(String.init) ?? "–")
                    .font(.system(.title3, design: .rounded, weight: .bold))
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

    var body: some View {
        HStack(spacing: 6) {
            TeamLogo(team: match.firstTeam, logos: logos, size: 22)
            name(match.firstTeam, alignment: .leading)
            Text("\(score(match.firstTeam)) – \(score(match.secondTeam))")
                .font(.system(.body, design: .rounded, weight: .bold))
                .monospacedDigit()
                .fixedSize()
            name(match.secondTeam, alignment: .trailing)
            TeamLogo(team: match.secondTeam, logos: logos, size: 22)
        }
        .foregroundStyle(.primary)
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
                .foregroundStyle(.secondary)
                .lineLimit(1)
        }
    }
}

private struct StartText: View {
    let start: WidgetMatchStart
    let now: Date

    var body: some View {
        Group {
            switch start {
            case .exact(let date) where date <= now, .about(let date) where date <= now:
                Text("Starting now")
            case .exact(let date):
                Text("\(day(date)), \(time(date))")
            case .about(let date):
                // The countdown is minutes old by the time it arrives; 15:02 means 15:00.
                let rounded = Date(timeIntervalSince1970: (date.timeIntervalSince1970 / 300).rounded() * 300)
                Text("\(day(rounded)), about \(time(rounded))")
            case .roughly(let text, _):
                Text("In \(text)")
            case .unknown:
                Text("Time to be confirmed")
            }
        }
        .lineLimit(1)
        .minimumScaleFactor(0.75)
    }

    private func time(_ date: Date) -> String {
        date.formatted(date: .omitted, time: .shortened)
    }

    /// Worded for the entry's date, not for when the system happens to draw it.
    private func day(_ date: Date) -> String {
        let calendar = Calendar.current
        let days = calendar.dateComponents(
            [.day],
            from: calendar.startOfDay(for: now),
            to: calendar.startOfDay(for: date)
        ).day
        switch days {
        case 0: return String(localized: "Today")
        case 1: return String(localized: "Tomorrow")
        default: return date.formatted(.dateTime.weekday(.abbreviated).day().month(.abbreviated))
        }
    }
}

private struct TeamLogo: View {
    let team: WidgetMatch.Team?
    let logos: [URL: UIImage]
    let size: CGFloat

    @Environment(\.colorScheme) private var colorScheme

    private var image: UIImage? {
        team?.logo(dark: colorScheme == .dark).flatMap { logos[$0] }
    }

    var body: some View {
        Group {
            if let image {
                Image(uiImage: image)
                    .resizable()
                    .widgetAccentedRenderingMode(.fullColor)
                    .scaledToFit()
            } else {
                Image(systemName: "shield.fill")
                    .resizable()
                    .scaledToFit()
                    .foregroundStyle(.tertiary)
                    .padding(2)
            }
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}

#Preview("Next match", as: .systemSmall) {
    NextMatchWidget()
} timeline: {
    MatchWidgetEntry.sample(showsLive: false)
    MatchWidgetEntry(date: .now)
}

#Preview("Live scores", as: .systemMedium) {
    LiveScoresWidget()
} timeline: {
    MatchWidgetEntry.sample(showsLive: true)
}
