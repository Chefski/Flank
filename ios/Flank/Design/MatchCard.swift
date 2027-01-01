//
//  MatchCard.swift
//  Flank
//

import SwiftUI

/// The biggest thing on a screen: a match on a quiet card, with a hint of each team's colour
/// on its side. The glow behind it has those colours at full strength. Leads the Matches tab
/// and heads the match page, so the same card can travel between them.
struct MatchCard: View {
    enum Style {
        /// In a list or deck.
        case compact
        /// At the top of the match page.
        case hero
    }

    private let facts: MatchFacts
    private let style: Style
    private let linksTeams: Bool
    private let fillsHeight: Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.matchCardHidesEventName) private var hidesEventName
    @Environment(\.teamLogoDirectory) private var logoDirectory
    @ScaledMetric(relativeTo: .largeTitle) private var compactScoreSize: CGFloat = 52
    @ScaledMetric(relativeTo: .largeTitle) private var heroScoreSize: CGFloat = 64
    /// By position. Nil for a team whose logo is black and white, or not known yet.
    @State private var tints: [Color?]

    /// - Parameters:
    ///   - linksTeams: Makes each known team a link to its page. Don't use it on a card
    ///     that is itself a link.
    ///   - fillsHeight: Takes all the height offered, so stacked cards match.
    init(_ facts: MatchFacts, style: Style = .compact, linksTeams: Bool = false, fillsHeight: Bool = false) {
        let facts = SpoilerGuard.shared.facts(facts)
        self.facts = facts
        self.style = style
        self.linksTeams = linksTeams
        self.fillsHeight = fillsHeight
        // Start in the right colour when the logo was seen before, for a reused card and
        // for the match page a card has just grown into.
        _tints = State(initialValue: (0..<2).map { position in
            let logo = facts.team(at: position)?.image.preferred(for: .dark)
            return MatchCardColor.fill(from: LogoColorSampler.cachedColors(for: logo))
        })
    }

    init(match: V3Match, style: Style = .compact) {
        self.init(MatchFacts(match), style: style)
    }

    init(detail: V3MatchDetail, style: Style = .hero, linksTeams: Bool = true) {
        self.init(MatchFacts(detail), style: style, linksTeams: linksTeams)
    }

    private var lookups: [TeamLogoLookup] {
        (0..<2).map { TeamLogoLookup(team: facts.team(at: $0), matchID: facts.matchID, position: $0) }
    }

    private var isStacked: Bool { dynamicTypeSize.isAccessibilitySize }
    private var markSize: CGFloat { style == .hero ? 72 : 60 }

    var body: some View {
        VStack(spacing: style == .hero ? 24 : 18) {
            header
            Group {
                if isStacked { stackedTeams } else { teams }
            }
            .frame(maxHeight: fillsHeight ? .infinity : nil)
            statusLine
        }
        .padding(.horizontal, 20)
        .padding(.vertical, style == .hero ? 26 : 22)
        .frame(maxWidth: .infinity)
        .foregroundStyle(Color.ink)
        .environment(\.controlFill, Self.markFill)
        .background { surface }
        .clipShape(.rect(cornerRadius: Radius.large, style: .continuous))
        .contentShape(.rect(cornerRadius: Radius.large, style: .continuous))
        .modifier(CardAccessibility(facts: facts, isOneElement: !linksTeams))
        .task(id: lookups) { await updateTints() }
    }

    // MARK: Pieces

    private var header: some View {
        VStack(spacing: 2) {
            Text(facts.eventLine(hidesName: hidesEventName))
                .font(.footnote.weight(.semibold))
                .lineLimit(style == .hero || isStacked ? 2 : 1)
            if style == .hero, let detail = heroDetail {
                Text(detail)
                    .font(.footnote.weight(.medium))
                    .lineLimit(2)
            }
        }
        .multilineTextAlignment(.center)
    }

    /// Where in the event this match sits and how long it can go: worth a line once the
    /// match has its own page.
    private var heroDetail: String? {
        let length = facts.format.map { format in
            guard format.lowercased().hasPrefix("bo"), let maps = Int(format.dropFirst(2)) else { return format }
            return String(localized: "Best of \(maps)")
        }
        return [hidesEventName ? nil : facts.stage, length].compactMap { $0 }.joined(separator: " · ").nilIfBlank
    }

    private var teams: some View {
        // Marks and score share a centre line; a name of two lines only grows downwards.
        HStack(alignment: .markCenter, spacing: 8) {
            linked(position: 0) { teamColumn(position: 0) }
            centre
                .alignmentGuide(.markCenter) { $0[VerticalAlignment.center] }
                .layoutPriority(1)
            linked(position: 1) { teamColumn(position: 1) }
        }
    }

    private func teamColumn(position: Int) -> some View {
        VStack(spacing: 10) {
            mark(position: position, size: markSize)
                .alignmentGuide(.markCenter) { $0[VerticalAlignment.center] }
            // A name that only just misses the line gets smaller rather than breaking.
            ViewThatFits(in: .horizontal) {
                Text(name(position))
                    .font(style == .hero ? .callout.weight(.semibold) : .subheadline.weight(.semibold))
                    .lineLimit(1)
                Text(name(position))
                    .font(style == .hero ? .subheadline.weight(.semibold) : .footnote.weight(.semibold))
                    .lineLimit(1)
                Text(name(position))
                    .font(style == .hero ? .callout.weight(.semibold) : .subheadline.weight(.semibold))
                    .multilineTextAlignment(.center)
                    .lineLimit(2)
                    .minimumScaleFactor(0.8)
            }
        }
        .frame(maxWidth: .infinity)
        .contentShape(.rect)
    }

    /// Large text: a line per team, with its score at the end.
    private var stackedTeams: some View {
        VStack(alignment: .leading, spacing: 14) {
            ForEach(0..<2, id: \.self) { position in
                HStack(spacing: 14) {
                    linked(position: position) {
                        HStack(spacing: 14) {
                            mark(position: position, size: 48)
                            Text(name(position))
                                .font(.headline)
                                .multilineTextAlignment(.leading)
                        }
                        .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                        .contentShape(.rect)
                    }
                    if facts.hasScore {
                        ScoreDigits(value: facts.team(at: position)?.score)
                            .font(.title.weight(.bold))
                            .foregroundStyle(facts.loser == position ? Color.inkSoft : .ink)
                    }
                }
            }
        }
    }

    @ViewBuilder
    private var centre: some View {
        if facts.hasScore {
            ScorePair(
                first: facts.first?.score,
                second: facts.second?.score,
                loser: facts.loser,
                spacing: 6
            )
            .font(.allo(fixedSize: min(style == .hero ? heroScoreSize : compactScoreSize, 84)).weight(.bold))
            .fixedSize()
            .transition(.makingWay(reduceMotion: reduceMotion))
        } else {
            Text("vs")
                .font(.title2.weight(.semibold))
                .transition(.makingWay(reduceMotion: reduceMotion))
        }
    }

    private var statusLine: some View {
        TimelineView(.everyMinute) { context in
            HStack(spacing: 8) {
                if facts.status == .live { LiveDot() }
                Text(facts.statusLine(at: context.date))
                    .font(.subheadline.weight(.semibold))
                    .monospacedDigit()
                    .contentTransition(.numericText())
                    .animation(Motion.unless(reduceMotion, Motion.move), value: facts.statusLine(at: context.date))
                    .multilineTextAlignment(.center)
                if facts.isResultHidden { HiddenResultMark().font(.footnote) }
            }
        }
    }

    private func mark(position: Int, size: CGFloat) -> some View {
        TeamMark(team: facts.team(at: position), matchID: facts.matchID, position: position, size: size)
    }

    private func name(_ position: Int) -> String {
        facts.team(at: position)?.name.nilIfBlank ?? String(localized: "TBD")
    }

    @ViewBuilder
    private func linked(position: Int, @ViewBuilder label: () -> some View) -> some View {
        if linksTeams, let team = facts.team(at: position), let teamID = team.id {
            NavigationLink {
                TeamProfileView(teamID: teamID, name: team.name, logo: team.image.preferred(for: .dark))
            } label: {
                label()
            }
            .buttonStyle(PressableStyle(.card))
            .accessibilityLabel(team.name)
            .accessibilityHint("Opens the team")
        } else {
            label()
        }
    }

    // MARK: Colour

    /// What the logos sit on: a step up from the card in both appearances.
    private static let markFill = Color(uiColor: UIColor { traits in
        traits.userInterfaceStyle == .dark ? UIColor(white: 1, alpha: 0.09) : .white
    })

    /// Opaque, as cards lie on top of each other in a deck. The tints are weak enough for
    /// `inkSoft` to stay readable on them.
    private var surface: some View {
        ZStack {
            Color.surface
            LinearGradient(
                stops: [
                    .init(color: tint(0), location: 0),
                    .init(color: tint(0).opacity(0.25), location: 0.5),
                    .init(color: .clear, location: 0.75)
                ],
                startPoint: .leading,
                endPoint: .trailing
            )
            LinearGradient(
                stops: [
                    .init(color: tint(1), location: 0),
                    .init(color: tint(1).opacity(0.25), location: 0.5),
                    .init(color: .clear, location: 0.75)
                ],
                startPoint: .trailing,
                endPoint: .leading
            )
        }
        .overlay {
            // Sets it apart from the cards behind it, and from the glow.
            RoundedRectangle(cornerRadius: Radius.large, style: .continuous)
                .strokeBorder(Color.ink.opacity(0.07), lineWidth: 1)
        }
        .accessibilityHidden(true)
    }

    private func tint(_ position: Int) -> Color {
        tints[position]?.opacity(colorScheme == .dark ? 0.2 : 0.1) ?? .clear
    }

    private func updateTints() async {
        let lookups = lookups
        async let first = color(of: lookups[0])
        async let second = color(of: lookups[1])
        let new = await [first, second]
        guard !Task.isCancelled, new != tints else { return }
        withAnimation(Motion.unless(reduceMotion, Motion.settle)) { tints = new }
    }

    private func color(of lookup: TeamLogoLookup) async -> Color? {
        var logo = lookup.team?.image.preferred(for: .dark)
            ?? logoDirectory.image(for: lookup.team)?.preferred(for: .dark)
        if logo == nil { logo = await lookup.fetch()?.preferred(for: .dark) }
        return MatchCardColor.fill(from: await LogoColorSampler.colors(for: logo))
    }
}

/// A card in a list is read in one go. With links on it, the teams stay separate and the
/// summary moves to the container.
private struct CardAccessibility: ViewModifier {
    let facts: MatchFacts
    let isOneElement: Bool

    func body(content: Content) -> some View {
        if isOneElement {
            content
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(facts.accessibilityLabel())
        } else {
            content
                .accessibilityElement(children: .contain)
                .accessibilityLabel(facts.accessibilityLabel())
        }
    }
}

private extension VerticalAlignment {
    enum MarkCenter: AlignmentID {
        static func defaultValue(in context: ViewDimensions) -> CGFloat { context[VerticalAlignment.center] }
    }

    static let markCenter = VerticalAlignment(MarkCenter.self)
}

// MARK: - Opening the match

/// A match card that grows into the match page when tapped, and shrinks back into place.
struct MatchCardLink: View {
    let match: V3Match
    var fillsHeight = false

    @Namespace private var namespace

    var body: some View {
        NavigationLink {
            MatchDetailView(match: match)
                .matchCardDestination(id: match.id, in: namespace)
        } label: {
            MatchCard(MatchFacts(match), fillsHeight: fillsHeight)
        }
        .buttonStyle(PressableStyle(.card))
        .matchCardSource(id: match.id, in: namespace)
        .accessibilityHint("Opens the match")
    }
}

extension View {
    /// Marks a match card as the place its match page grows out of.
    func matchCardSource(id: Int, in namespace: Namespace.ID) -> some View {
        zoomSource(id: id, in: namespace, margin: Space.gutter)
    }

    /// Put on the pushed page: it grows out of the card marked with the same `id`.
    func matchCardDestination(id: Int, in namespace: Namespace.ID) -> some View {
        navigationTransition(.zoom(sourceID: id, in: namespace))
    }
}
