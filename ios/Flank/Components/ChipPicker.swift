//
//  ChipPicker.swift
//  Flank
//
//  The app's one style for picking between chips. See DESIGN.md.
//

import SwiftUI

/// A horizontally scrolling row of capsule chips with one selected.
///
/// A single solid pill marks the selection. On a change it lifts off the row, travels to
/// the new chip above the others, and settles, with labels inverting exactly at its edge.
/// With Reduce Motion on, the selection changes in place.
struct ChipPicker<Option: Identifiable, ChipLabel: View>: View {
    private let title: LocalizedStringKey
    private let options: [Option]
    @Binding private var selection: Option.ID
    private let chipFill: Color
    private let horizontalMargin: CGFloat
    private let isEnabled: (Option) -> Bool
    private let label: (Option) -> ChipLabel

    /// Bumped for each change between two chips; plays the lift.
    @State private var liftTrigger = 0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var colorScheme

    /// - Parameters:
    ///   - title: What is being picked, for VoiceOver.
    ///   - chipFill: The fill of resting chips. The default suits a grouped background; use
    ///     `.secondarySystemBackground` on a plain one.
    ///   - horizontalMargin: The scrolling content's side margins. Pass 0 inside a
    ///     container that already has them.
    ///   - label: Drawn twice, once per colour, so it must depend only on the option. Leave
    ///     its main text's colour unset so that it inverts under the pill.
    init(
        _ title: LocalizedStringKey,
        options: [Option],
        selection: Binding<Option.ID>,
        chipFill: Color = Color(uiColor: .secondarySystemGroupedBackground),
        horizontalMargin: CGFloat = 16,
        isEnabled: @escaping (Option) -> Bool = { _ in true },
        @ViewBuilder label: @escaping (Option) -> ChipLabel
    ) {
        self.title = title
        self.options = options
        _selection = selection
        self.chipFill = chipFill
        self.horizontalMargin = horizontalMargin
        self.isEnabled = isEnabled
        self.label = label
    }

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            chips
                .overlayPreferenceValue(ChipBoundsKey.self) { bounds in
                    GeometryReader { proxy in
                        if let anchor = bounds[AnyHashable(selection)] {
                            pill(at: proxy[anchor], rowSize: proxy.size)
                        }
                    }
                    .allowsHitTesting(false)
                    .accessibilityHidden(true)
                }
        }
        .contentMargins(.horizontal, horizontalMargin, for: .scrollContent)
        // The lifted pill and its shadow reach past the row.
        .scrollClipDisabled()
        .sensoryFeedback(.selection, trigger: selection)
        .onChange(of: selection) { oldValue, newValue in
            let ids = options.map(\.id)
            guard !reduceMotion, ids.contains(oldValue), ids.contains(newValue) else { return }
            liftTrigger += 1
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(title)
    }

    private var chips: some View {
        HStack(spacing: 8) {
            ForEach(options) { option in
                let isSelected = option.id == selection
                Button {
                    guard !isSelected else { return }
                    // Animates what the selection shows; the pill has its own animation.
                    withAnimation(reduceMotion ? nil : .snappy(duration: 0.3)) {
                        selection = option.id
                    }
                } label: {
                    chipContent(option)
                        .foregroundStyle(.primary)
                        .background(chipFill, in: .capsule)
                        .anchorPreference(key: ChipBoundsKey.self, value: .bounds) {
                            [AnyHashable(option.id): $0]
                        }
                        .frame(minHeight: 44)
                        .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .disabled(!isEnabled(option))
                .accessibilityAddTraits(isSelected ? .isSelected : [])
            }
        }
    }

    private func chipContent(_ option: Option) -> some View {
        label(option)
            .font(.subheadline.weight(.semibold))
            .padding(.horizontal, 16)
            .padding(.vertical, 6)
            .frame(minHeight: 36)
    }

    private func pill(at rect: CGRect, rowSize: CGSize) -> some View {
        KeyframeAnimator(initialValue: CGFloat.zero, trigger: liftTrigger) { lift in
            let growth = rect.height * 0.13 * lift
            let shape = Capsule()
                .frame(width: rect.width + growth, height: rect.height + growth)
                .position(x: rect.midX, y: rect.midY)

            ZStack {
                shape
                    .foregroundStyle(.primary)
                    .shadow(
                        color: .black.opacity(0.34 * min(max(lift, 0), 1)),
                        radius: 7 * max(lift, 0),
                        y: 5 * max(lift, 0)
                    )

                // The same labels in the opposite colour scheme, showing only through the pill.
                HStack(spacing: 8) {
                    ForEach(options) { option in
                        chipContent(option)
                            .frame(minHeight: 44)
                    }
                }
                .foregroundStyle(.primary)
                .environment(\.colorScheme, colorScheme == .dark ? .light : .dark)
                .frame(width: rowSize.width, height: rowSize.height)
                .scaleEffect(
                    1 + 0.07 * lift,
                    anchor: UnitPoint(
                        x: rect.midX / max(rowSize.width, 1),
                        y: rect.midY / max(rowSize.height, 1)
                    )
                )
                .mask { shape }
            }
        } keyframes: { _ in
            SpringKeyframe(1, duration: 0.2, spring: Spring(duration: 0.2))
            SpringKeyframe(0, duration: 0.55, spring: Spring(duration: 0.38, bounce: 0.2))
        }
        // Starts a beat late, so the pill is off the row before it travels.
        .animation(
            reduceMotion ? nil : .spring(duration: 0.42, bounce: 0.1).delay(0.05),
            value: selection
        )
    }
}

/// Where each chip's capsule is, by option ID.
private struct ChipBoundsKey: PreferenceKey {
    static var defaultValue: [AnyHashable: Anchor<CGRect>] { [:] }

    static func reduce(
        value: inout [AnyHashable: Anchor<CGRect>],
        nextValue: () -> [AnyHashable: Anchor<CGRect>]
    ) {
        value.merge(nextValue()) { $1 }
    }
}

#Preview {
    @Previewable @State var selection = "Overview"
    ChipPicker(
        "Section",
        options: ["Overview", "Maps", "Stats", "History"].map { PreviewOption(id: $0) },
        selection: $selection
    ) { option in
        Text(option.id)
    }
    .frame(maxHeight: .infinity)
    .background(Color(uiColor: .systemGroupedBackground))
}

private struct PreviewOption: Identifiable {
    let id: String
}
