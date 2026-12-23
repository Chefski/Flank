//
//  EventStages.swift
//  Flank
//
//  Groups, season tables and brackets of one stage.
//

import SwiftUI

struct EventStageContent: View {
    let detail: V3EventDetail
    let open: (EventStanding) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: Space.section) {
            if !detail.hasStageContent {
                EmptyState(
                    .trophy,
                    title: "No standings or bracket yet",
                    message: "VLR.GG hasn’t published groups or a bracket for this stage."
                )
                .padding(.horizontal, Space.gutter)
            }

            ForEach(Array(EventStandings.tables(in: detail).enumerated()), id: \.offset) { _, table in
                EventStandingsTable(table: table, open: open)
                    .padding(.horizontal, Space.gutter)
            }

            ForEach(EventBracketBlock.blocks(of: detail.brackets)) { block in
                EventBracketView(block: block)
            }
        }
    }
}

/// The stages to choose from, with their dates.
struct EventStageOptions: View {
    let stages: [V3EventStage]
    let current: String?
    let choose: (String) -> Void

    var body: some View {
        VStack(spacing: 0) {
            ForEach(stages) { stage in
                OptionRow(
                    title: stage.name,
                    subtitle: stage.dateText.nilIfBlank,
                    isSelected: stage.slug != nil && stage.slug == current
                ) {
                    if let slug = stage.slug { choose(slug) }
                }
                .disabled(stage.slug == nil)
            }
        }
    }
}

// MARK: - Standings

/// One team's line in a group or season table: a headline number, and the rest for later.
struct EventStanding {
    struct Fact {
        let label: String
        let value: String
    }

    let rank: String?
    let name: String
    let team: V3TeamRef?
    let state: V3EventGroupTeamState
    /// The number in the table's one column.
    let value: String
    let facts: [Fact]
    let accessibilityLabel: String
}

/// A group or season table, whichever way the API described it.
struct EventStandings {
    let title: String
    /// What the one column of numbers is, "W–L".
    let valueTitle: String
    let rows: [EventStanding]

    /// Round-robin stages come twice, as a group and as a plain table. The group knows
    /// more, so the table only fills in the columns the group doesn't have.
    static func tables(in detail: V3EventDetail) -> [EventStandings] {
        var tables = detail.standings.filter { !$0.rows.isEmpty }
        let groups = detail.groups.filter { !$0.teams.isEmpty }.map { group in
            let twin = tables.firstIndex { isSame($0, as: group) }.map { tables.remove(at: $0) }
            return EventStandings(group: group, twin: twin)
        }
        let known = detail.groups.flatMap(\.teams).map(\.team)
            + detail.teams.map(\.team)
            + detail.prizes.compactMap(\.team)
        return groups + tables.map { EventStandings(table: $0, known: known) }
    }

    private static func isSame(_ table: V3EventStandingTable, as group: V3EventGroup) -> Bool {
        let names = Set(table.rows.compactMap { key(cell($0, nameColumn(table))) })
        return !names.isEmpty && names == Set(group.teams.compactMap { key($0.team.name) })
    }

    // MARK: From a group

    private init(group: V3EventGroup, twin: V3EventStandingTable?) {
        // Hidden when no row has a series record, e.g. against an API that couldn't read it.
        let showsSeries = group.teams.contains { $0.standing.series != nil }
        title = group.displayName ?? String(localized: "Standings")
        valueTitle = showsSeries ? String(localized: "W–L") : String(localized: "Maps")
        rows = group.teams.map { row in
            let standing = row.standing
            var facts: [EventStanding.Fact] = []
            func add(_ label: String, _ value: String?) {
                if let value { facts.append(.init(label: label, value: value)) }
            }
            switch row.state {
            case .advanced: add(String(localized: "Status"), String(localized: "Advanced"))
            case .eliminated: add(String(localized: "Status"), String(localized: "Eliminated"))
            case .active, .unknown: break
            }
            add(String(localized: "Matches"), standing.series.map(Self.text))
            add(String(localized: "Maps"), standing.maps.map(Self.text))
            if !row.isShiftedLegacyRow, let won = row.roundsWon, let lost = row.roundsLost {
                add(String(localized: "Rounds"), "\(won)–\(lost)")
            }
            add(String(localized: "Round difference"), standing.roundDifferential.map(Self.signed))
            if let twin, let cells = twin.rows.first(where: {
                Self.key(Self.cell($0, Self.nameColumn(twin))) == Self.key(row.team.name)
            }) {
                for (index, column) in twin.columns.enumerated() where !Self.groupColumns.contains(column.lowercased()) {
                    add(column == "T" ? String(localized: "Ties") : column, Self.cell(cells, index))
                }
            }
            return EventStanding(
                rank: String(row.rank),
                name: row.team.name,
                team: row.team,
                state: row.state,
                value: (showsSeries ? standing.series : standing.maps).map(Self.text) ?? "–",
                facts: facts,
                accessibilityLabel: Self.accessibilityLabel(row)
            )
        }
    }

    /// Table columns that repeat what a group row already says.
    private static let groupColumns: Set<String> = ["team", "w", "l", "map", "rnd", "δ", "#"]

    private static func accessibilityLabel(_ row: V3EventGroupTeam) -> String {
        let standing = row.standing
        var parts = ["\(row.rank)", row.team.name]
        if let series = standing.series {
            parts.append(String(localized: "\(series.won) wins, \(series.lost) losses"))
        }
        if let maps = standing.maps {
            parts.append(String(localized: "maps \(maps.won) to \(maps.lost)"))
        }
        if let diff = standing.roundDifferential {
            parts.append(String(localized: "round difference \(signed(diff))"))
        }
        switch row.state {
        case .advanced: parts.append(String(localized: "advanced"))
        case .eliminated: parts.append(String(localized: "eliminated"))
        case .active, .unknown: break
        }
        return parts.joined(separator: ", ")
    }

    // MARK: From a plain table

    /// The columns are whatever VLR.GG printed, so the headline is points when there are
    /// any, then wins and losses, then the last column.
    private init(table: V3EventStandingTable, known: [V3TeamRef]) {
        let columns = table.columns.map { $0.lowercased() }
        let name = Self.nameColumn(table)
        let points = columns.firstIndex { ["pts", "points", "pt"].contains($0) }
        let wins = columns.firstIndex(of: "w")
        let losses = columns.firstIndex(of: "l")
        let last = columns.indices.last { $0 != name }

        title = table.stage.nilIfBlank ?? String(localized: "Standings")
        valueTitle = if let points {
            table.columns[points]
        } else if wins != nil, losses != nil {
            String(localized: "W–L")
        } else {
            last.map { table.columns[$0] } ?? ""
        }
        rows = table.rows.map { row in
            let team = Self.cell(row, name) ?? "–"
            let value = if let points {
                Self.cell(row, points)
            } else if let wins, let losses {
                "\(Self.cell(row, wins) ?? "–")–\(Self.cell(row, losses) ?? "–")"
            } else {
                last.flatMap { Self.cell(row, $0) }
            }
            let facts = table.columns.enumerated().compactMap { index, column in
                index == name ? nil : EventStanding.Fact(label: column, value: Self.cell(row, index) ?? "–")
            }
            return EventStanding(
                rank: columns.firstIndex(of: "#").flatMap { Self.cell(row, $0) },
                name: team,
                team: known.first { Self.key($0.name) == Self.key(team) },
                state: .unknown,
                value: value ?? "–",
                facts: facts,
                accessibilityLabel: ([team] + facts.map { "\($0.label) \($0.value)" }).joined(separator: ", ")
            )
        }
    }

    private static func nameColumn(_ table: V3EventStandingTable) -> Int {
        table.columns.firstIndex { $0.caseInsensitiveCompare("team") == .orderedSame } ?? 0
    }

    private static func cell(_ row: [String?], _ index: Int) -> String? {
        row.indices.contains(index) ? row[index].nilIfBlank : nil
    }

    private static func key(_ name: String?) -> String? {
        name.nilIfBlank?.folding(options: [.caseInsensitive, .diacriticInsensitive], locale: nil)
    }

    private static func text(_ record: V3EventGroupTeam.Record) -> String {
        "\(record.won)–\(record.lost)"
    }

    private static func signed(_ value: Int) -> String {
        value > 0 ? "+\(value)" : "\(value)"
    }
}

/// Teams from first to last with one number each. A tap shows a team's other numbers.
struct EventStandingsTable: View {
    let table: EventStandings
    let open: (EventStanding) -> Void

    @ScaledMetric(relativeTo: .body) private var rankWidth: CGFloat = 20
    @ScaledMetric(relativeTo: .body) private var markSize: CGFloat = 36

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            SectionTitle(table.title, trailing: table.valueTitle)
                .padding(.bottom, 6)
            ForEach(Array(table.rows.enumerated()), id: \.offset) { _, row in
                Button { open(row) } label: { label(row) }
                    .buttonStyle(PressableStyle(.row))
                    .accessibilityLabel(row.accessibilityLabel)
                    .accessibilityHint("Shows all numbers")
            }
        }
    }

    private func label(_ row: EventStanding) -> some View {
        HStack(spacing: 12) {
            if let rank = row.rank {
                Text(rank)
                    .font(.body.weight(.semibold).monospacedDigit())
                    .foregroundStyle(row.state == .advanced ? Color.positive : Color.inkSoft)
                    .frame(minWidth: rankWidth, alignment: .leading)
            }
            TeamMark(team: row.team, matchID: nil, position: 0, size: min(markSize, 52))
                .opacity(row.state == .eliminated ? 0.5 : 1)
            Text(row.name)
                .font(ListRowMetrics.titleFont)
                .foregroundStyle(row.state == .eliminated ? Color.inkSoft : Color.ink)
                .multilineTextAlignment(.leading)
                .lineLimit(2)
                .frame(maxWidth: .infinity, alignment: .leading)
            Text(row.value)
                .font(.body.weight(.semibold).monospacedDigit())
                .foregroundStyle(row.state == .eliminated ? Color.inkSoft : Color.ink)
                .lineLimit(1)
                .layoutPriority(1)
        }
        .padding(.vertical, 9)
        .contentShape(.rect)
    }
}

/// The tray behind a standings row.
struct EventStandingFacts: View {
    let standing: EventStanding
    let open: (EventRoute) -> Void

    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        VStack(spacing: 24) {
            InfoList {
                ForEach(Array(standing.facts.enumerated()), id: \.offset) { _, fact in
                    InfoRow(label: fact.label, value: fact.value)
                }
            }
            if let team = standing.team, let teamID = team.id {
                Button("Open team") {
                    open(.team(id: teamID, name: team.name, logo: team.image.preferred(for: colorScheme)))
                }
                .buttonStyle(.pill)
            }
        }
        .padding(.top, 4)
    }
}
