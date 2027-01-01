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
/// With Reduce Motion on, the selection changes in place. The row scrolls to keep the
/// selected chip in the middle.
///
/// Give it the full width of the screen: it insets its own ends and scrolls edge to edge.
struct ChipPicker<Option: Identifiable, ChipLabel: View>: View {
    private let title: LocalizedStringKey
    private let options: [Option]
    @Binding private var selection: Option.ID
    private let horizontalMargin: CGFloat
    private let isEnabled: (Option) -> Bool
    private let onReachEnd: (() -> Void)?
    private let label: (Option) -> ChipLabel

    @State private var width: CGFloat = 0
    /// Bumped for each change between two chips; plays the lift.
    @State private var liftTrigger = 0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.controlFill) private var controlFill

    /// - Parameters:
    ///   - title: What is being picked, for VoiceOver.
    ///   - horizontalMargin: The scrolling content's side margins. Pass 0 inside a
    ///     container that already has them.
    ///   - onReachEnd: Called when someone scrolls to the last chip, for a row that can
    ///     load more of them.
    ///   - label: Drawn twice, once per colour, so it must depend only on the option. Leave
    ///     its main text's colour unset so that it inverts under the pill.
    init(
        _ title: LocalizedStringKey,
        options: [Option],
        selection: Binding<Option.ID>,
        horizontalMargin: CGFloat = Space.gutter,
        isEnabled: @escaping (Option) -> Bool = { _ in true },
        onReachEnd: (() -> Void)? = nil,
        @ViewBuilder label: @escaping (Option) -> ChipLabel
    ) {
        self.title = title
        self.options = options
        _selection = selection
        self.horizontalMargin = horizontalMargin
        self.isEnabled = isEnabled
        self.onReachEnd = onReachEnd
        self.label = label
    }

    var body: some View {
        ScrollViewReader { scroller in
            ScrollView(.horizontal) {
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
            .scrollIndicators(.hidden)
            .contentMargins(.horizontal, horizontalMargin, for: .scrollContent)
            // The lifted pill and its shadow reach past the row.
            .scrollClipDisabled()
            .onScrollGeometryChange(for: Bool.self) { geometry in
                // A short row counts once it is pulled, not for just being all on screen.
                let offset = geometry.contentOffset.x + geometry.contentInsets.leading
                return offset > 1 && geometry.visibleRect.maxX > geometry.contentSize.width - 60
            } action: { _, isAtEnd in
                if isAtEnd { onReachEnd?() }
            }
            .onChange(of: selection) { oldValue, newValue in
                withAnimation(Motion.unless(reduceMotion, Motion.move)) {
                    scroller.scrollTo(ChipID(value: newValue), anchor: .center)
                }
                let ids = options.map(\.id)
                guard !reduceMotion, ids.contains(oldValue), ids.contains(newValue) else { return }
                liftTrigger += 1
            }
            .onAppear { scroller.scrollTo(ChipID(value: selection), anchor: .center) }
            .onGeometryChange(for: CGFloat.self, of: \.size.width) { width = $0 }
            // Opening, closing or turning the phone leaves the row scrolled as it was.
            .task(id: width) {
                // Until the new width has settled.
                do { try await Task.sleep(for: .milliseconds(250)) } catch { return }
                withAnimation(Motion.unless(reduceMotion, Motion.move)) {
                    scroller.scrollTo(ChipID(value: selection), anchor: .center)
                }
            }
        }
        .sensoryFeedback(.selection, trigger: selection)
        .accessibilityElement(children: .contain)
        .accessibilityLabel(title)
        .accessibilityAddTraits(.isTabBar)
    }

    private var chips: some View {
        HStack(spacing: 8) {
            ForEach(options) { option in
                let isSelected = option.id == selection
                Button {
                    // Not in `withAnimation`: the pill has its own animation, and so does
                    // what the selection shows.
                    if !isSelected { selection = option.id }
                } label: {
                    chipContent(option)
                        .foregroundStyle(Color.ink)
                        .background(controlFill, in: .capsule)
                        .anchorPreference(key: ChipBoundsKey.self, value: .bounds) {
                            [AnyHashable(option.id): $0]
                        }
                        .frame(minHeight: 44)
                        .contentShape(.rect)
                }
                .buttonStyle(PressableStyle())
                .disabled(!isEnabled(option))
                .accessibilityAddTraits(isSelected ? .isSelected : [])
                .id(ChipID(value: option.id))
            }
        }
    }

    /// Sets the chips apart from their copies in the pill, which `ForEach` gives the same
    /// ids. `scrollTo` could otherwise centre on one of those.
    private struct ChipID: Hashable {
        let value: Option.ID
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
                    .foregroundStyle(Color.ink)
                    .shadow(
                        color: .black.opacity(0.34 * min(max(lift, 0), 1)),
                        radius: 7 * max(lift, 0),
                        y: 5 * max(lift, 0)
                    )

                // The same labels in the opposite colour scheme, showing only through the pill.
                // Never scaled with it: they have to lie exactly over the ones in the row,
                // or letters are cut in two at the pill's edge.
                HStack(spacing: 8) {
                    ForEach(options) { option in
                        chipContent(option)
                            .frame(minHeight: 44)
                    }
                }
                .foregroundStyle(Color.ink)
                .environment(\.colorScheme, colorScheme == .dark ? .light : .dark)
                .frame(width: rowSize.width, height: rowSize.height)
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
    .background(Color.canvas)
}

private struct PreviewOption: Identifiable {
    let id: String
}
