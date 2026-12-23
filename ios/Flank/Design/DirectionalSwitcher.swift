//
//  DirectionalSwitcher.swift
//  Flank
//

import SwiftUI
import Synchronization

/// Shows the content for the selected tab. On a change, the new content slides in a short
/// way from the side its tab is on, and the old content leaves towards the other.
///
/// Its height glides from the old content's to the new one's, so it can sit in a scroll
/// view, lazy or not, with things below it. Content is rebuilt on each switch: keep anything that has to survive
/// (loaded data, filters) outside it.
struct DirectionalSwitcher<Value: Hashable, Content: View>: View {
    private let selection: Value
    private let order: [Value]
    private let content: (Value) -> Content

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var course = SwitchCourse<Value>()

    /// - Parameter order: The values as the tabs show them, leading to trailing.
    init(selection: Value, order: [Value], @ViewBuilder content: @escaping (Value) -> Content) {
        self.selection = selection
        self.order = order
        self.content = content
    }

    var body: some View {
        course.head(to: selection) { previous in
            (order.firstIndex(of: selection) ?? 0) >= (order.firstIndex(of: previous) ?? 0)
        }
        return ZStack(alignment: .top) {
            content(selection)
                .frame(maxWidth: .infinity, alignment: .top)
                .id(selection)
                .transition(DirectionalTransition(course: course, travel: reduceMotion ? 0 : 36))
        }
        .animation(Motion.unless(reduceMotion, Motion.move), value: selection)
    }
}

/// Which way the current switch is going.
///
/// A class because the leaving view keeps the transition it was last drawn with, which
/// was made before anyone knew where the switch would go. Reading it from here when the
/// transition runs gives both views the same answer.
final class SwitchCourse<Value: Hashable> {
    private(set) var isForward = true
    fileprivate let height = SwitchHeight()
    private var current: Value?

    /// Call while drawing the new value. Repeat calls for the same value do nothing.
    func head(to value: Value, isForward: (_ previous: Value) -> Bool) {
        if let current, current != value {
            self.isForward = isForward(current)
            height.beginChange()
        }
        current = value
    }
}

/// Tell `course` about each change before the views change.
struct DirectionalTransition<Value: Hashable>: Transition {
    let course: SwitchCourse<Value>
    let travel: CGFloat
    /// Takes the new content's height at once instead of gliding to it, for a container
    /// that animates its own size.
    var snapsHeight = false

    @Environment(\.layoutDirection) private var layoutDirection

    func body(content: Content, phase: TransitionPhase) -> some View {
        ArrivalLayout(progress: phase == .willAppear && !snapsHeight ? 0 : 1, height: course.height) {
            content
        }
        .offset(x: offset(for: phase))
        // The old content clears out ahead of the move, so the two are never both
        // readable on top of each other.
        .animation(phase == .didDisappear ? Motion.press : Motion.move.delay(0.05)) { view in
            view.opacity(phase.isIdentity ? 1 : 0)
        }
        .allowsHitTesting(phase != .didDisappear)
        .accessibilityHidden(phase == .didDisappear)
    }

    private func offset(for phase: TransitionPhase) -> CGFloat {
        let side = (course.isForward ? travel : -travel) * (layoutDirection == .rightToLeft ? -1 : 1)
        return switch phase {
        case .willAppear: side
        case .identity: 0
        case .didDisappear: -side
        }
    }
}

/// The height on screen, and the one the current switch started from.
private final class SwitchHeight: Sendable {
    private let heights = Mutex((current: CGFloat(0), start: CGFloat(0)))

    var start: CGFloat { heights.withLock { $0.start } }

    func beginChange() {
        heights.withLock { $0.start = $0.current }
    }

    func update(_ height: CGFloat) {
        heights.withLock { $0.current = height }
    }
}

/// Draws its content at full size, while the height it claims glides from the previous
/// content's to its own. SwiftUI drops leaving views from layout straight away, so the
/// arriving one has to carry the change alone.
private struct ArrivalLayout: Layout {
    var progress: CGFloat
    let height: SwitchHeight

    var animatableData: CGFloat {
        get { progress }
        set { progress = newValue }
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        guard let content = subviews.first else { return .zero }
        let size = content.sizeThatFits(ProposedViewSize(width: proposal.width, height: nil))
        guard progress != 1 else { return size }
        let start = height.start
        return CGSize(width: size.width, height: max(0, start + (size.height - start) * progress))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        height.update(bounds.height)
        subviews.first?.place(
            at: bounds.origin,
            proposal: ProposedViewSize(width: bounds.width, height: nil)
        )
    }
}
