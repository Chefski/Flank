//
//  MatchRow.swift
//  Flank
//

import SwiftUI

/// The everyday match in a list: who plays, in which event, and the one thing that
/// matters about it now (when it starts, or the score). Opens the match page.
struct MatchRow: View {
    let match: V3Match

    var body: some View {
        NavigationLink {
            MatchDetailView(match: match)
        } label: {
            MatchRowLabel(facts: MatchFacts(match))
        }
        .buttonStyle(PressableStyle(.row))
        .accessibilityHint("Opens the match")
    }
}

/// What a `MatchRow` shows, for lists that open the match their own way.
struct MatchRowLabel: View {
    let facts: MatchFacts
    /// Replaces the grey line, which otherwise names the event.
    var note: String?

    @Environment(\.matchCardHidesEventName) private var hidesEventName
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @ScaledMetric(relativeTo: .body) private var pairSize: CGFloat = 56

    var body: some View {
        content
            // On the label, not the link, so the link itself stays what gets activated.
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(facts.accessibilityLabel())
    }

    private var content: some View {
        HStack(spacing: ListRowMetrics.gap) {
            TeamPair(first: facts.first, second: facts.second, matchID: facts.matchID, size: min(pairSize, 72))

            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 6) {
                    matchup
                    trailing
                }
                Spacer(minLength: 0)
            } else {
                matchup
                Spacer(minLength: 8)
                trailing
                    .layoutPriority(1)
            }
        }
        .padding(.vertical, Space.row)
        .contentShape(.rect)
    }

    /// One team per line: two short lines read faster than one long "A vs B", and a long
    /// name can't push the other team off the row.
    private var matchup: some View {
        VStack(alignment: .leading, spacing: 1) {
            teamName(position: 0)
            teamName(position: 1)
            Text(note ?? facts.eventLine(hidesName: hidesEventName))
                .font(ListRowMetrics.subtitleFont)
                .foregroundStyle(Color.inkSoft)
                .lineLimit(dynamicTypeSize.isAccessibilitySize ? 2 : 1)
                .padding(.top, 3)
        }
    }

    private func teamName(position: Int) -> some View {
        let name = facts.team(at: position)?.name.nilIfBlank
        let isQuiet = facts.loser == position || TeamLogoLookup.isUndecided(name)
        return Text(name ?? String(localized: "TBD"))
            .font(ListRowMetrics.titleFont)
            .foregroundStyle(isQuiet ? Color.inkSoft : Color.ink)
            .lineLimit(dynamicTypeSize.isAccessibilitySize ? 2 : 1)
    }

    @ViewBuilder
    private var trailing: some View {
        if facts.status == .live || facts.hasScore {
            HStack(spacing: 8) {
                if facts.status == .live { LiveDot() }
                ScorePair(first: facts.first?.score, second: facts.second?.score, loser: facts.loser)
                    .font(.title3.weight(.bold))
            }
        } else if let startsAt = facts.startsAt, facts.status != .completed {
            TimelineView(.everyMinute) { context in
                let minutes = facts.minutesToStart(at: context.date)
                Text(minutes.map { String(localized: "in \($0) min") }
                    ?? startsAt.formatted(date: .omitted, time: .shortened))
                    .font(.body.weight(.semibold))
                    .monospacedDigit()
                    .foregroundStyle(minutes == nil ? Color.ink : Color.brandText)
                    .contentTransition(.numericText())
                    .animation(Motion.move, value: minutes)
                    .lineLimit(1)
            }
        }
    }
}
