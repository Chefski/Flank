//
//  ReplayTimeline.swift
//  Flank
//

import SwiftUI

// MARK: - Score

/// The score after the round, which side each team was on, and how the round ended.
struct ReplayScoreHeader: View {
    let round: ReplayRound
    let teamInfo: ReplayTeamInfo

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ScaledMetric(relativeTo: .largeTitle) private var scoreSize: CGFloat = 44

    var body: some View {
        VStack(spacing: 6) {
            HStack(spacing: 12) {
                team(.team1)
                ScorePair(first: round.score.team1, second: round.score.team2, spacing: 4)
                    .font(.allo(fixedSize: min(scoreSize, 68)).weight(.bold))
                    .layoutPriority(1)
                team(.team2)
            }
            Text(outcome)
                .font(.subheadline)
                .foregroundStyle(Color.inkSoft)
                .multilineTextAlignment(.center)
                .contentTransition(reduceMotion ? .opacity : .numericText(value: Double(round.number)))
        }
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityLabel)
        .accessibilityAddTraits(.isHeader)
    }

    private func team(_ slot: ReplayTeamSlot) -> some View {
        VStack(spacing: 2) {
            HStack(spacing: 6) {
                TintDot(position: slot.position)
                Text(teamInfo.tag(slot))
                    .font(.headline)
                    .foregroundStyle(Color.ink)
                    .lineLimit(2)
                    .minimumScaleFactor(0.8)
            }
            if let side = teamInfo.side(slot, in: round) {
                Text(side)
                    .font(.footnote.weight(.medium))
                    .foregroundStyle(Color.inkSoft)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                    .contentTransition(reduceMotion ? .opacity : .numericText())
            }
        }
        .frame(maxWidth: .infinity)
    }

    private var ending: String? {
        RoundWinMethod(round.endReason)?.title
    }

    private var outcome: String {
        let winner = round.winner == .unknown
            ? String(localized: "Round \(round.number)")
            : String(localized: "\(teamInfo.tag(round.winner)) won round \(round.number)")
        return [winner, ending].compactMap { $0 }.joined(separator: " · ")
    }

    private var accessibilityLabel: String {
        var parts = [String(localized: "Round \(round.number)"), round.phase.name]
        parts.append(
            round.winner == .unknown
                ? String(localized: "Winner unknown")
                : String(localized: "\(teamInfo.name(round.winner)) won")
        )
        if let ending { parts.append(ending) }
        for (slot, score) in [(ReplayTeamSlot.team1, round.score.team1), (.team2, round.score.team2)] {
            parts.append("\(teamInfo.name(slot)) \(score.map(String.init) ?? String(localized: "score unavailable"))")
            if let side = teamInfo.side(slot, in: round) { parts.append(side) }
        }
        return parts.joined(separator: ", ")
    }
}

private extension ReplayRound.Phase {
    var name: String {
        switch self {
        case .firstHalf: String(localized: "First half")
        case .secondHalf: String(localized: "Second half")
        case .overtime: String(localized: "Overtime")
        }
    }
}

// MARK: - Rounds

/// Every round as a number in its winner's colour. The picked one is filled.
struct ReplayRoundStrip: View {
    let rounds: [ReplayRound]
    let selection: Int
    let teamInfo: ReplayTeamInfo
    let onSelect: (Int) -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal) {
                HStack(spacing: 6) {
                    ForEach(Array(rounds.enumerated()), id: \.element.number) { index, round in
                        if index > 0, rounds[index - 1].phase != round.phase {
                            // Half-time.
                            Circle()
                                .fill(Color.inkFaint)
                                .frame(width: 4, height: 4)
                                .padding(.horizontal, 4)
                                .accessibilityHidden(true)
                        }
                        chip(round)
                            .id(round.number)
                    }
                }
                .padding(.horizontal, Space.gutter)
            }
            .scrollIndicators(.hidden)
            .scrollClipDisabled()
            .onAppear { proxy.scrollTo(selection, anchor: .center) }
            .onChange(of: selection) {
                withAnimation(Motion.unless(reduceMotion, Motion.move)) {
                    proxy.scrollTo(selection, anchor: .center)
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Rounds")
    }

    private func chip(_ round: ReplayRound) -> some View {
        let isSelected = round.number == selection
        let tint = round.winner.tint
        return Button {
            onSelect(round.number)
        } label: {
            Text(String(round.number))
                .font(.allo(fixedSize: 15).weight(.bold))
                .monospacedDigit()
                .foregroundStyle(isSelected ? Color.onInk : tint)
                .frame(width: 38, height: 38)
                .background { Circle().fill(tint).opacity(isSelected ? 1 : 0.12) }
                .padding(.vertical, 3)
                .animation(Motion.unless(reduceMotion, Motion.select), value: isSelected)
        }
        .buttonStyle(PressableStyle())
        .accessibilityLabel(accessibilityLabel(round))
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }

    private func accessibilityLabel(_ round: ReplayRound) -> String {
        let winner = round.winner == .unknown
            ? String(localized: "winner unknown")
            : String(localized: "won by \(teamInfo.name(round.winner))")
        return [String(localized: "Round \(round.number)"), winner, RoundWinMethod(round.endReason)?.title]
            .compactMap { $0 }
            .joined(separator: ", ")
    }
}

// MARK: - Scrubber

/// The round as a track of its events, coloured by who did it. Tap or drag anywhere on it;
/// the knob springs to the nearest event.
struct ReplayScrubber: View {
    let round: ReplayRound
    @Binding var selection: Int

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var isDragging = false

    private let height: CGFloat = 44
    private let knob: CGFloat = 36

    var body: some View {
        let events = round.events
        GeometryReader { proxy in
            let width = proxy.size.width
            ZStack(alignment: .leading) {
                Capsule(style: .circular)
                    .fill(Color.surface)
                Circle()
                    .fill(events.indices.contains(selection) ? events[selection].slot.tint : Color.ink)
                    .frame(width: knob, height: knob)
                    .scaleEffect(isDragging && !reduceMotion ? 1.12 : 1)
                    .position(x: x(of: selection, in: width), y: height / 2)
                ForEach(events.indices, id: \.self) { index in
                    mark(events[index], isCurrent: index == selection)
                        .position(x: x(of: index, in: width), y: height / 2)
                }
            }
            .contentShape(.capsule)
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { value in
                        isDragging = true
                        let index = index(at: value.location.x, in: width)
                        if index != selection { selection = index }
                    }
                    .onEnded { _ in isDragging = false }
            )
        }
        .frame(height: height)
        .animation(Motion.unless(reduceMotion, Motion.select), value: selection)
        .animation(Motion.unless(reduceMotion, Motion.press), value: isDragging)
        .environment(\.layoutDirection, .leftToRight)
        .accessibilityElement()
        .accessibilityLabel("Round timeline")
        .accessibilityValue("Event \(selection + 1) of \(events.count), \(events.indices.contains(selection) ? ReplayEventText.summary(events[selection]) : "")")
        .accessibilityAdjustableAction { direction in
            switch direction {
            case .increment: selection = min(selection + 1, events.count - 1)
            case .decrement: selection = max(selection - 1, 0)
            @unknown default: break
            }
        }
    }

    private func x(of index: Int, in width: CGFloat) -> CGFloat {
        let count = round.events.count
        guard count > 1 else { return width / 2 }
        let end = height / 2
        return end + CGFloat(index) * (width - end * 2) / CGFloat(count - 1)
    }

    private func index(at x: CGFloat, in width: CGFloat) -> Int {
        let last = round.events.count - 1
        guard last > 0 else { return 0 }
        let end = height / 2
        let step = (width - end * 2) / CGFloat(last)
        return min(max(Int(((x - end) / step).rounded()), 0), last)
    }

    @ViewBuilder
    private func mark(_ event: ReplayEvent, isCurrent: Bool) -> some View {
        let color = isCurrent ? Color.onInk : event.slot.tint
        switch event.kind {
        case .kill, .unknown:
            Circle()
                .fill(color)
                .frame(width: 10, height: 10)
        case .plant, .defuse:
            Image(systemName: event.kind == .plant ? "diamond.fill" : "scissors")
                .font(.system(size: 13, weight: .bold))
                .foregroundStyle(color)
        }
    }
}

// MARK: - What happened

/// The round's kills and spike plays in order. The moment on the map is lit up.
struct ReplayFeed: View {
    let round: ReplayRound
    let teamInfo: ReplayTeamInfo
    /// Nil when there is no map to show moments on.
    let current: Int?
    let onSelect: (Int) -> Void

    @Namespace private var highlight
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let alive = ReplayAliveCounts.after(round)
        let agents = round.agentsByPlayer
        VStack(alignment: .leading, spacing: 4) {
            SectionTitle("What happened")
                .padding(.bottom, 4)
            if round.events.isEmpty {
                Text("No kills or spike events were recorded for this round.")
                    .font(.callout)
                    .foregroundStyle(Color.inkSoft)
            }
            ForEach(Array(round.events.enumerated()), id: \.offset) { index, event in
                let row = ReplayFeedRow(event: event, teamInfo: teamInfo, agents: agents, alive: alive[index])
                    .background {
                        if index == current {
                            RoundedRectangle(cornerRadius: Radius.medium, style: .continuous)
                                .fill(Color.surface)
                                .padding(.horizontal, -12)
                                .matchedGeometryEffect(id: "current", in: highlight)
                        }
                    }
                if current != nil {
                    Button { onSelect(index) } label: { row }
                        .buttonStyle(PressableStyle(.card))
                        .accessibilityAddTraits(index == current ? .isSelected : [])
                        .accessibilityHint("Shows this moment on the map")
                } else {
                    row
                }
            }
        }
        .animation(Motion.unless(reduceMotion, Motion.select), value: current)
    }
}

private struct ReplayFeedRow: View {
    let event: ReplayEvent
    let teamInfo: ReplayTeamInfo
    let agents: [String: String]
    let alive: ReplayAliveCounts.Count

    @ScaledMetric(relativeTo: .footnote) private var timeWidth: CGFloat = 34

    var body: some View {
        HStack(spacing: 12) {
            Text(event.time ?? "–")
                .font(.footnote.monospacedDigit())
                .foregroundStyle(Color.inkSoft)
                .frame(minWidth: timeWidth, alignment: .leading)
            icon
            VStack(alignment: .leading, spacing: 1) {
                headline
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(Color.inkSoft)
                    .multilineTextAlignment(.leading)
                if let detail {
                    Text(detail)
                        .font(.footnote)
                        .foregroundStyle(Color.inkSoft)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if event.kind == .kill {
                Text("\(alive.team1)v\(alive.team2)")
                    .font(.subheadline.weight(.semibold).monospacedDigit())
                    .foregroundStyle(Color.ink)
            }
        }
        .padding(.vertical, 8)
        .frame(minHeight: 52)
        .contentShape(.rect)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(spokenLabel)
    }

    @ViewBuilder
    private var icon: some View {
        switch event.kind {
        case .kill where !event.isSpikeKill:
            AgentIcon(agent: event.player.flatMap { agents[$0] }, size: 32)
        case .kill: symbol("flame.fill")
        case .plant: symbol("diamond.fill")
        case .defuse: symbol("scissors")
        case .unknown: symbol("circle.fill")
        }
    }

    private func symbol(_ name: String) -> some View {
        Image(systemName: name)
            .font(.system(size: 13, weight: .bold))
            .foregroundStyle(Color.onInk)
            .frame(width: 32, height: 32)
            .background(event.slot.tint, in: .circle)
    }

    private var headline: Text {
        let actor = Text(ReplayEventText.actor(event)).foregroundStyle(event.slot.tint)
        let victim = Text(ReplayEventText.victim(event)).foregroundStyle(event.victimSlot.tint)
        return switch event.kind {
        case .kill where event.isSpikeKill: Text("Spike killed \(victim)")
        case .kill: Text("\(actor) killed \(victim)")
        case .plant: event.site.nilIfBlank.map { Text("\(actor) planted on \($0)") } ?? Text("\(actor) planted")
        case .defuse: event.site.nilIfBlank.map { Text("\(actor) defused on \($0)") } ?? Text("\(actor) defused")
        case .unknown: Text("Round event")
        }
    }

    private var detail: String? {
        guard event.kind == .kill else { return nil }
        return [
            event.isSpikeKill ? nil : event.source.nilIfBlank,
            event.headshot == true ? String(localized: "headshot") : nil,
            event.victim.flatMap { agents[$0] }.map { String(localized: "\($0.capitalized) down") }
        ]
        .compactMap { $0 }
        .joined(separator: " · ")
        .nilIfBlank
    }

    private var spokenLabel: String {
        let label = ReplayEventText.spoken(event, teamInfo: teamInfo)
        guard event.kind == .kill else { return label }
        return String(localized: "\(label). \(alive.team1) versus \(alive.team2) left")
    }
}
