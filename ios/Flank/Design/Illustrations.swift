//
//  Illustrations.swift
//  Flank
//
//  Dashed line drawings for empty and failed states. Each one draws itself in, then
//  floats gently.
//

import SwiftUI

extension Motion {
    /// A pen going round a drawing once.
    static let draw = Animation.timingCurve(0.3, 0.1, 0.2, 1, duration: 0.9)
    /// The slow drift of something hanging in the air. Repeats, so keep the travel tiny.
    static let float = Animation.easeInOut(duration: floatDuration)
    fileprivate static let floatDuration: TimeInterval = 2.4
}

enum Illustration: CaseIterable, Sendable {
    /// No matches.
    case calendar
    /// No events.
    case trophy
    /// Nothing found.
    case magnifier
    /// No favourites.
    case star
    /// Offline, or loading failed.
    case cloud
    case newspaper
    /// No stats.
    case chart
    /// Keep typing.
    case pencil
    /// Results are hidden.
    case closedEye
}

struct IllustrationView: View {
    let illustration: Illustration

    init(_ illustration: Illustration) {
        self.illustration = illustration
    }

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var isDrawn = false

    var body: some View {
        let drawing = Drawing.all[illustration] ?? Drawing(strokes: [], sparkles: [])
        let isDrawn = isDrawn || reduceMotion
        ZStack {
            ForEach(drawing.strokes.indices, id: \.self) { index in
                let stroke = drawing.strokes[index]
                CanvasPath(path: stroke.path)
                    .trim(from: 0, to: isDrawn ? 1 : 0)
                    .stroke(Color.inkFaint, style: stroke.style)
                    .animation(reduceMotion ? nil : Motion.draw.delay(stroke.delay), value: isDrawn)
                    // Round caps would show as a dot before the pen has touched down.
                    .opacity(isDrawn ? 1 : 0)
                    .animation(reduceMotion ? nil : Motion.reduced.delay(stroke.delay), value: isDrawn)
            }
            ForEach(drawing.sparkles.indices, id: \.self) { index in
                SparkleView(
                    sparkle: drawing.sparkles[index],
                    isVisible: isDrawn,
                    delay: 0.7 + Double(index) * 0.12
                )
            }
        }
        .frame(width: Drawing.size.width, height: Drawing.size.height)
        .modifier(Floating(isActive: !reduceMotion))
        .onAppear { self.isDrawn = true }
        .accessibilityHidden(true)
    }
}

/// Drifts up and down for as long as it is on screen. The animation is scoped to the
/// offset, so its repeating can't catch layout changes; `phaseAnimator` would hold back
/// the delayed strokes inside.
private struct Floating: ViewModifier {
    let isActive: Bool

    @State private var isUp = false

    func body(content: Content) -> some View {
        content
            .animation(isActive ? Motion.float : nil) { view in
                view.offset(y: isUp && isActive ? -6 : 0)
            }
            .alternating($isUp, every: Motion.floatDuration, isActive: isActive)
    }
}

private struct SparkleView: View {
    let sparkle: Drawing.Sparkle
    let isVisible: Bool
    let delay: Double

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        SparkleShape()
            .fill(Color.inkFaint)
            .frame(width: sparkle.size, height: sparkle.size)
            .scaleEffect(isVisible ? 1 : 0.2)
            .opacity(isVisible ? 1 : 0)
            .animation(reduceMotion ? nil : Motion.pop.delay(delay), value: isVisible)
            .position(sparkle.center)
    }
}

/// A four-pointed star with hollow sides.
private struct SparkleShape: Shape {
    func path(in rect: CGRect) -> Path {
        let centre = CGPoint(x: rect.midX, y: rect.midY)
        let points = [
            CGPoint(x: rect.midX, y: rect.minY), CGPoint(x: rect.maxX, y: rect.midY),
            CGPoint(x: rect.midX, y: rect.maxY), CGPoint(x: rect.minX, y: rect.midY),
        ]
        var path = Path()
        path.move(to: points[0])
        for index in 1...4 {
            let from = points[index - 1]
            let to = points[index % 4]
            let corner = CGPoint(x: (from.x + to.x) / 2, y: (from.y + to.y) / 2)
            let control = CGPoint(
                x: centre.x + (corner.x - centre.x) * 0.25,
                y: centre.y + (corner.y - centre.y) * 0.25
            )
            path.addQuadCurve(to: to, control: control)
        }
        path.closeSubpath()
        return path
    }
}

private struct CanvasPath: Shape {
    let path: Path

    func path(in rect: CGRect) -> Path { path }
}

// MARK: - The drawings

private struct Drawing: Sendable {
    struct Stroke: Sendable {
        let path: Path
        let style: StrokeStyle
        let delay: Double
    }

    struct Sparkle: Sendable {
        let center: CGPoint
        let size: CGFloat
    }

    static let size = CGSize(width: 128, height: 104)
    private static let lineWidth: CGFloat = 3.5

    let strokes: [Stroke]
    let sparkles: [Sparkle]

    static let all: [Illustration: Drawing] = Dictionary(
        uniqueKeysWithValues: Illustration.allCases.map { ($0, make($0)) }
    )

    /// The outline: dashes sized to divide the path evenly, so a closed shape shows no
    /// seam where the pen started.
    private static func dashed(_ path: Path, delay: Double = 0) -> Stroke {
        let length = path.approximateLength
        let period = length / max(1, (length / 11).rounded())
        return Stroke(
            path: path,
            style: StrokeStyle(
                lineWidth: lineWidth,
                lineCap: .round,
                lineJoin: .round,
                dash: [period * 0.45, period * 0.55]
            ),
            delay: delay
        )
    }

    /// Details inside the outline, drawn after it.
    private static func solid(_ path: Path, delay: Double = 0.35) -> Stroke {
        Stroke(
            path: path,
            style: StrokeStyle(lineWidth: lineWidth, lineCap: .round, lineJoin: .round),
            delay: delay
        )
    }

    private static func line(_ x1: CGFloat, _ y1: CGFloat, _ x2: CGFloat, _ y2: CGFloat) -> Path {
        Path { path in
            path.move(to: CGPoint(x: x1, y: y1))
            path.addLine(to: CGPoint(x: x2, y: y2))
        }
    }

    private static func box(_ x: CGFloat, _ y: CGFloat, _ width: CGFloat, _ height: CGFloat, _ radius: CGFloat) -> Path {
        Path(
            roundedRect: CGRect(x: x, y: y, width: width, height: height),
            cornerRadius: radius,
            style: .continuous
        )
    }

    private static func sparkle(_ x: CGFloat, _ y: CGFloat, _ size: CGFloat) -> Sparkle {
        Sparkle(center: CGPoint(x: x, y: y), size: size)
    }

    private static func make(_ illustration: Illustration) -> Drawing {
        switch illustration {
        case .calendar: calendar
        case .trophy: trophy
        case .magnifier: magnifier
        case .star: star
        case .cloud: cloud
        case .newspaper: newspaper
        case .chart: chart
        case .pencil: pencil
        case .closedEye: closedEye
        }
    }

    private static var closedEye: Drawing {
        let lid = Path { path in
            path.move(to: CGPoint(x: 24, y: 44))
            path.addQuadCurve(to: CGPoint(x: 104, y: 44), control: CGPoint(x: 64, y: 88))
        }
        return Drawing(
            strokes: [
                dashed(lid),
                solid(line(64, 74, 64, 86), delay: 0.3),
                solid(line(46, 70, 41, 81), delay: 0.38),
                solid(line(82, 70, 87, 81), delay: 0.38),
                solid(line(31, 58, 23, 66), delay: 0.46),
                solid(line(97, 58, 105, 66), delay: 0.46),
            ],
            sparkles: [sparkle(108, 26, 13), sparkle(20, 26, 10), sparkle(64, 26, 7)]
        )
    }

    private static var calendar: Drawing {
        Drawing(
            strokes: [
                dashed(box(28, 22, 72, 66, 18)),
                solid(line(48, 14, 48, 28), delay: 0.3),
                solid(line(80, 14, 80, 28), delay: 0.38),
                solid(line(44, 46, 84, 46), delay: 0.46),
                solid(line(46, 66, 54, 66), delay: 0.56),
            ],
            sparkles: [sparkle(113, 24, 13), sparkle(14, 70, 10), sparkle(104, 10, 7)]
        )
    }

    private static var trophy: Drawing {
        let cup = Path { path in
            path.move(to: CGPoint(x: 42, y: 18))
            path.addLine(to: CGPoint(x: 86, y: 18))
            path.addLine(to: CGPoint(x: 86, y: 38))
            path.addCurve(
                to: CGPoint(x: 64, y: 64),
                control1: CGPoint(x: 86, y: 54), control2: CGPoint(x: 76, y: 64)
            )
            path.addCurve(
                to: CGPoint(x: 42, y: 38),
                control1: CGPoint(x: 52, y: 64), control2: CGPoint(x: 42, y: 54)
            )
            path.closeSubpath()
        }
        func handle(from x: CGFloat, outward: CGFloat) -> Path {
            Path { path in
                path.move(to: CGPoint(x: x, y: 25))
                path.addCurve(
                    to: CGPoint(x: x - outward * 0.12, y: 48),
                    control1: CGPoint(x: x + outward, y: 23), control2: CGPoint(x: x + outward, y: 46)
                )
            }
        }
        return Drawing(
            strokes: [
                dashed(cup),
                solid(handle(from: 34, outward: -20)),
                solid(handle(from: 94, outward: 20)),
                solid(line(64, 71, 64, 80), delay: 0.5),
                solid(line(48, 88, 80, 88), delay: 0.56),
            ],
            sparkles: [sparkle(114, 64, 12), sparkle(18, 72, 9), sparkle(104, 10, 7)]
        )
    }

    private static var magnifier: Drawing {
        let glint = Path { path in
            path.addArc(
                center: CGPoint(x: 56, y: 45), radius: 17,
                startAngle: .degrees(190), endAngle: .degrees(250), clockwise: false
            )
        }
        return Drawing(
            strokes: [
                dashed(Path(ellipseIn: CGRect(x: 27, y: 16, width: 58, height: 58))),
                solid(line(82, 71, 98, 87)),
                solid(glint, delay: 0.55),
            ],
            sparkles: [sparkle(104, 30, 13), sparkle(20, 80, 9), sparkle(94, 12, 7)]
        )
    }

    private static var star: Drawing {
        let centre = CGPoint(x: 64, y: 54)
        let points = (0..<10).map { index in
            let radius: CGFloat = index.isMultiple(of: 2) ? 42 : 23
            let angle = Double(index) * .pi / 5 - .pi / 2
            return CGPoint(x: centre.x + radius * cos(angle), y: centre.y + radius * sin(angle))
        }
        let outline = Path { path in
            // Start halfway along an edge, so every corner can be rounded.
            path.move(to: CGPoint(x: (points[9].x + points[0].x) / 2, y: (points[9].y + points[0].y) / 2))
            for index in points.indices {
                path.addArc(
                    tangent1End: points[index],
                    tangent2End: points[(index + 1) % points.count],
                    radius: index.isMultiple(of: 2) ? 7 : 5
                )
            }
            path.closeSubpath()
        }
        return Drawing(
            strokes: [dashed(outline)],
            sparkles: [sparkle(110, 22, 13), sparkle(17, 26, 9), sparkle(108, 88, 8)]
        )
    }

    private static var cloud: Drawing {
        let outline = Path { path in
            path.move(to: CGPoint(x: 42, y: 78))
            path.addCurve(
                to: CGPoint(x: 38, y: 43),
                control1: CGPoint(x: 18, y: 78), control2: CGPoint(x: 17, y: 46)
            )
            path.addCurve(
                to: CGPoint(x: 84, y: 38),
                control1: CGPoint(x: 42, y: 14), control2: CGPoint(x: 78, y: 12)
            )
            path.addCurve(
                to: CGPoint(x: 88, y: 78),
                control1: CGPoint(x: 112, y: 38), control2: CGPoint(x: 112, y: 78)
            )
            path.closeSubpath()
        }
        return Drawing(
            strokes: [
                dashed(outline),
                solid(line(57, 49, 71, 63), delay: 0.5),
                solid(line(71, 49, 57, 63), delay: 0.6),
            ],
            sparkles: [sparkle(110, 26, 12), sparkle(18, 24, 9), sparkle(100, 92, 7)]
        )
    }

    private static var newspaper: Drawing {
        Drawing(
            strokes: [
                dashed(box(32, 12, 64, 80, 16)),
                solid(line(47, 30, 81, 30), delay: 0.35),
                solid(box(47, 43, 14, 14, 4.5), delay: 0.42),
                solid(line(72, 45, 81, 45), delay: 0.5),
                solid(line(72, 55, 81, 55), delay: 0.56),
                solid(line(47, 72, 81, 72), delay: 0.62),
            ],
            sparkles: [sparkle(112, 30, 13), sparkle(17, 62, 9), sparkle(108, 84, 7)]
        )
    }

    private static var chart: Drawing {
        Drawing(
            strokes: [
                dashed(box(29, 52, 18, 30, 8)),
                dashed(box(55, 18, 18, 64, 8), delay: 0.12),
                dashed(box(81, 36, 18, 46, 8), delay: 0.24),
                solid(line(28, 92, 100, 92), delay: 0.5),
            ],
            sparkles: [sparkle(36, 30, 12), sparkle(108, 20, 9), sparkle(16, 66, 7)]
        )
    }

    private static var pencil: Drawing {
        // Drawn lying down with its point to the left, then tilted.
        let tilt = CGAffineTransform(translationX: 66, y: 44).rotated(by: -.pi / 4)
        let body = Path { path in
            path.move(to: CGPoint(x: -44, y: 0))
            path.addLine(to: CGPoint(x: -26, y: -11))
            path.addLine(to: CGPoint(x: 30, y: -11))
            path.addArc(
                center: CGPoint(x: 30, y: 0), radius: 11,
                startAngle: .degrees(-90), endAngle: .degrees(90), clockwise: false
            )
            path.addLine(to: CGPoint(x: -26, y: 11))
            path.closeSubpath()
        }
        let squiggle = Path { path in
            path.move(to: CGPoint(x: 52, y: 88))
            for step in 0..<3 {
                let x = 52 + CGFloat(step) * 16
                path.addCurve(
                    to: CGPoint(x: x + 16, y: 88),
                    control1: CGPoint(x: x + 6, y: 78), control2: CGPoint(x: x + 10, y: 98)
                )
            }
        }
        return Drawing(
            strokes: [
                dashed(body.applying(tilt)),
                solid(line(20, -5, 20, 5).applying(tilt), delay: 0.45),
                solid(squiggle, delay: 0.55),
            ],
            sparkles: [sparkle(34, 26, 12), sparkle(108, 58, 9), sparkle(50, 12, 7)]
        )
    }
}

private extension Path {
    /// Close enough to fit dashes with.
    var approximateLength: CGFloat {
        var length: CGFloat = 0
        var start = CGPoint.zero
        var current = CGPoint.zero
        Path(cgPath.flattened(threshold: 0.2)).forEach { element in
            switch element {
            case .move(let point):
                start = point
                current = point
            case .line(let point), .quadCurve(let point, _), .curve(let point, _, _):
                length += hypot(point.x - current.x, point.y - current.y)
                current = point
            case .closeSubpath:
                length += hypot(start.x - current.x, start.y - current.y)
                current = start
            }
        }
        return length
    }
}
