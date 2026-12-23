//
//  Facts.swift
//  Flank
//
//  Small pieces of information: label and value lists, stat tiles and bars.
//

import SwiftUI

// MARK: - Label and value

/// Label … value lines, one under the other, with air instead of dividers.
struct InfoList<Content: View>: View {
    @ViewBuilder let content: Content

    var body: some View {
        VStack(spacing: 16) { content }
            .frame(maxWidth: .infinity)
    }
}

/// A grey label on the left and its value on the right. The value wraps when it is long,
/// and moves under the label at accessibility text sizes.
struct InfoRow<Value: View>: View {
    private let label: Text
    private let value: Value

    init(label: LocalizedStringKey, @ViewBuilder value: () -> Value) {
        self.label = Text(label)
        self.value = value()
    }

    @_disfavoredOverload
    init(label: String, @ViewBuilder value: () -> Value) {
        self.label = Text(label)
        self.value = value()
    }

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        Group {
            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 2) {
                    styledLabel
                    styledValue
                }
                .multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, alignment: .leading)
            } else {
                HStack(alignment: .firstTextBaseline, spacing: 20) {
                    styledLabel
                        .layoutPriority(1)
                    styledValue
                        .multilineTextAlignment(.trailing)
                        .frame(maxWidth: .infinity, alignment: .trailing)
                }
            }
        }
        .font(.callout)
        .accessibilityElement(children: .combine)
    }

    private var styledLabel: some View {
        label.foregroundStyle(Color.inkSoft)
    }

    private var styledValue: some View {
        value
            .fontWeight(.semibold)
            .monospacedDigit()
            .foregroundStyle(Color.ink)
    }
}

extension InfoRow where Value == Text {
    init(label: LocalizedStringKey, value: String) {
        self.init(label: label) { Text(value) }
    }

    @_disfavoredOverload
    init(label: String, value: String) {
        self.init(label: label) { Text(value) }
    }
}

// MARK: - Stats

/// A big number over a small grey label. The number rolls when it changes.
struct StatTile: View {
    private let value: String
    private let label: Text

    init(value: String, label: LocalizedStringKey) {
        self.value = value
        self.label = Text(label)
    }

    @_disfavoredOverload
    init(value: String, label: String) {
        self.value = value
        self.label = Text(label)
    }

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        StatTileLayout {
            Text(value)
                .foregroundStyle(Color.ink)
                // One line: a wrapped amount reads as two numbers ("$1,401,15" / "0").
                .lineLimit(1)
                .minimumScaleFactor(0.5)
                .contentTransition(reduceMotion ? .opacity : .numericText())
                .animation(Motion.unless(reduceMotion, Motion.move), value: value)
        } label: {
            label
                .foregroundStyle(Color.inkSoft)
        }
        .accessibilityElement(children: .combine)
    }
}

/// Shared with `SkeletonTiles`, so numbers land where their placeholders were.
struct StatTileLayout<Value: View, Label: View>: View {
    @ViewBuilder let value: Value
    @ViewBuilder let label: Label

    @Environment(\.controlFill) private var fill

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            value
                .font(.title2.weight(.bold).monospacedDigit())
            label
                .font(.footnote.weight(.medium))
        }
        .padding(16)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .background(fill, in: .rect(cornerRadius: Radius.medium, style: .continuous))
    }
}

/// Stat tiles in as many equal columns as fit. Unlike a grid, a short row stretches to
/// the full width, so five tiles make rows of three and two without a hole.
struct StatGrid<Content: View>: View {
    @ViewBuilder let content: Content

    @ScaledMetric(relativeTo: .title2) private var minimumWidth: CGFloat = 98

    var body: some View {
        EvenRows(minimumWidth: minimumWidth, spacing: 10) { content }
    }
}

private struct EvenRows: Layout {
    let minimumWidth: CGFloat
    let spacing: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.replacingUnspecifiedDimensions(by: CGSize(width: 320, height: 0)).width
        let rows = rows(width: width, subviews: subviews)
        let height = rows.reduce(0) { $0 + $1.height } + spacing * CGFloat(max(0, rows.count - 1))
        return CGSize(width: width, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var y = bounds.minY
        for row in rows(width: bounds.width, subviews: subviews) {
            var x = bounds.minX
            for index in row.indices {
                subviews[index].place(
                    at: CGPoint(x: x, y: y),
                    proposal: ProposedViewSize(width: row.itemWidth, height: row.height)
                )
                x += row.itemWidth + spacing
            }
            y += row.height + spacing
        }
    }

    private struct Row {
        let indices: Range<Int>
        let itemWidth: CGFloat
        let height: CGFloat
    }

    private func rows(width: CGFloat, subviews: Subviews) -> [Row] {
        guard !subviews.isEmpty else { return [] }
        let columns = max(1, Int((width + spacing) / (minimumWidth + spacing)))
        let rowCount = (subviews.count + columns - 1) / columns
        let (base, extra) = subviews.count.quotientAndRemainder(dividingBy: rowCount)
        var start = 0
        return (0..<rowCount).map { row in
            let count = base + (row < extra ? 1 : 0)
            let indices = start..<(start + count)
            start += count
            let itemWidth = max(0, (width - spacing * CGFloat(count - 1)) / CGFloat(count))
            let height = indices.map {
                subviews[$0].sizeThatFits(ProposedViewSize(width: itemWidth, height: nil)).height
            }.max() ?? 0
            return Row(indices: indices, itemWidth: itemWidth, height: height)
        }
    }
}

// MARK: - Bars

/// How much of something, 0 to 1. Springs to its value when it first appears.
struct ProgressBar: View {
    private let value: Double
    private let tint: Color
    private let height: CGFloat

    init(value: Double, tint: Color = .ink, height: CGFloat = 12) {
        self.value = value.isFinite ? min(max(value, 0), 1) : 0
        self.tint = tint
        self.height = height
    }

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var hasAppeared = false

    var body: some View {
        let shown = hasAppeared || reduceMotion ? value : 0
        Capsule()
            .fill(Color.surfaceStrong)
            .overlay {
                BarSegment(share: shown, edge: .leading, gap: 0)
                    .fill(tint)
                    .animation(Motion.unless(reduceMotion, Motion.move), value: shown)
            }
            // The spring overshoots a little; keep a full bar inside its track.
            .clipShape(.capsule)
            .frame(height: height)
            .onAppear { hasAppeared = true }
            .accessibilityElement()
            .accessibilityValue(Text(value, format: .percent.precision(.fractionLength(0))))
    }
}

/// Two sides of one total, such as rounds won by each team. Starts even and springs to
/// the real split when it first appears.
struct SplitBar: View {
    private let left: Double
    private let right: Double
    private let leftTint: Color
    private let rightTint: Color
    private let height: CGFloat

    init(left: Double, right: Double, leftTint: Color, rightTint: Color, height: CGFloat = 12) {
        self.left = left.isFinite ? max(left, 0) : 0
        self.right = right.isFinite ? max(right, 0) : 0
        self.leftTint = leftTint
        self.rightTint = rightTint
        self.height = height
    }

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var hasAppeared = false

    var body: some View {
        let total = left + right
        let share = total > 0 && (hasAppeared || reduceMotion) ? left / total : 0.5
        ZStack {
            BarSegment(share: share, edge: .leading, gap: 4)
                .fill(total > 0 ? leftTint : .surfaceStrong)
            BarSegment(share: 1 - share, edge: .trailing, gap: 4)
                .fill(total > 0 ? rightTint : .surfaceStrong)
        }
        .animation(Motion.unless(reduceMotion, Motion.move), value: share)
        .frame(height: height)
        .onAppear { hasAppeared = true }
        // The numbers belong next to the bar, where everyone can read them.
        .accessibilityHidden(true)
    }
}

/// A rounded piece of a bar growing from one edge. It never gets shorter than it is
/// tall, so a small share is a dot instead of a sliver.
private struct BarSegment: Shape {
    var share: Double
    let edge: HorizontalEdge
    let gap: CGFloat

    var animatableData: Double {
        get { share }
        set { share = newValue }
    }

    func path(in rect: CGRect) -> Path {
        guard share > 0.0005 else { return Path() }
        // A lone segment (0–13) fills the bar: there is nothing to leave a gap for.
        let isWhole = share > 0.9995
        let length = isWhole && gap > 0 ? rect.width : (rect.width - gap) * share
        let longest = isWhole || gap == 0 ? rect.width : rect.width - gap - rect.height
        let width = min(max(length, rect.height), max(longest, rect.height))
        let x = edge == .leading ? rect.minX : rect.maxX - width
        return Path(
            roundedRect: CGRect(x: x, y: rect.minY, width: width, height: rect.height),
            cornerRadius: rect.height / 2,
            style: .continuous
        )
    }
}
