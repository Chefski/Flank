//
//  RankingsPodium.swift
//  Flank
//

import SwiftUI

/// The best three teams of a region standing on steps, number one in its own colour.
///
/// The steps wait low while a region loads, spring up under their teams when it arrives,
/// and duck before the next three come up.
struct RankingsPodium: View {
    /// Best first. Nil while they load.
    private let teams: [Rankings]?
    /// Outlives this view, so coming back to a podium that has already sprung up finds it
    /// standing instead of watching it again.
    @Binding private var seen: [String]

    @State private var shown: [Rankings]
    @State private var next: [Rankings] = []
    @State private var raised: Set<Int>
    @State private var color: Color?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    init(teams: [Rankings]?, seen: Binding<[String]>) {
        self.teams = teams
        _seen = seen
        let teams = teams ?? []
        let isStanding = !teams.isEmpty && teams.map(\.rowID) == seen.wrappedValue
        _shown = State(initialValue: isStanding ? teams : [])
        _raised = State(initialValue: isStanding ? Set(teams.indices) : [])
        _color = State(initialValue: isStanding ? Self.sampledColor(for: teams.first) : nil)
    }

    /// Second, first, third: the order they stand in.
    private static let places = [1, 0, 2]
    private static let stepHeights: [CGFloat] = [104, 72, 48]
    private static let markSizes: [CGFloat] = [92, 72, 64]
    /// What shows of a step that is waiting.
    private static let lowHeight: CGFloat = 24

    var body: some View {
        HStack(alignment: .bottom, spacing: 8) {
            ForEach(Self.places, id: \.self) { place in
                column(place)
            }
        }
        .onChange(of: teams, initial: true) { update() }
        .task(id: shown.first?.rowID) { await sampleColor() }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(teams == nil ? Text("Loading") : Text("Top three"))
    }

    // MARK: Drawing

    @ViewBuilder
    private func column(_ place: Int) -> some View {
        if let team = shown.indices.contains(place) ? shown[place] : nil {
            NavigationLink {
                RankedTeamProfileView(team: team)
            } label: {
                standing(place, team: team)
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel(team.accessibilitySummary)
            }
            .buttonStyle(PressableStyle(.card))
            .accessibilityHint("Opens the team")
            .accessibilitySortPriority(Double(3 - place))
        } else {
            // Same view, no team: keeps the height, so rows below don't jump on arrival.
            standing(place, team: nil)
                .accessibilityHidden(true)
        }
    }

    private func standing(_ place: Int, team: Rankings?) -> some View {
        let isUp = raised.contains(place)
        let height = Self.stepHeights[place]
        let drop = isUp || reduceMotion ? 0 : height - Self.lowHeight
        return VStack(spacing: 12) {
            VStack(spacing: 2) {
                TeamMark(image: team?.image ?? .emptyValue, name: team?.team, size: Self.markSizes[place])
                    .padding(.bottom, 6)
                Text(team?.team ?? " ")
                    .font(place == 0 ? .headline : .subheadline.weight(.bold))
                    .foregroundStyle(Color.ink)
                    .lineLimit(2)
                    .minimumScaleFactor(0.8)
                Text(team?.record ?? " ")
                    .font(.subheadline.monospacedDigit())
                    .foregroundStyle(Color.inkSoft)
                    .lineLimit(1)
            }
            .multilineTextAlignment(.center)
            .scaleEffect(isUp || reduceMotion ? 1 : 0.4, anchor: .bottom)
            .opacity(isUp ? 1 : 0)
            .overlay(alignment: .bottom) {
                if team == nil, teams == nil { placeholder(place).transition(.opacity) }
            }
            .offset(y: drop)

            Color.clear
                .frame(height: height)
                .overlay(alignment: .bottom) {
                    step(place, rank: team?.rank, isUp: isUp)
                        .frame(height: height - drop)
                }
        }
        .frame(maxWidth: .infinity)
        .contentShape(.rect)
    }

    /// Someone yet to be known, waiting on a low step.
    private func placeholder(_ place: Int) -> some View {
        VStack(spacing: 14) {
            Circle()
                .frame(width: Self.markSizes[place], height: Self.markSizes[place])
            Capsule()
                .frame(width: 64, height: 14)
        }
        .foregroundStyle(Color.surfaceStrong)
        .padding(.bottom, 12)
        .skeletonGroup()
    }

    private func step(_ place: Int, rank: String?, isUp: Bool) -> some View {
        let isColored = place == 0 && color != nil && isUp
        return RoundedRectangle(cornerRadius: Radius.medium, style: .continuous)
            .fill(Color.surface)
            .overlay {
                RoundedRectangle(cornerRadius: Radius.medium, style: .continuous)
                    .fill(color ?? .surface)
                    .opacity(isColored ? 1 : 0)
            }
            .overlay(alignment: .top) {
                Text(rank ?? "")
                    .font(.allo(fixedSize: place == 0 ? 40 : 26).weight(.bold))
                    .foregroundStyle(isColored ? Color.white : Color.inkSoft)
                    .padding(.top, place == 0 ? 14 : 10)
                    .opacity(isUp ? 1 : 0)
            }
    }

    // MARK: Moving

    private func update() {
        next = teams ?? []
        guard next.map(\.rowID) != shown.map(\.rowID) else {
            // The same three with fresher records.
            shown = next
            return
        }
        guard !raised.isEmpty else {
            raise()
            return
        }
        // Down first, so nobody's logo changes while they are standing there.
        withAnimation(Motion.unless(reduceMotion, Motion.press), completionCriteria: .logicallyComplete) {
            raised = []
        } completion: {
            raise()
        }
    }

    private func raise() {
        withAnimation(Motion.reduced) { shown = next }
        color = Self.sampledColor(for: shown.first)
        seen = shown.map(\.rowID)
        // Third, second, then the winner.
        for place in shown.prefix(3).indices.reversed() {
            let delay = Double(shown.count - 1 - place) * 0.09
            withAnimation(Motion.unless(reduceMotion, Motion.pop).delay(reduceMotion ? 0 : delay)) {
                _ = raised.insert(place)
            }
        }
    }

    // MARK: Colour

    private static func sampledColor(for team: Rankings?) -> Color? {
        guard let colors = LogoColorSampler.cachedColors(for: team?.image.preferred(for: .dark)) else { return nil }
        return MatchCardColor.fill(from: colors) ?? MatchCardColor.neutral
    }

    private func sampleColor() async {
        guard let team = shown.first, color == nil else { return }
        let colors = await LogoColorSampler.colors(for: team.image.preferred(for: .dark))
        guard !Task.isCancelled else { return }
        withAnimation(Motion.unless(reduceMotion, Motion.settle)) {
            color = MatchCardColor.fill(from: colors) ?? MatchCardColor.neutral
        }
    }
}
