//
//  Transitions.swift
//  Flank
//
//  How things come, go and make room without being cut off or drawn over each other.
//  SwiftUI drops a leaving view from layout at once, so its neighbours move into its
//  place while it is still fading: whatever leaves has to be gone before they get there.
//

import SwiftUI
import UIKit

// MARK: - Rows

extension AnyTransition {
    /// For rows and lines inside a stack that closes up behind them: gone before the rest
    /// moves over them, and back only once the rest has made room.
    static func makingWay(delay: Double = 0.1, reduceMotion: Bool) -> AnyTransition {
        .asymmetric(
            insertion: .opacity.animation(Motion.unless(reduceMotion, Motion.settle.delay(delay))),
            removal: .opacity.animation(Motion.leave)
        )
    }
}

// MARK: - Search fields

/// Stretches a search field leftwards out of the round button it replaces. The field is
/// laid out narrower, never clipped, so its ends stay round and its words whole.
struct StretchTransition: Transition {
    let isStill: Bool

    func body(content: Content, phase: TransitionPhase) -> some View {
        StretchLayout(progress: phase.isIdentity || isStill ? 1 : 0) { content }
            .animation(phase == .didDisappear ? Motion.leave : Motion.settle.delay(0.08)) { view in
                view.opacity(phase.isIdentity ? 1 : 0)
            }
    }
}

private struct StretchLayout: Layout {
    /// The narrowest that still has room for a prompt and "Cancel".
    private static let start: CGFloat = 0.72

    var progress: CGFloat

    var animatableData: CGFloat {
        get { progress }
        set { progress = newValue }
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        subviews.first?.sizeThatFits(proposal) ?? .zero
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let width = bounds.width * min(Self.start + (1 - Self.start) * progress, 1)
        subviews.first?.place(
            at: CGPoint(x: bounds.maxX, y: bounds.minY),
            anchor: .topTrailing,
            proposal: ProposedViewSize(width: width, height: bounds.height)
        )
    }
}

// MARK: - Making room

extension AnyTransition {
    /// For something big at the top of a stack: shrinks up to nothing as what is below
    /// moves into its place, and grows back ahead of it.
    ///
    /// It runs on the animation of the change itself, so its bottom edge and the views
    /// below travel together and never cross. Don't give it an animation of its own.
    static func foldingUp(reduceMotion: Bool) -> AnyTransition {
        reduceMotion
            ? .opacity.animation(Motion.leave)
            : .modifier(active: FoldedUp(share: 0), identity: FoldedUp(share: 1))
    }
}

private struct FoldedUp: ViewModifier, @MainActor Animatable {
    /// How much of the view's height is left.
    var share: CGFloat

    var animatableData: CGFloat {
        get { share }
        set { share = newValue }
    }

    func body(content: Content) -> some View {
        content
            .scaleEffect(min(max(share, 0.01), 1), anchor: .top)
            // Faded out by the time it is too small to be read as itself.
            .opacity(min(max((share - 0.4) / 0.5, 0), 1))
    }
}

// MARK: - Zooming into a page

extension View {
    /// Marks the place a pushed page grows out of; give the page
    /// `.navigationTransition(.zoom(sourceID:in:))`.
    ///
    /// The system lays the top of the page over the top of the source. The page repeats
    /// what is in the source, but further down, under its bar, so on its own that shows
    /// two copies sliding past each other. This makes the source reach up, and out to the
    /// sides, by as much as the page has around its copy, which puts one over the other.
    ///
    /// - Parameters:
    ///   - inset: How far below the source's own top edge the repeated content starts.
    ///   - margin: The page's side margins around the content, if the source has the same.
    func zoomSource(id: some Hashable, in namespace: Namespace.ID, inset: CGFloat = 0, margin: CGFloat = 0) -> some View {
        ZoomSource(id: id, namespace: namespace, inset: inset, margin: margin, content: self)
    }
}

/// Not a `ViewModifier`: iOS 27.0 then draws the source at about half its width.
private struct ZoomSource<ID: Hashable, Content: View>: View {
    let id: ID
    let namespace: Namespace.ID
    let inset: CGFloat
    let margin: CGFloat
    let content: Content

    @Environment(\.railEdge) private var railEdge

    var body: some View {
        let above = max(DetailPage.contentTop(hasBar: railEdge == nil) - inset, 0)
        content
            .padding(.top, above)
            .padding(.horizontal, margin)
            .matchedTransitionSource(id: id, in: namespace)
            .padding(.horizontal, -margin)
            .padding(.top, -above)
    }
}

@MainActor
private enum DetailPage {
    private static let bar: CGFloat = 54
    /// What pages leave above their content.
    private static let gap: CGFloat = 8

    /// Where a `detailScreen`'s content starts, from the top of the screen. It has no bar
    /// where its buttons are in the rail.
    static func contentTop(hasBar: Bool) -> CGFloat {
        guard hasBar else { return RailLayout.minimumTop + gap }
        let window = UIApplication.shared.connectedScenes
            .compactMap { ($0 as? UIWindowScene)?.keyWindow }
            .first
        return (window?.safeAreaInsets.top ?? 59) + bar + gap
    }
}
