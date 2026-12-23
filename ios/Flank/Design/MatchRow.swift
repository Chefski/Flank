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
        .marksOpenPage(.match(match.id))
        .accessibilityHint("Opens the match")
    }
}

/// What a `MatchRow` shows, for lists that open the match their own way.
struct MatchRowLabel: View {
    private let facts: MatchFacts
    private let note: String?

    @Environment(\.matchCardHidesEventName) private var hidesEventName
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ScaledMetric(relativeTo: .body) private var pairSize: CGFloat = 56

    /// - Parameters:
    ///   - note: Replaces the grey line, which otherwise names the event.
    ///   - showsResult: For lists whose results have already been asked for.
    init(facts: MatchFacts, note: String? = nil, showsResult: Bool = false) {
        self.facts = showsResult ? facts : SpoilerGuard.shared.facts(facts)
        self.note = note
    }

    var body: some View {
        if facts.status == .scheduled, facts.hasStartTime {
            // Counts down the last hour, on screen and for VoiceOver.
            TimelineView(.everyMinute) { labelled(at: $0.date) }
        } else {
            labelled(at: .now)
        }
    }

    private func labelled(at now: Date) -> some View {
        content(at: now)
            // On the label, not the link, so the link itself stays what gets activated.
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(facts.accessibilityLabel(at: now))
    }

    private func content(at now: Date) -> some View {
        HStack(spacing: ListRowMetrics.gap) {
            TeamPair(first: facts.first, second: facts.second, matchID: facts.matchID, size: min(pairSize, 72))

            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 6) {
                    matchup
                    trailing(at: now)
                }
                Spacer(minLength: 0)
            } else {
                matchup
                Spacer(minLength: 8)
                trailing(at: now)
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
    private func trailing(at now: Date) -> some View {
        if facts.isResultHidden {
            HStack(spacing: 8) {
                if facts.status == .live { LiveDot() }
                HiddenResultMark()
            }
        } else if facts.status == .live || facts.hasScore {
            HStack(spacing: 8) {
                if facts.status == .live { LiveDot() }
                ScorePair(first: facts.first?.score, second: facts.second?.score, loser: facts.loser)
                    .font(.title3.weight(.bold))
            }
        } else if let startsAt = facts.startsAt, facts.status != .completed {
            let minutes = facts.minutesToStart(at: now)
            let time = facts.hasStartTime
                ? startsAt.formatted(date: .omitted, time: .shortened)
                : String(localized: "TBD")
            Text(minutes.map { String(localized: "in \($0) min") } ?? time)
                .font(.body.weight(.semibold))
                .monospacedDigit()
                .foregroundStyle(minutes != nil ? Color.brandText : facts.hasStartTime ? Color.ink : Color.inkSoft)
                .contentTransition(.numericText())
                .animation(Motion.unless(reduceMotion, Motion.move), value: minutes)
                .lineLimit(1)
        }
    }
}
