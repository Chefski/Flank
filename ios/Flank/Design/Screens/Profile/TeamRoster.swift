//
//  TeamRoster.swift
//  Flank
//
//  Who is on the team, and who came and went.
//

import SwiftUI

// MARK: - Roster

struct TeamRosterView: View {
    let roster: V2TeamGroupedRoster?

    private struct RosterGroup: Identifiable {
        let id: String
        let title: LocalizedStringKey
        let members: [V2TeamRosterMember]
    }

    var body: some View {
        let groups = makeGroups()
        if groups.isEmpty {
            EmptyState(.magnifier, title: "No roster listed")
        } else {
            VStack(alignment: .leading, spacing: Space.section) {
                ForEach(groups) { group in
                    ProfileSection(title: group.title) {
                        ForEach(group.members, id: \.identityKey) { TeamRosterMemberLink(member: $0) }
                    }
                }
            }
        }
    }

    /// vlr.gg's staff heading isn't always recognised by the scraper, so coaches and
    /// analysts can arrive in `active`; their role text moves them to Staff here.
    private func makeGroups() -> [RosterGroup] {
        let active = roster?.active ?? []
        let players = active.filter { !$0.isStaffMember && !$0.isSubstitute }
        let substitutes = active.filter { !$0.isStaffMember && $0.isSubstitute }
        let staff = active.filter(\.isStaffMember) + (roster?.staff ?? [])
        let candidates = [
            RosterGroup(id: "players", title: "Players", members: players),
            RosterGroup(id: "subs", title: "Substitutes", members: substitutes),
            RosterGroup(id: "staff", title: "Staff", members: staff),
            RosterGroup(id: "benched", title: "Benched", members: roster?.benched ?? []),
            RosterGroup(id: "former", title: "Former", members: roster?.former ?? [])
        ]
        return candidates.filter { !$0.members.isEmpty }
    }
}

/// A roster row that opens the member's profile when they have a player ID, staff
/// included (vlr.gg gives coaches and analysts player pages too).
struct TeamRosterMemberLink: View {
    let member: V2TeamRosterMember

    var body: some View {
        if let id = member.id.flatMap(Int.init) {
            NavigationLink {
                PlayerProfileView(playerID: id, name: member.alias)
            } label: {
                row
            }
            .buttonStyle(PressableStyle(.row))
            .accessibilityHint("Opens the player")
        } else {
            row
        }
    }

    private var row: some View {
        ListRow(title: member.alias, subtitle: details) {
            RoundThumb(.person, url: ProfilePicture.real(member.avatar), name: member.alias)
        } trailing: {
            if let flag = countryFlag(member.country) {
                Text(flag)
                    .accessibilityLabel(ProfileText.countryName(member.country) ?? "")
            }
        }
    }

    private var details: String {
        [
            member.isCaptain == true ? String(localized: "Captain") : nil,
            member.role.nilIfBlank.map(ProfileText.sentenceCase)
                ?? (member.isStaff == true ? String(localized: "Staff") : nil),
            tenure,
            member.realName.nilIfBlank
        ]
        .compactMap { $0 }
        .joined(separator: " · ")
    }

    private var tenure: String? {
        let joined = TeamFixtureSchedule.day(from: member.dateJoined)
        let left = TeamFixtureSchedule.day(from: member.dateLeft)
        let format = Date.FormatStyle.dateTime.day().month(.abbreviated).year()
        switch (joined, left) {
        case let (joined?, left?): return "\(joined.formatted(format)) – \(left.formatted(format))"
        case let (joined?, nil): return String(localized: "Joined \(joined.formatted(format))")
        case let (nil, left?): return String(localized: "Left \(left.formatted(format))")
        case (nil, nil): return nil
        }
    }
}

extension V2TeamRosterMember {
    private var lowercasedRole: String { role?.lowercased() ?? "" }

    var isStaffMember: Bool {
        isStaff == true
            || ["coach", "analyst", "manager", "staff", "performance", "psycholog"].contains {
                lowercasedRole.contains($0)
            }
    }

    var isSubstitute: Bool {
        ["sub", "stand-in", "stand in", "inactive", "reserve"].contains { lowercasedRole.contains($0) }
    }
}

// MARK: - Transfers

struct TeamTransfersView: View {
    let transactions: [V2TeamTransaction]

    @State private var showsAll = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    private static let collapsedCount = 25

    private struct Entry: Identifiable {
        let id: Int
        let transaction: V2TeamTransaction
        let day: Date?
    }

    private struct YearGroup: Identifiable {
        let id: String
        let title: String?
        var entries: [Entry]
    }

    var body: some View {
        let entries = transactions.enumerated().map { index, transaction in
            Entry(id: index, transaction: transaction, day: TeamFixtureSchedule.day(from: transaction.date))
        }
        if entries.isEmpty {
            EmptyState(.magnifier, title: "No transfers yet")
        } else {
            LazyVStack(alignment: .leading, spacing: 0) {
                ForEach(groups(for: showsAll ? entries : Array(entries.prefix(Self.collapsedCount)))) { group in
                    if let title = group.title {
                        SectionTitle(title)
                            .padding(.top, group.id == "0" ? 0 : Space.section)
                            .padding(.bottom, 4)
                            .transition(.makingWay(reduceMotion: reduceMotion))
                    }
                    ForEach(group.entries) { entry in
                        TeamTransferRow(transaction: entry.transaction, day: entry.day)
                            .transition(.makingWay(reduceMotion: reduceMotion))
                    }
                }
                if entries.count > Self.collapsedCount {
                    Button(showsAll ? "Show fewer" : "Show all \(entries.count)") {
                        withAnimation(Motion.unless(reduceMotion, Motion.resize(isExpanding: !showsAll))) {
                            showsAll.toggle()
                        }
                    }
                    .buttonStyle(.pillSmallQuiet)
                    .padding(.top, 8)
                }
            }
        }
    }

    /// Groups consecutive entries by year when they are dated; the feed is newest first.
    private func groups(for entries: [Entry]) -> [YearGroup] {
        guard entries.contains(where: { $0.day != nil }) else {
            return [YearGroup(id: "all", title: nil, entries: entries)]
        }
        var result: [YearGroup] = []
        for entry in entries {
            let title = entry.day.map { String(Calendar.current.component(.year, from: $0)) }
                ?? String(localized: "Undated")
            if let last = result.indices.last, result[last].title == title {
                result[last].entries.append(entry)
            } else {
                result.append(YearGroup(id: "\(entry.id)", title: title, entries: [entry]))
            }
        }
        return result
    }
}

private struct TeamTransferRow: View {
    let transaction: V2TeamTransaction
    let day: Date?

    var body: some View {
        if let id = transaction.player?.id.flatMap(Int.init) {
            NavigationLink {
                PlayerProfileView(playerID: id, name: playerName)
            } label: {
                row
            }
            .buttonStyle(PressableStyle(.row))
            .accessibilityHint("Opens the player")
        } else {
            row
        }
    }

    private var row: some View {
        ListRow(title: playerName, subtitle: details) {
            RoundThumb(.person, url: ProfilePicture.real(transaction.player?.avatar), name: playerName)
        } trailing: {
            Text(kind.title)
                .foregroundStyle(kind.isArrival ? Color.positive : Color.inkSoft)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(
            [playerName, kind.title, role, country, day?.formatted(date: .long, time: .omitted)]
                .compactMap { $0 }
                .joined(separator: ", ")
        )
    }

    private var playerName: String {
        transaction.player?.name.nilIfBlank ?? String(localized: "Unknown player")
    }

    /// The year is in the heading above.
    private var details: String {
        [day?.formatted(.dateTime.day().month(.wide)), role, country].compactMap { $0 }.joined(separator: " · ")
    }

    private var country: String? { ProfileText.countryName(transaction.player?.country) }

    /// The scraper can put the reference link where the position belongs; skip URLs.
    private var role: String? {
        guard let role = transaction.role.nilIfBlank,
              !role.lowercased().hasPrefix("http"),
              !role.contains("://") else { return nil }
        return ProfileText.sentenceCase(role)
    }

    private var kind: TeamTransactionKind { TeamTransactionKind(action: transaction.action) }
}

private enum TeamTransactionKind {
    case joined, left, inactive, other(String)

    init(action: String?) {
        let action = action?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() ?? ""
        if action.contains("join") || action.contains("sign") {
            self = .joined
        } else if action.contains("leave") || action.contains("left") || action.contains("release") || action.contains("depart") {
            self = .left
        } else if action.contains("inactive") || action.contains("bench") {
            self = .inactive
        } else {
            self = .other(action.isEmpty ? String(localized: "Move") : action.capitalized)
        }
    }

    var title: String {
        switch self {
        case .joined: String(localized: "Joined")
        case .left: String(localized: "Left")
        case .inactive: String(localized: "Inactive")
        case .other(let text): text
        }
    }

    var isArrival: Bool {
        if case .joined = self { return true }
        return false
    }
}
