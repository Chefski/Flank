//
//  ReplayPlot.swift
//  Flank
//

import SwiftUI

/// Positions of one moment of the round on a quiet square: living players as their agents
/// ringed in the team's colour, deaths as crosses, the current kill as a line from killer
/// to victim, and the spike once planted. Between moments everybody walks to where they
/// are next.
struct ReplayPlot: View {
    let round: ReplayRound
    let eventIndex: Int
    let frame: ReplayFrame

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    /// Keeps markers and names at the edge of the map inside the square.
    private let inset: CGFloat = 30

    var body: some View {
        Color.surface
            .aspectRatio(1, contentMode: .fit)
            .overlay {
                GeometryReader { proxy in
                    let scale = (proxy.size.width - inset * 2) / frame.side
                    ZStack {
                        DotGrid()
                        moment { point in
                            CGPoint(
                                x: inset + (point.x - frame.origin.x) * scale,
                                y: inset + (point.y - frame.origin.y) * scale
                            )
                        }
                        // Another round is another scene: it fades in instead of sending
                        // everybody across the map.
                        .id(round.number)
                        .transition(.makingWay(reduceMotion: reduceMotion))
                    }
                    .environment(\.layoutDirection, .leftToRight)
                }
            }
            .clipShape(.rect(cornerRadius: Radius.large, style: .continuous))
    }

    @ViewBuilder
    private func moment(_ place: @escaping (CGPoint) -> CGPoint) -> some View {
        let events = round.events
        let current = events.indices.contains(eventIndex) ? events[eventIndex] : nil
        let agents = round.agentsByPlayer
        let deaths = events.prefix(eventIndex + 1).enumerated().filter { $0.element.kind == .kill }
        let named = current.map { namedBystanders(in: $0, place: place) } ?? []
        let isVictimAbove = current.map(isVictimAbove) ?? false

        ZStack {
            ForEach(deaths, id: \.offset) { index, death in
                if let point = death.position?.cgPoint {
                    let isCurrent = index == eventIndex
                    DeathMark(
                        color: death.victimSlot.tint,
                        name: isCurrent ? death.victim.nilIfBlank : nil,
                        isCurrent: isCurrent,
                        isNameAbove: isVictimAbove
                    )
                    .geometryGroup()
                    .position(place(point))
                    .zIndex(isCurrent ? 2 : 0)
                    .transition(mark)
                }
            }

            if let current, current.kind == .kill,
               let origin = current.origin?.cgPoint, let victim = current.position?.cgPoint {
                ShotLine(from: place(origin), to: place(victim), color: current.slot.tint)
                    .id(eventIndex)
                    .transition(.opacity)
            }

            if let spike = spikePoint(upTo: eventIndex) {
                SpikeMark()
                    .position(place(spike))
                    .transition(mark)
            }

            ForEach(current?.positions ?? [], id: \.player) { player in
                if let point = player.cgPoint {
                    let isActor = player.player == current?.player
                    PlayerMark(
                        name: isActor || named.contains(player.player) ? player.player : nil,
                        agent: agents[player.player],
                        color: player.slot.tint,
                        isActor: isActor,
                        isNameAbove: isActor && current?.kind == .kill && !isVictimAbove
                    )
                    // A name that appears on the way walks along, instead of waiting where
                    // the player is going.
                    .geometryGroup()
                    .position(place(point))
                    .zIndex(isActor ? 1 : 0)
                    .transition(mark)
                }
            }
        }
        .animation(Motion.unless(reduceMotion, Motion.move), value: eventIndex)
    }

    /// Killer and victim can stand right next to each other. The name of whoever is higher
    /// goes above them and the other one's below, so the two never meet.
    private func isVictimAbove(_ event: ReplayEvent) -> Bool {
        guard let killer = event.positions.first(where: { $0.player == event.player })?.cgPoint ?? event.origin?.cgPoint,
              let victim = event.position?.cgPoint else { return false }
        return victim.y < killer.y
    }

    /// The players whose name fits next to their marker. The two in the current event
    /// always have theirs, so others give way to them, and to every marker.
    private func namedBystanders(in event: ReplayEvent, place: (CGPoint) -> CGPoint) -> Set<String> {
        func label(_ name: String, at center: CGPoint, below: CGFloat) -> CGRect {
            let width = CGFloat(name.count) * 6 + 4
            return CGRect(x: center.x - width / 2, y: center.y + below, width: width, height: 12)
        }
        let players = event.positions.compactMap { player in
            player.cgPoint.map { (name: player.player, center: place($0)) }
        }
        var taken = players.map { CGRect(x: $0.center.x - 13, y: $0.center.y - 13, width: 26, height: 26) }
        if let actor = players.first(where: { $0.name == event.player }) {
            let isAbove = event.kind == .kill && !isVictimAbove(event)
            taken.append(label(actor.name, at: actor.center, below: isAbove ? -28 : 14))
        }
        if event.kind == .kill, let victim = event.victim, let point = event.position?.cgPoint {
            taken.append(label(victim, at: place(point), below: isVictimAbove(event) ? -20 : 8))
        }
        var named: Set<String> = []
        for player in players where player.name != event.player {
            let frame = label(player.name, at: player.center, below: 14)
            guard !taken.contains(where: { $0.intersects(frame) }) else { continue }
            taken.append(frame)
            named.insert(player.name)
        }
        return named
    }

    private var mark: AnyTransition {
        reduceMotion ? .opacity : .scale(scale: 0.4).combined(with: .opacity)
    }

    /// Where the spike lies at `index`: planted at or before it, and either not yet
    /// defused or being defused at this very event.
    private func spikePoint(upTo index: Int) -> CGPoint? {
        var point: CGPoint?
        for (offset, event) in round.events.prefix(index + 1).enumerated() {
            switch event.kind {
            case .plant: point = event.position?.cgPoint
            case .defuse: point = offset == index ? (point ?? event.position?.cgPoint) : nil
            case .kill, .unknown: break
            }
        }
        return point
    }
}

/// A sense of distance, no more: the replay has no picture of the map to draw on.
private struct DotGrid: View {
    var body: some View {
        Canvas { context, size in
            let step = size.width / 9
            for row in 1..<9 {
                for column in 1..<9 {
                    let center = CGPoint(x: step * CGFloat(column), y: step * CGFloat(row))
                    let dot = CGRect(x: center.x - 1.25, y: center.y - 1.25, width: 2.5, height: 2.5)
                    context.fill(Path(ellipseIn: dot), with: .color(.inkFaint))
                }
            }
        }
        .opacity(0.7)
    }
}

// MARK: - Marks

struct PlayerMark: View {
    let name: String?
    let agent: String?
    let color: Color
    var isActor = false
    var isNameAbove = false

    var body: some View {
        AgentIcon(agent: agent, size: 22)
            .environment(\.controlFill, .surfaceStrong)
            .padding(2.5)
            .background(color, in: .circle)
            .padding(isActor ? 2.5 : 0)
            .background {
                if isActor { Circle().strokeBorder(color, lineWidth: 1.5).padding(-1) }
            }
            .scaleEffect(isActor ? 1.12 : 1)
            .overlay(alignment: isNameAbove ? .top : .bottom) {
                if let name { MarkName(name: name, isStrong: isActor).offset(y: isNameAbove ? -13 : 13) }
            }
    }
}

struct DeathMark: View {
    let color: Color
    let name: String?
    var isCurrent = true
    var isNameAbove = false

    var body: some View {
        Image(systemName: "xmark")
            .font(.system(size: 13, weight: .black))
            .foregroundStyle(color)
            .frame(width: 22, height: 22)
            .overlay(alignment: isNameAbove ? .top : .bottom) {
                if let name { MarkName(name: name, isStrong: true).offset(y: isNameAbove ? -11 : 11) }
            }
            .scaleEffect(isCurrent ? 1.15 : 0.8)
            .opacity(isCurrent ? 1 : 0.5)
    }
}

struct SpikeMark: View {
    var body: some View {
        RoundedRectangle(cornerRadius: 4, style: .continuous)
            .fill(Color.live)
            .frame(width: 14, height: 14)
            .rotationEffect(.degrees(45))
            .frame(width: 22, height: 22)
    }
}

/// Fixed size: the plot doesn't grow with the text, and the sentence under it does.
private struct MarkName: View {
    let name: String
    let isStrong: Bool

    var body: some View {
        Text(name)
            .font(.allo(fixedSize: 10).weight(isStrong ? .bold : .medium))
            .foregroundStyle(isStrong ? Color.ink : Color.inkSoft)
            .lineLimit(1)
            .fixedSize()
    }
}

/// Draws itself from the killer to the victim.
private struct ShotLine: View {
    let from: CGPoint
    let to: CGPoint
    let color: Color

    @State private var isDrawn = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        Path { path in
            path.move(to: from)
            path.addLine(to: to)
        }
        .trim(from: 0, to: isDrawn || reduceMotion ? 1 : 0)
        .stroke(color, style: StrokeStyle(lineWidth: 2, lineCap: .round, dash: [1, 6]))
        .onAppear {
            withAnimation(Motion.settle) { isDrawn = true }
        }
    }
}
