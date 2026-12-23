//
//  ProfileParts.swift
//  Flank
//
//  What team and player pages share: the top of the page, event results, finished
//  matches and the facts at the end.
//

import SwiftUI

// MARK: - Pictures

enum ProfilePicture {
    /// Nil for VLR.GG's generic logo and silhouette, so the team's or player's own initial
    /// stands in instead.
    static func real(_ url: String?) -> String? {
        guard let url = url.nilIfBlank,
              !SearchEntity.placeholderImagePaths.contains(where: url.hasSuffix) else { return nil }
        return url
    }
}

// MARK: - Top of the page

/// A big picture, a big name and one grey line.
struct ProfileHero<Picture: View>: View {
    let name: String
    let line: String?
    /// Keeps room for the grey line while it is still to come.
    let isLoading: Bool
    @ViewBuilder let picture: Picture

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            picture
            VStack(alignment: .leading, spacing: 4) {
                // One line for as long as it can: some names are a single long word, which
                // would break in the middle.
                ViewThatFits(in: .horizontal) {
                    Text(name).font(.largeTitle.bold()).lineLimit(1)
                    Text(name).font(.title.bold()).lineLimit(1)
                    Text(name).font(.title.bold())
                        .lineLimit(name.contains(" ") || dynamicTypeSize.isAccessibilitySize ? nil : 1)
                        .minimumScaleFactor(0.6)
                }
                .foregroundStyle(Color.ink)
                .accessibilityAddTraits(.isHeader)
                .detailHeading()
                if line != nil || isLoading {
                    Text(line ?? " ")
                        .font(.callout)
                        .foregroundStyle(Color.inkSoft)
                        .contentTransition(.opacity)
                        .animation(Motion.unless(reduceMotion, Motion.settle), value: line)
                        .accessibilityHidden(line == nil)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.top, 8)
        .padding(.bottom, 24)
    }
}

struct TeamProfileHeader: View {
    let name: String
    var line: String?
    let image: V3Image
    var isLoading = false

    var body: some View {
        ProfileHero(name: name, line: line, isLoading: isLoading) {
            TeamMark(image: image, name: name, size: 96)
        }
    }
}

// MARK: - Sections

/// A titled block of a profile page.
struct ProfileSection<Content: View>: View {
    let title: LocalizedStringKey
    var note: LocalizedStringKey?
    /// Set while the section's results are hidden.
    var showResults: (() -> Void)?
    @ViewBuilder let content: Content

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            SectionTitle(title) {
                if let note { Text(note) }
                if let showResults {
                    SectionAction("Show results") {
                        withAnimation(Motion.unless(reduceMotion, Motion.move), showResults)
                    }
                }
            }
            content
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// One grey sentence where a section has nothing to show.
struct ProfileNothing: View {
    let text: LocalizedStringKey

    init(_ text: LocalizedStringKey) {
        self.text = text
    }

    var body: some View {
        Text(text)
            .font(.callout)
            .foregroundStyle(Color.inkSoft)
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
    }
}

/// The plain facts that close a profile page. Facts without a value are left out.
struct ProfileFacts: View {
    let facts: [(label: LocalizedStringKey, value: String?)]

    var body: some View {
        let known = facts.compactMap { fact in fact.value.nilIfBlank.map { (label: fact.label, value: $0) } }
        if !known.isEmpty {
            VStack(alignment: .leading, spacing: 16) {
                SectionTitle("About")
                InfoList {
                    ForEach(known.indices, id: \.self) { index in
                        InfoRow(label: known[index].label, value: known[index].value)
                    }
                }
            }
        }
    }
}

enum ProfileText {
    /// "Canada" for "ca". Nil for "un", which VLR.GG uses for unknown or international.
    static func countryName(_ code: String?) -> String? {
        guard let code = code.nilIfBlank, code.lowercased() != "un" else { return nil }
        return Locale.current.localizedString(forRegionCode: code.uppercased()) ?? code.uppercased()
    }

    static func sentenceCase(_ text: String) -> String {
        text.prefix(1).uppercased() + text.dropFirst()
    }

    /// "12 Dec", with the year once it is in doubt.
    static func day(_ date: Date, now: Date = .now) -> String {
        let style = Date.FormatStyle.dateTime.day().month(.abbreviated)
        return date.formatted(abs(now.timeIntervalSince(date)) > 180 * 86_400 ? style.year() : style)
    }

    /// "$2.1M" for "$2,050,375", so an amount fits a tile. Anything else stays as it is.
    static func shortMoney(_ amount: String) -> String {
        guard amount.hasPrefix("$"), let dollars = Int(amount.dropFirst().filter { $0 != "," }) else { return amount }
        return "$" + dollars.formatted(.number.notation(.compactName).precision(.significantDigits(1...3)))
    }
}

// MARK: - Event results

/// How the team or player placed in recent events. The rest of what VLR.GG says about
/// each is in a tray.
struct EventResultsSection: View {
    let placements: [V2EventPlacement]

    @State private var open: V2EventPlacement?
    @State private var reveal = PageReveal()
    private static let limit = 4

    var body: some View {
        let isHidden = reveal.hidesResults && !placements.isEmpty
        ProfileSection(title: "Events", showResults: isHidden ? { reveal.show() } : nil) {
            if placements.isEmpty {
                ProfileNothing("No event results yet.")
            } else {
                ForEach(placements.prefix(Self.limit), id: \.identityKey) { placement in
                    Button {
                        open = placement
                    } label: {
                        ListRow(
                            title: EventNameFormatter.cardName(placement.event),
                            // The prize gives the place away.
                            subtitle: isHidden ? placement.year : placement.support,
                            trailing: {
                                if isHidden { HiddenResultMark() } else { Text(placement.shortPlacement ?? "–") }
                            }
                        )
                    }
                    .buttonStyle(PressableStyle(.row))
                    .accessibilityHint(isHidden ? "Shows the result" : "Shows the details")
                }
            }
        }
        .flankTray(item: $open, title: "Event result") { EventResultTray(placement: $0) }
    }
}

private struct EventResultTray: View {
    let placement: V2EventPlacement

    var body: some View {
        VStack(alignment: .leading, spacing: 20) {
            Text(placement.event)
                .font(.title2.weight(.bold))
                .foregroundStyle(Color.ink)
            InfoList {
                InfoRow(label: "Placed", value: placement.shortPlacement ?? "–")
                if let stage = placement.stage { InfoRow(label: "Stage", value: stage) }
                if let prize = placement.prize.nilIfBlank { InfoRow(label: "Prize", value: prize) }
                if let team = placement.team.nilIfBlank { InfoRow(label: "Team", value: team) }
                if let date = placement.date.nilIfBlank { InfoRow(label: "When", value: date) }
            }
        }
        .padding(.top, 4)
    }
}

private extension V2EventPlacement {
    /// The prize, or else the year when the event's own name doesn't say it.
    var support: String? {
        prize.nilIfBlank ?? year
    }

    var year: String? {
        guard let date = date.nilIfBlank, !EventNameFormatter.cardName(event).contains(date) else { return nil }
        return date
    }

    /// "Main Event" for "Main Event – 1st" when that only repeats the placement.
    var stage: String? {
        guard let series = series.nilIfBlank, let place = shortPlacement, series.hasSuffix(" – \(place)") else {
            return series.nilIfBlank
        }
        return String(series.dropLast(place.count + 3)).nilIfBlank
    }

    /// Some results only say it in the series: "Main Event – 1st".
    var shortPlacement: String? {
        placement.nilIfBlank ?? series?.components(separatedBy: " – ").dropFirst().joined(separator: " – ").nilIfBlank
    }
}

// MARK: - Finished matches

/// Recent matches from the side of the team or player whose page this is.
struct RecentMatchesSection: View {
    let matches: [V2ProfileMatch]
    /// Shows every result on the page, whichever match it is from.
    @Binding var reveal: PageReveal

    @State private var showsAll = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    private static let limit = 5

    var body: some View {
        let isHidden = reveal.hidesAny(of: matches)
        ProfileSection(title: "Recent matches", showResults: isHidden ? { reveal.show() } : nil) {
            if matches.isEmpty {
                ProfileNothing("No recent matches.")
            } else {
                // Not lazy: with the page scrolled down, a lazy stack doesn't draw the rows
                // that are left when it closes, and there are only ever fifty.
                VStack(spacing: 0) {
                    ForEach(showsAll ? matches : Array(matches.prefix(Self.limit)), id: \.identityKey) { match in
                        ProfileMatchRow(match: match, hidesResult: reveal.hidesAny(of: [match]))
                            .transition(.makingWay(reduceMotion: reduceMotion))
                    }
                }
                if matches.count > Self.limit {
                    Button(showsAll ? "Show fewer" : "Show all \(matches.count)") {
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
}

extension PageReveal {
    /// Whether any of `matches` still keeps its result to itself.
    func hidesAny(of matches: some Collection<V2ProfileMatch>) -> Bool {
        hidesResults && matches.contains { SpoilerGuard.shared.hidesResult(matchID: $0.numericID) }
    }
}

private struct ProfileMatchRow: View {
    let match: V2ProfileMatch
    let hidesResult: Bool

    var body: some View {
        if let matchID = match.numericID {
            NavigationLink {
                MatchDetailView(matchID: matchID, fallbackURL: match.url)
            } label: {
                row
            }
            .buttonStyle(PressableStyle(.row))
            .accessibilityHint("Opens the match")
        } else {
            row
        }
    }

    private var row: some View {
        ListRow(title: opponent, subtitle: details) {
            TeamMark(
                image: V3Image(url: ProfilePicture.real(match.opponentLogo), lightURL: nil, darkURL: nil),
                name: opponent,
                size: ListRowMetrics.visual
            )
        } trailing: {
            if hidesResult {
                HiddenResultMark()
            } else {
                Text(result)
                    .foregroundStyle(match.outcome == .lost ? Color.inkSoft : Color.ink)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(
            [String(localized: "\(match.team1.name) versus \(opponent)"),
             hidesResult ? String(localized: "result hidden") : result, match.eventLine, day]
                .compactMap(\.nilIfBlank).joined(separator: ", ")
        )
    }

    /// VLR.GG puts the page's own team first, whichever side it played on.
    private var opponent: String { match.team2.name.nilIfBlank ?? String(localized: "TBD") }

    /// The day first: a long event name can lose its end, the day can't.
    private var details: String {
        [day, match.eventName].compactMap(\.nilIfBlank).joined(separator: " · ")
    }

    private var day: String? {
        match.day.map { ProfileText.day($0) }
    }

    private var result: String {
        let score = match.score.nilIfBlank?.replacingOccurrences(of: ":", with: "–")
        guard let score else {
            return match.result.nilIfBlank.map(ProfileText.sentenceCase) ?? "–"
        }
        switch match.outcome {
        case .won: return String(localized: "Won \(score)")
        case .lost: return String(localized: "Lost \(score)")
        case nil: return score
        }
    }
}

extension V2ProfileMatch {
    enum Outcome { case won, lost }

    var outcome: Outcome? {
        switch result?.lowercased() {
        case "win": .won
        case "loss": .lost
        default: nil
        }
    }

    var opponentLogo: String? {
        (listing?.teams?.first { $0.name == team2.name })?.logo.nilIfBlank ?? team2.logo
    }

    /// The flat `event` runs the event and stage together ("RBHG 2026D2").
    var eventName: String? { listing?.event?.name.nilIfBlank ?? event.nilIfBlank }

    var eventLine: String? {
        guard let listed = listing?.event, let name = listed.name.nilIfBlank else { return event.nilIfBlank }
        return [name, listed.stage.nilIfBlank, listed.series.nilIfBlank].compactMap { $0 }.joined(separator: " · ")
    }

    /// The flat `date` can have the time stuck to it ("2026/12/117:20 pm").
    var day: Date? {
        TeamFixtureSchedule.day(from: listing?.display?.date) ?? TeamFixtureSchedule.day(from: date.map { String($0.prefix(10)) })
    }
}
