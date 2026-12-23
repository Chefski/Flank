//
//  EventOverviewTab.swift
//  Flank
//

import SwiftUI

/// The event at a glance: what is on or next, who won what, and who takes part.
struct EventOverviewTab: View {
    /// Upcoming matches shown before "All matches".
    private static let nextUpLimit = 2
    /// Placements shown before "Show all".
    private static let collapsedPlacements = 8

    let detail: V3EventDetail
    let matches: [V3Match]
    /// Set while the teams behind the placements are hidden.
    let showPlacements: (() -> Void)?
    let showAllMatches: () -> Void
    let showQualification: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ScaledMetric(relativeTo: .footnote) private var teamWidth: CGFloat = 74
    @State private var showsAllPlacements = false

    private var liveMatches: [V3Match] {
        matches.filter { $0.status == .live }
    }

    /// The soonest scheduled matches; ones without a start time keep VLR.GG's order, last.
    private var nextMatches: [V3Match] {
        let scheduled = matches.enumerated().filter { [.scheduled, .unknown].contains($0.element.status) }
        return scheduled
            .sorted { lhs, rhs in
                switch (lhs.element.scheduledAt, rhs.element.scheduledAt) {
                case let (left?, right?) where left != right: left < right
                case (.some, nil): true
                case (nil, .some): false
                default: lhs.offset < rhs.offset
                }
            }
            .prefix(Self.nextUpLimit)
            .map(\.element)
    }

    /// Places that say something: an amount, a team, or both.
    private var placements: [V3EventPrize] {
        let known = detail.prizes.filter { $0.team != nil || $0.prize.displayText != nil }
        return showPlacements == nil ? known : known.map(\.withoutTeam)
    }

    var body: some View {
        let live = liveMatches
        let next = nextMatches
        let placements = placements
        let hasMatches = !live.isEmpty || !next.isEmpty

        VStack(alignment: .leading, spacing: Space.section) {
            if hasMatches {
                VStack(spacing: 14) {
                    SectionTitle(matchesTitle(live: live, next: next)) {
                        SectionAction("All matches", action: showAllMatches)
                    }
                    MatchCardDeck(matches: live + next)
                }
            }

            if !placements.isEmpty {
                self.placements(placements, celebratesWinner: !hasMatches)
            }

            if !detail.teams.isEmpty {
                teams
            }

            if !hasMatches, placements.isEmpty, detail.teams.isEmpty {
                EmptyState(
                    .trophy,
                    title: "No event details yet",
                    message: "VLR.GG hasn’t listed prizes or teams for this event."
                )
            }

            if detail.subtitle.nilIfBlank != nil || series != nil || convertedPrize != nil {
                about
            }
        }
        .padding(.horizontal, Space.gutter)
    }

    private func matchesTitle(live: [V3Match], next: [V3Match]) -> LocalizedStringKey {
        if live.isEmpty { return "Next up" }
        return next.isEmpty ? "Live now" : "Now and next"
    }

    // MARK: Placements

    private func placements(_ all: [V3EventPrize], celebratesWinner: Bool) -> some View {
        let winner = celebratesWinner ? winner(in: all) : nil
        let rest = winner == nil ? all : Array(all.dropFirst())
        let isCollapsible = rest.count > Self.collapsedPlacements
        let shown = isCollapsible && !showsAllPlacements ? Array(rest.prefix(Self.collapsedPlacements)) : rest

        return VStack(alignment: .leading, spacing: 0) {
            SectionTitle("Placements") {
                if let showPlacements, detail.prizes.contains(where: { $0.team != nil }) {
                    SectionAction("Show teams") {
                        withAnimation(Motion.unless(reduceMotion, Motion.move), showPlacements)
                    }
                }
            }
            .padding(.bottom, winner == nil ? 4 : 14)
            if let winner {
                EventTeamLink(team: winner.team, style: PressableStyle(.card)) {
                    EventWinnerCard(prize: winner)
                }
                .padding(.bottom, 8)
            }
            ForEach(Array(shown.enumerated()), id: \.offset) { _, prize in
                placementRow(prize)
                    .transition(.makingWay(reduceMotion: reduceMotion))
            }
            if isCollapsible {
                Button(showsAllPlacements ? "Show fewer" : "Show all \(rest.count)") {
                    withAnimation(Motion.unless(reduceMotion, Motion.resize(isExpanding: !showsAllPlacements))) {
                        showsAllPlacements.toggle()
                    }
                }
                .buttonStyle(.pillSmallQuiet)
                .padding(.top, 8)
            }
        }
    }

    /// The team in first place, when the list opens with exactly one.
    private func winner(in placements: [V3EventPrize]) -> V3EventPrize? {
        guard let first = placements.first, first.team != nil, first.placement == "1st",
              placements.filter({ $0.placement == first.placement }).count == 1 else { return nil }
        return first
    }

    private func placementRow(_ prize: V3EventPrize) -> some View {
        EventTeamLink(team: prize.team) {
            ListRow(
                title: prize.team?.name ?? prize.placement,
                subtitle: prize.team == nil ? nil : prize.placement
            ) {
                TeamMark(team: prize.team, matchID: nil, position: 0, size: ListRowMetrics.visual)
            } trailing: {
                if let amount = prize.prize.displayText { Text(amount) }
            }
        }
    }

    // MARK: Teams

    private var teams: some View {
        VStack(alignment: .leading, spacing: 16) {
            SectionTitle("Teams") {
                if detail.teams.contains(where: { $0.qualification.nilIfBlank != nil }) {
                    SectionAction("How they qualified", action: showQualification)
                }
            }
            LazyVGrid(
                columns: [GridItem(.adaptive(minimum: teamWidth), spacing: 8, alignment: .top)],
                spacing: 18
            ) {
                ForEach(Array(detail.teams.enumerated()), id: \.offset) { _, entry in
                    EventTeamLink(team: entry.team, style: PressableStyle(.card)) {
                        TeamToken(team: entry.team)
                    }
                }
            }
        }
    }

    // MARK: About

    private var series: String? {
        guard let series = detail.series.nilIfBlank, series != detail.name else { return nil }
        return series
    }

    /// The prize pool in its own currency, when the header only has room for the dollars.
    private var convertedPrize: String? {
        detail.prize.displayText.flatMap { EventPrizePool.hasConversion($0) ? $0 : nil }
    }

    private var about: some View {
        VStack(alignment: .leading, spacing: 14) {
            SectionTitle("About")
            if let subtitle = detail.subtitle.nilIfBlank {
                Text(subtitle)
                    .font(.callout)
                    .foregroundStyle(Color.inkSoft)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if let series {
                InfoRow(label: "Series", value: series)
            }
            if let convertedPrize {
                InfoRow(label: "Prize pool", value: convertedPrize)
            }
        }
    }
}

/// First place on a flat card in the winner's colour: the one bold thing on the page of
/// an event that is over.
private struct EventWinnerCard: View {
    let prize: V3EventPrize

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var fill: Color?

    init(prize: V3EventPrize) {
        self.prize = prize
        let logo = prize.team?.image.preferred(for: .dark)
        _fill = State(initialValue: MatchCardColor.fill(from: LogoColorSampler.cachedColors(for: logo)))
    }

    private var logo: String? { prize.team?.image.preferred(for: .dark) }

    var body: some View {
        let layout = dynamicTypeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 14))
            : AnyLayout(HStackLayout(spacing: 16))
        layout {
            TeamMark(team: prize.team, matchID: nil, position: 0, size: 60, plate: .white)
            VStack(alignment: .leading, spacing: 2) {
                Text("Winner")
                    .font(.subheadline.weight(.semibold))
                Text(prize.team?.name ?? "")
                    .font(.title2.weight(.bold))
                    .lineLimit(2)
                    .minimumScaleFactor(0.8)
            }
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, alignment: .leading)
            if let amount = prize.prize.displayText {
                Text(amount)
                    .font(.title3.weight(.bold).monospacedDigit())
                    .lineLimit(1)
                    .layoutPriority(1)
            }
        }
        .foregroundStyle(.white)
        .padding(20)
        .background(fill ?? MatchCardColor.neutral)
        .clipShape(.rect(cornerRadius: Radius.large, style: .continuous))
        .accessibilityElement(children: .combine)
        .task(id: logo) {
            let color = MatchCardColor.fill(from: await LogoColorSampler.colors(for: logo))
            guard !Task.isCancelled, color != fill else { return }
            withAnimation(Motion.unless(reduceMotion, Motion.settle)) { fill = color }
        }
    }
}

/// Which qualifier or invitation brought each team here.
struct EventQualificationList: View {
    let teams: [V3EventTeam]

    var body: some View {
        VStack(spacing: 0) {
            ForEach(Array(teams.enumerated()), id: \.offset) { _, entry in
                ListRow(title: entry.team.name, subtitle: entry.qualification) {
                    TeamMark(team: entry.team, matchID: nil, position: 0, size: ListRowMetrics.visual)
                }
            }
        }
    }
}
