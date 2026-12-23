//
//  TeamSchedule.swift
//  Flank
//

import SwiftUI

/// What a team plays next: the first match as a card, the rest as rows by day.
struct TeamScheduleView: View {
    let fixtures: [V2TeamFixture]
    let teamName: String

    /// About as tall as the match card, for the placeholder it replaces.
    static let cardHeight: CGFloat = 202

    /// Light match details by match ID, for exact start times, live status and
    /// spotting matches that have already finished.
    @State private var details: [String: V3MatchDetail] = [:]
    /// Matches whose detail couldn't be had; they make do with the schedule's own words.
    @State private var unavailable: Set<String> = []
    @Namespace private var card

    private struct Day: Identifiable {
        let id: Int
        let date: Date?
        var items: [(index: Int, item: TeamFixtureSchedule.Item)]
    }

    var body: some View {
        let upcoming = TeamFixtureSchedule.upcoming(fixtures)
        let visible = TeamFixtureSchedule.hidingCompleted(upcoming, statuses: details.mapValues(\.status))
        if visible.isEmpty {
            EmptyState(.calendar, title: "Nothing scheduled", message: "New matches show up here.")
        } else {
            VStack(alignment: .leading, spacing: Space.section) {
                if let next = visible.first, hasCard(next.fixture) {
                    nextMatch(next)
                }
                ForEach(days(in: visible)) { day in
                    VStack(alignment: .leading, spacing: 4) {
                        MatchDayHeader(date: day.date)
                        ForEach(day.items, id: \.item.fixture.matchID) { index, item in
                            row(item, index: index)
                        }
                    }
                }
            }
        }
    }

    private func hasCard(_ fixture: V2TeamFixture) -> Bool {
        fixture.numericID != nil && !unavailable.contains(fixture.matchID)
    }

    /// Everything the card doesn't show, split into days.
    private func days(in visible: [TeamFixtureSchedule.Item]) -> [Day] {
        var days: [Day] = []
        for (index, item) in visible.enumerated() where index > 0 || !hasCard(item.fixture) {
            let date = details[item.fixture.matchID]?.startsAt.map { Calendar.current.startOfDay(for: $0) } ?? item.day
            if let last = days.indices.last, days[last].date == date {
                days[last].items.append((index, item))
            } else {
                days.append(Day(id: index, date: date, items: [(index, item)]))
            }
        }
        return days
    }

    // MARK: Pieces

    private func nextMatch(_ item: TeamFixtureSchedule.Item) -> some View {
        Group {
            if let detail = details[item.fixture.matchID] {
                NavigationLink {
                    MatchDetailView(matchID: detail.id, fallbackURL: item.fixture.url)
                        .matchCardDestination(id: detail.id, in: card)
                } label: {
                    MatchCard(detail: detail, style: .compact, linksTeams: false)
                }
                .buttonStyle(PressableStyle(.card))
                .matchCardSource(id: detail.id, in: card)
                .accessibilityHint("Opens the match")
                .transition(.opacity)
            } else {
                SkeletonCard(height: Self.cardHeight)
                    .transition(.opacity)
            }
        }
        .task(id: item.fixture.matchID) { await hydrate(item.fixture) }
    }

    @ViewBuilder
    private func row(_ item: TeamFixtureSchedule.Item, index: Int) -> some View {
        let row = TeamFixtureRow(
            fixture: item.fixture,
            day: item.day,
            teamName: teamName,
            detail: details[item.fixture.matchID]
        )
        let hydrates = TeamFixtureSchedule.shouldHydrate(item, at: index)
        Group {
            if let matchID = item.fixture.numericID {
                NavigationLink {
                    MatchDetailView(matchID: matchID, fallbackURL: item.fixture.url)
                } label: {
                    row
                }
                .buttonStyle(PressableStyle(.row))
                .accessibilityHint("Opens the match")
            } else {
                row
            }
        }
        .task(id: "\(item.fixture.matchID)-\(hydrates)") {
            if hydrates { await hydrate(item.fixture) }
        }
    }

    /// The schedule carries no timezone or status, so some rows read them from the light
    /// match detail (one vlr.gg request), which the repository caches.
    private func hydrate(_ fixture: V2TeamFixture) async {
        guard details[fixture.matchID] == nil, let matchID = fixture.numericID else { return }
        do {
            let result = try await V3MatchDetailRepository.shared.detail(id: matchID, light: true)
            try Task.checkCancellation()
            withAnimation(Motion.settle) { details[fixture.matchID] = result.detail }
        } catch {
            guard !Task.isCancelled else { return }
            unavailable.insert(fixture.matchID)
        }
    }
}

/// An upcoming match from the side of the team whose page this is. The day is in the
/// heading above.
private struct TeamFixtureRow: View {
    let fixture: V2TeamFixture
    let day: Date?
    let teamName: String
    let detail: V3MatchDetail?

    var body: some View {
        // The start and the VoiceOver label count down, so both are redrawn every minute.
        TimelineView(.everyMinute) { context in
            ListRow(title: opponentName, subtitle: eventLine) {
                TeamMark(image: opponentImage, name: opponentName, size: ListRowMetrics.visual)
            } trailing: {
                timing(now: context.date)
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(accessibilityText(now: context.date))
        }
    }

    // MARK: Teams

    /// The team page lists its own team first; the names decide only when it doesn't.
    private var opponentIndex: Int {
        isTeam(fixture.team2.name) && !isTeam(fixture.team1.name) ? 0 : 1
    }

    private func isTeam(_ name: String?) -> Bool {
        guard let name = name.nilIfBlank else { return false }
        return name.compare(teamName, options: [.caseInsensitive, .diacriticInsensitive]) == .orderedSame
    }

    private var fixtureOpponent: V2TeamFixtureTeam {
        opponentIndex == 1 ? fixture.team2 : fixture.team1
    }

    private var detailOpponent: V3TeamRef? {
        guard let detail else { return nil }
        let byName = detail.teams.first { team in
            team.name.compare(fixtureOpponent.name ?? "", options: [.caseInsensitive, .diacriticInsensitive])
                == .orderedSame
        }
        return byName ?? (detail.teams.indices.contains(opponentIndex) ? detail.teams[opponentIndex] : nil)
    }

    private var opponentName: String {
        fixtureOpponent.name.nilIfBlank ?? detailOpponent?.name ?? String(localized: "TBD")
    }

    private var opponentImage: V3Image {
        if let image = detailOpponent?.image, image.preferred(for: .light) != nil { return image }
        return V3Image(url: ProfilePicture.real(fixtureOpponent.logo), lightURL: nil, darkURL: nil)
    }

    private var eventLine: String {
        guard let event = detail?.event else { return fixture.event ?? "" }
        return [EventNameFormatter.cardName(event.name), event.series.nilIfBlank ?? fixture.event.nilIfBlank]
            .compactMap { $0 }
            .joined(separator: " · ")
    }

    // MARK: Timing

    @ViewBuilder
    private func timing(now: Date) -> some View {
        if detail?.status == .live {
            HStack(spacing: 8) {
                LiveDot()
                Text("Live")
            }
        } else if let startsAt = detail?.startsAt {
            let isSoon = startsAt.timeIntervalSince(now) < 3600
            Text(isSoon
                ? TeamFixtureCountdown.text(to: startsAt, now: now)
                : startsAt.formatted(date: .omitted, time: .shortened))
                .foregroundStyle(isSoon ? Color.brandText : Color.ink)
        }
    }

    private func accessibilityText(now: Date) -> String {
        var parts = [String(localized: "Versus \(opponentName)")]
        if !eventLine.isEmpty { parts.append(eventLine) }
        if detail?.status == .live {
            parts.append(String(localized: "Live now"))
        } else if let startsAt = detail?.startsAt {
            parts.append(TeamFixtureCountdown.text(to: startsAt, now: now))
            parts.append(startsAt.formatted(date: .complete, time: .shortened))
        } else if let day {
            parts.append(TeamFixtureCountdown.dayText(for: day))
            parts.append(day.formatted(date: .complete, time: .omitted))
        }
        return parts.joined(separator: ", ")
    }
}
