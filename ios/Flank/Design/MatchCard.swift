//
//  MatchCard.swift
//  Flank
//

import SwiftUI

/// The one bold thing on a screen: a match on a flat card in a team's colour. Leads the
/// Matches tab and heads the match page, so the same card can travel between them.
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
    @Environment(\.matchCardHidesEventName) private var hidesEventName
    @Environment(\.teamLogoDirectory) private var logoDirectory
    @ScaledMetric(relativeTo: .largeTitle) private var compactScoreSize: CGFloat = 52
    @ScaledMetric(relativeTo: .largeTitle) private var heroScoreSize: CGFloat = 64
    @State private var fill: Color?
    @State private var leaderLogo: String?
    /// The colour and logo were picked while the result was showing, so they may be the
    /// winner's.
    @State private var isColorSpoiler: Bool

    /// - Parameters:
    ///   - linksTeams: Makes each known team a link to its page. Don't use it on a card
    ///     that is itself a link.
    ///   - fillsHeight: Takes all the height offered, so stacked cards match.
    init(_ facts: MatchFacts, style: Style = .compact, linksTeams: Bool = false, fillsHeight: Bool = false) {
        // Before anything is worked out from it: the card's colour follows whoever is ahead.
        let facts = SpoilerGuard.shared.facts(facts)
        self.facts = facts
        self.style = style
        self.linksTeams = linksTeams
        self.fillsHeight = fillsHeight
        // Start in the right colour when the logo was seen before, for a reused card and
        // for the match page a card has just grown into.
        let logo = facts.team(at: facts.leader)?.image.preferred(for: .dark)
        _leaderLogo = State(initialValue: logo)
        _isColorSpoiler = State(initialValue: !facts.isResultHidden)
        _fill = State(initialValue: MatchCardColor.fill(from: LogoColorSampler.cachedColors(for: logo)))
    }

    init(match: V3Match, style: Style = .compact) {
        self.init(MatchFacts(match), style: style)
    }

    init(detail: V3MatchDetail, style: Style = .hero, linksTeams: Bool = true) {
        self.init(MatchFacts(detail), style: style, linksTeams: linksTeams)
    }

    private var leader: TeamLogoLookup {
        TeamLogoLookup(team: facts.team(at: facts.leader), matchID: facts.matchID, position: facts.leader)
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
        .foregroundStyle(.white)
        .background { surface }
        .clipShape(.rect(cornerRadius: Radius.large, style: .continuous))
        .contentShape(.rect(cornerRadius: Radius.large, style: .continuous))
        .modifier(CardAccessibility(facts: facts, isOneElement: !linksTeams))
        .task(id: ColorSource(leader: leader, isResultHidden: facts.isResultHidden)) { await updateColor() }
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
                            .foregroundStyle(facts.loser == position ? Self.soft : .white)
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
                color: .white,
                softColor: Self.soft,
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
                if facts.status == .live { LiveDot(color: .white) }
                Text(facts.statusLine(at: context.date))
                    .font(.subheadline.weight(.semibold))
                    .monospacedDigit()
                    .contentTransition(.numericText())
                    .animation(Motion.unless(reduceMotion, Motion.move), value: facts.statusLine(at: context.date))
                    .multilineTextAlignment(.center)
                if facts.isResultHidden { HiddenResultMark(color: Self.soft).font(.footnote) }
            }
        }
    }

    private func mark(position: Int, size: CGFloat) -> some View {
        TeamMark(team: facts.team(at: position), matchID: facts.matchID, position: position, size: size, plate: .white)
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

    /// White at the lowest strength that keeps large digits at 3:1 on any card colour.
    private static let soft = Color.white.opacity(0.72)

    private struct ColorSource: Equatable {
        let leader: TeamLogoLookup
        let isResultHidden: Bool
    }

    private var surface: some View {
        // Turning spoiler-free mode on must not leave the winner's colour up until the
        // other one is found.
        let isStale = facts.isResultHidden && isColorSpoiler
        let fill = isStale ? nil : self.fill
        let leaderLogo = isStale ? nil : self.leaderLogo
        return ZStack {
            fill ?? MatchCardColor.neutral
            // The team's own logo, far too big, as a watermark. Darker than the card, never
            // lighter, so it can't cost the text any contrast.
            if let url = VLRAPI.imageURL(from: leaderLogo) {
                RemoteImage(url) { phase in
                    phase.image?
                        .renderingMode(.template)
                        .resizable()
                        .scaledToFit()
                        .foregroundStyle(fill == nil ? .white.opacity(0.04) : .black.opacity(0.065))
                }
                .frame(width: 320, height: 320)
                .rotationEffect(.degrees(-12))
                .offset(x: facts.leader == 0 ? -120 : 120, y: 40)
            }
        }
        .accessibilityHidden(true)
    }

    private func updateColor() async {
        var logo = leader.team?.image.preferred(for: .dark)
            ?? logoDirectory.image(for: leader.team)?.preferred(for: .dark)
        if logo == nil { logo = await leader.fetch()?.preferred(for: .dark) }
        let color = MatchCardColor.fill(from: await LogoColorSampler.colors(for: logo))
        guard !Task.isCancelled else { return }
        let isSpoiler = !facts.isResultHidden
        guard color != fill || logo != leaderLogo || isSpoiler != isColorSpoiler else { return }
        withAnimation(Motion.unless(reduceMotion, Motion.settle)) {
            fill = color
            leaderLogo = logo
            isColorSpoiler = isSpoiler
        }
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
