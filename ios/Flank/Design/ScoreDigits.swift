//
//  ScoreDigits.swift
//  Flank
//

import SwiftUI

/// A score that rolls to its new value, with a small pop so a glance catches the change.
/// Takes its font and colour from the surroundings.
struct ScoreDigits: View {
    let value: Int?

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        Text(value.map { $0.formatted(.number.grouping(.never)) } ?? "–")
            .monospacedDigit()
            .lineLimit(1)
            .contentTransition(reduceMotion ? .opacity : .numericText(value: Double(value ?? 0)))
            .animation(Motion.unless(reduceMotion, Motion.move), value: value)
            .phaseAnimator([1, reduceMotion ? 1 : 1.16, 1], trigger: value) { digits, scale in
                digits.scaleEffect(scale)
            } animation: { _ in
                Motion.unless(reduceMotion, Motion.pop)
            }
    }
}

/// Both scores around a dash, "2–1", with the losing side stepped back.
struct ScorePair: View {
    let first: Int?
    let second: Int?
    /// 0 or 1 for the side to soften; `nil` while nobody has lost.
    var loser: Int?
    var color: Color = .ink
    var softColor: Color = .inkSoft
    var spacing: CGFloat = 1

    var body: some View {
        HStack(spacing: spacing) {
            ScoreDigits(value: first)
                .foregroundStyle(loser == 0 ? softColor : color)
            // Narrowed: at large sizes a full dash is as loud as the digits.
            Text(verbatim: "–")
                .foregroundStyle(softColor)
                .scaleEffect(x: 0.74)
            ScoreDigits(value: second)
                .foregroundStyle(loser == 1 ? softColor : color)
        }
        // First team first, also where the interface runs right to left.
        .environment(\.layoutDirection, .leftToRight)
    }
}

/// "Happening now": a dot with a ring that keeps spreading from it. Still under Reduce Motion.
struct LiveDot: View {
    var size: CGFloat = 8
    var color: Color = .live

    @ScaledMetric(relativeTo: .body) private var textScale: CGFloat = 1

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        Circle()
            .fill(color)
            .frame(width: size * textScale, height: size * textScale)
            .background {
                if !reduceMotion {
                    RippleRing(color: color)
                }
            }
            .accessibilityHidden(true)
    }
}

/// The spreading ring of a `LiveDot`, run by Core Animation. A live match can stay on
/// screen for an hour, and a repeating SwiftUI animation redraws the text around it on
/// the main thread for every frame of that; this costs the app nothing between ripples.
private struct RippleRing: UIViewRepresentable {
    let color: Color

    func makeUIView(context: Context) -> RippleView {
        RippleView()
    }

    func updateUIView(_ view: RippleView, context: Context) {
        view.ring.backgroundColor = color.resolve(in: context.environment).cgColor
    }
}

private final class RippleView: UIView {
    let ring = CALayer()

    /// One ripple and the rest after it. Ambient, so slower than anything in `Motion`.
    private static let ripple: TimeInterval = 1.1
    private static let rest: TimeInterval = 0.5

    override init(frame: CGRect) {
        super.init(frame: frame)
        isUserInteractionEnabled = false
        ring.opacity = 0
        layer.addSublayer(ring)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        ring.bounds = CGRect(origin: .zero, size: bounds.size)
        ring.position = CGPoint(x: bounds.midX, y: bounds.midY)
        ring.cornerRadius = min(bounds.width, bounds.height) / 2
        CATransaction.commit()
    }

    /// Core Animation drops a layer's animations when it leaves the window, such as on
    /// a tab switch, so they start again each time it comes back.
    override func didMoveToWindow() {
        super.didMoveToWindow()
        ring.removeAllAnimations()
        guard window != nil else { return }

        let spread = CABasicAnimation(keyPath: "transform.scale")
        spread.fromValue = 1
        spread.toValue = 2.5
        let fade = CABasicAnimation(keyPath: "opacity")
        fade.fromValue = 0.5
        fade.toValue = 0
        for part in [spread, fade] {
            part.duration = Self.ripple
            part.timingFunction = CAMediaTimingFunction(name: .easeOut)
        }

        let loop = CAAnimationGroup()
        loop.animations = [spread, fade]
        loop.duration = Self.ripple + Self.rest
        loop.repeatCount = .infinity
        // Otherwise it would be gone after a trip to the background.
        loop.isRemovedOnCompletion = false
        ring.add(loop, forKey: "ripple")
    }
}
