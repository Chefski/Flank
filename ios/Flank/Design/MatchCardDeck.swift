//
//  MatchCardDeck.swift
//  Flank
//

import SwiftUI
import UIKit

/// Live matches as a stack of cards. Swiping the front card either way tucks it in at the
/// back and the next one steps forward. A single match is just its card.
struct MatchCardDeck: View {
    let matches: [V3Match]
    /// Called with the match in front, at first and after each swipe.
    var onFront: (V3Match.ID) -> Void = { _ in }

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var colorScheme
    @AccessibilityFocusState private var focusedID: Int?
    @State private var width: CGFloat = 0
    /// By ID, not index: refreshes can add and remove matches at any time.
    @State private var frontID: Int?
    @State private var drag: CGFloat = 0
    /// The front card while it is on its way out, still on top.
    @State private var leavingID: Int?
    /// The card that was just swiped away, sliding in behind the others.
    @State private var tuckingID: Int?
    @State private var tuckOffset: CGFloat = 0
    /// 1 when the card is as large as the front one, 0 once it has settled at the back.
    @State private var tuckLift: CGFloat = 0

    /// How far each card behind shows above the one in front of it.
    private static let peek: CGFloat = 11
    private static let visibleBehind = 2
    /// When `Motion.press` has carried a card past the edge of the screen.
    private static let exitTime = Duration.milliseconds(160)

    var body: some View {
        if matches.count > 1 {
            VStack(spacing: 14) {
                stack
                dots
            }
            .sensoryFeedback(.selection, trigger: frontIndex)
            .onChange(of: currentFrontID, initial: true) { _, id in
                if let id { onFront(id) }
            }
            .onChange(of: focusedID) { _, id in
                // VoiceOver reads the cards one by one; show the one being read.
                if let id, id != currentFrontID {
                    withAnimation(Motion.unless(reduceMotion, Motion.move)) { frontID = id }
                }
            }
        } else if let match = matches.first {
            MatchCardLink(match: match)
        }
    }

    private var frontIndex: Int {
        matches.firstIndex { $0.id == frontID } ?? 0
    }

    private var currentFrontID: Int? {
        matches.isEmpty ? nil : matches[frontIndex].id
    }

    private var behindCount: Int {
        min(matches.count - 1, Self.visibleBehind)
    }

    /// 0 at rest, 1 when the front card is far enough out for the next to take its place.
    private var progress: CGFloat {
        width > 0 ? min(abs(drag) / (width * 0.8), 1) : 0
    }

    private var stack: some View {
        ZStack {
            ForEach(Array(matches.enumerated()), id: \.element.id) { index, match in
                card(match, index: index)
            }
        }
        // Every card as tall as the tallest, so none sticks out below.
        .fixedSize(horizontal: false, vertical: true)
        .padding(.top, CGFloat(behindCount) * Self.peek)
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
        .gesture(HorizontalPan(onChange: dragged, onEnd: released))
    }

    private func card(_ match: V3Match, index: Int) -> some View {
        let place = (index - frontIndex + matches.count) % matches.count
        let isFront = place == 0
        // Not once a refresh has brought it to the front again.
        let isTucking = match.id == tuckingID && !isFront
        // How many cards deep it looks. Between whole numbers while the front one moves.
        let depth: CGFloat = if isFront {
            0
        } else if isTucking {
            CGFloat(behindCount) * (1 - tuckLift)
        } else {
            min(max(CGFloat(place) - (reduceMotion ? 0 : progress), 0), CGFloat(behindCount))
        }
        let x = isFront ? drag : isTucking ? tuckOffset : 0

        return MatchCardLink(match: match, fillsHeight: true)
            // Tells neighbours of the same colour apart, with no shadow.
            .overlay {
                Color.black
                    .opacity((colorScheme == .dark ? 0.14 : 0.04) * depth)
                    .clipShape(.rect(cornerRadius: Radius.large, style: .continuous))
                    .allowsHitTesting(false)
            }
            .scaleEffect(1 - 0.07 * depth, anchor: .top)
            .offset(x: x, y: -Self.peek * depth)
            .rotationEffect(.degrees(width > 0 && !reduceMotion ? x / width * 4 : 0), anchor: .bottom)
            .zIndex(isTucking ? -Double(matches.count) : -Double(place))
            .allowsHitTesting(isFront)
            .accessibilityFocused($focusedID, equals: match.id)
            .accessibilitySortPriority(Double(matches.count - index))
            .accessibilityValue("\(index + 1) of \(matches.count)")
    }

    private var dots: some View {
        HStack(spacing: 6) {
            ForEach(matches) { match in
                let isCurrent = match.id == currentFrontID
                Capsule()
                    .fill(isCurrent ? Color.ink : Color.inkFaint)
                    .frame(width: isCurrent ? 18 : 6, height: 6)
            }
        }
        .animation(Motion.unless(reduceMotion, Motion.select), value: currentFrontID)
        .accessibilityHidden(true)
    }

    // MARK: Gesture

    private func dragged(_ translation: CGFloat) {
        // Picked up again before the last card was gone: finish that one first.
        tuckAway()
        var transaction = Transaction()
        // Hands the finger's speed to the spring that takes over on release.
        transaction.tracksVelocity = true
        withTransaction(transaction) { drag = translation }
    }

    private func released(_ translation: CGFloat, velocity: CGFloat) {
        // Where the card would coast to; a short flick counts as much as a long drag.
        let landing = translation + velocity * 0.18
        guard width > 0, abs(landing) > width * 0.35, landing.sign == translation.sign else {
            withAnimation(Motion.unless(reduceMotion, Motion.move)) { drag = 0 }
            return
        }
        guard !reduceMotion else {
            withAnimation(Motion.reduced) {
                advance()
                drag = 0
            }
            return
        }
        let leaving = currentFrontID
        leavingID = leaving
        withAnimation(Motion.press) {
            // Clear of the stack, so changing places in it can't be seen.
            drag = (width + Space.gutter * 2) * (translation < 0 ? -1 : 1)
        }
        // Turns around as soon as it is out of sight. Waiting for the spring to finish
        // leaves a beat where the card seems to be gone.
        Task {
            try? await Task.sleep(for: Self.exitTime)
            if leavingID == leaving { tuckAway() }
        }
    }

    /// Moves the card that left to the back of the stack and slides it in from the side.
    private func tuckAway() {
        guard let leaving = leavingID else { return }
        leavingID = nil
        var instantly = Transaction()
        instantly.disablesAnimations = true
        guard currentFrontID == leaving else {
            // A refresh removed the card on its way out, and the next one is in front.
            withTransaction(instantly) { drag = 0 }
            return
        }
        withTransaction(instantly) {
            tuckingID = currentFrontID
            tuckOffset = drag
            tuckLift = 1
            drag = 0
            advance()
        }
        withAnimation(Motion.move) {
            tuckOffset = 0
            tuckLift = 0
        }
    }

    private func advance() {
        guard !matches.isEmpty else { return }
        frontID = matches[(frontIndex + 1) % matches.count].id
    }
}

/// A pan that only starts sideways, so a list the deck sits in still scrolls when the
/// finger lands on a card. SwiftUI's own `DragGesture` can't tell before it has claimed
/// the touch.
private struct HorizontalPan: UIGestureRecognizerRepresentable {
    let onChange: (CGFloat) -> Void
    let onEnd: (_ translation: CGFloat, _ velocity: CGFloat) -> Void

    func makeCoordinator(converter: CoordinateSpaceConverter) -> Coordinator {
        Coordinator()
    }

    func makeUIGestureRecognizer(context: Context) -> UIPanGestureRecognizer {
        let recognizer = UIPanGestureRecognizer()
        recognizer.maximumNumberOfTouches = 1
        recognizer.delegate = context.coordinator
        return recognizer
    }

    func handleUIGestureRecognizerAction(_ recognizer: UIPanGestureRecognizer, context: Context) {
        let translation = recognizer.translation(in: recognizer.view).x
        switch recognizer.state {
        case .began, .changed:
            onChange(translation)
        case .ended:
            onEnd(translation, recognizer.velocity(in: recognizer.view).x)
        case .cancelled, .failed:
            onEnd(0, 0)
        default:
            break
        }
    }

    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
            guard let pan = gestureRecognizer as? UIPanGestureRecognizer else { return true }
            let velocity = pan.velocity(in: pan.view)
            return abs(velocity.x) > abs(velocity.y)
        }
    }
}
