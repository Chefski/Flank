//
//  Controls.swift
//  Flank
//
//  Everything that gets pressed: row and card feedback, pills, round icon buttons,
//  the switch, and choices. Tabs live in TextTabs.swift and ChipPicker.swift, trays in
//  Tray.swift.
//

import SwiftUI

extension Color {
    /// `surface` for controls inside a tray. In dark mode the tray is lighter than
    /// `surface`, so quiet fills have to step up to stay visible.
    static let raisedSurface = Color(light: 0xF5F5F7, dark: 0x2A2A2D)
    /// `surface` for controls at the top of a screen, where the glow shows through them. On
    /// the bare canvas it looks the same.
    static let clearSurface = Color(uiColor: UIColor { traits in
        traits.userInterfaceStyle == .dark ? UIColor(white: 1, alpha: 0.1) : UIColor(white: 0, alpha: 0.04)
    })
}

extension EnvironmentValues {
    /// The quiet fill controls sit on. Trays swap it for `raisedSurface`, and what sits on
    /// the glow for `clearSurface`.
    @Entry var controlFill: Color = .surface
}

// MARK: - Press feedback

/// The app's tap feedback for anything that isn't a pill: the content gives a little
/// under the finger, and rows also light up behind.
struct PressableStyle: ButtonStyle {
    enum Kind {
        /// A list row. The highlight reaches a little past the content, so the content
        /// itself can stay aligned with the page.
        case row
        /// Something with a fill of its own.
        case card
    }

    private let kind: Kind

    init(_ kind: Kind = .card) {
        self.kind = kind
    }

    func makeBody(configuration: Configuration) -> some View {
        PressableLabel(label: configuration.label, isPressed: configuration.isPressed, kind: kind)
    }
}

private struct PressableLabel<Label: View>: View {
    let label: Label
    let isPressed: Bool
    let kind: PressableStyle.Kind

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.controlFill) private var controlFill

    var body: some View {
        label
            .contentShape(.rect)
            .background {
                if kind == .row {
                    RoundedRectangle(cornerRadius: Radius.medium, style: .continuous)
                        .fill(controlFill)
                        .padding(.horizontal, -12)
                        .opacity(isPressed ? 1 : 0)
                }
            }
            .scaleEffect(isPressed && !reduceMotion ? pressedScale : 1)
            // A card has no highlight, so without the scale it needs another answer.
            .opacity(isPressed && reduceMotion && kind == .card ? 0.7 : 1)
            .animation(Motion.unless(reduceMotion, Motion.press), value: isPressed)
    }

    private var pressedScale: CGFloat {
        switch kind {
        case .row: 0.98
        case .card: 0.965
        }
    }
}

// MARK: - Pills

/// Solid capsules for actions: one `.pill` per screen or tray, quiet ones beside it.
struct PillButtonStyle: ButtonStyle {
    fileprivate let isQuiet: Bool
    fileprivate let isSmall: Bool

    func makeBody(configuration: Configuration) -> some View {
        PillLabel(
            label: configuration.label,
            isPressed: configuration.isPressed,
            isQuiet: isQuiet,
            isSmall: isSmall
        )
    }
}

extension ButtonStyle where Self == PillButtonStyle {
    /// The main action: solid, full width.
    static var pill: PillButtonStyle { PillButtonStyle(isQuiet: false, isSmall: false) }
    /// A second action of the same size.
    static var pillQuiet: PillButtonStyle { PillButtonStyle(isQuiet: true, isSmall: false) }
    /// A compact action that hugs its label.
    static var pillSmall: PillButtonStyle { PillButtonStyle(isQuiet: false, isSmall: true) }
    static var pillSmallQuiet: PillButtonStyle { PillButtonStyle(isQuiet: true, isSmall: true) }
}

private struct PillLabel<Label: View>: View {
    let label: Label
    let isPressed: Bool
    let isQuiet: Bool
    let isSmall: Bool

    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.controlFill) private var controlFill

    var body: some View {
        let animation = Motion.unless(reduceMotion, Motion.press)
        label
            .font(isSmall ? .subheadline : .headline)
            .fontWeight(.semibold)
            // Small pills sit side by side; past this size their words would break in two.
            .dynamicTypeSize(...(isSmall ? DynamicTypeSize.accessibility2 : .accessibility5))
            .multilineTextAlignment(.center)
            .contentTransition(reduceMotion ? .opacity : .numericText())
            // A style can't see what its label says, so it can't animate on that value.
            // This gives a label change an animation when the caller didn't.
            .transaction { transaction in
                if transaction.animation == nil, !transaction.disablesAnimations {
                    transaction.animation = Motion.unless(reduceMotion, Motion.select)
                }
            }
            // Only the words animate, not where the page puts the button.
            .geometryGroup()
            .foregroundStyle(isQuiet ? Color.ink.opacity(isEnabled ? 1 : 0.35) : Color.onInk)
            .padding(.horizontal, 16)
            .padding(.vertical, isSmall ? 8 : 14)
            .frame(maxWidth: isSmall ? nil : .infinity, minHeight: isSmall ? 36 : 54)
            .background(
                isQuiet ? controlFill : Color.ink.opacity(isEnabled ? 1 : 0.28),
                in: Capsule(style: .circular)
            )
            // The pill is down to its new width before the last letters of a longer label
            // have faded, which would leave them hanging in the air beside it.
            .clipped()
            .opacity(isPressed ? 0.88 : 1)
            .scaleEffect(isPressed && !reduceMotion ? (isSmall ? 0.95 : 0.97) : 1)
            .animation(animation, value: isPressed)
            .animation(animation, value: isEnabled)
            // Small pills are drawn at 36pt but still take a 44pt finger.
            .padding(.vertical, isSmall ? 4 : 0)
            .contentShape(.rect)
    }
}

// MARK: - Round icon button

/// A round button for one icon: favourite, share, back. Swap `systemImage` with `isOn`
/// ("star" / "star.fill") and the symbols morph; turning on also gets a small bounce.
struct CircleIconButton: View {
    private let systemImage: String
    private let label: LocalizedStringKey
    private let isOn: Bool
    private let tint: Color?
    private let action: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var bounce = 0

    /// - Parameters:
    ///   - label: What VoiceOver reads; the button shows no text.
    ///   - tint: The icon's colour while `isOn`. It is ink otherwise.
    init(
        systemImage: String,
        label: LocalizedStringKey,
        isOn: Bool = false,
        tint: Color? = nil,
        action: @escaping () -> Void
    ) {
        self.systemImage = systemImage
        self.label = label
        self.isOn = isOn
        self.tint = tint
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            CircleIcon(systemImage: systemImage, color: isOn ? (tint ?? .ink) : .ink, bounce: bounce)
        }
        .buttonStyle(PressableStyle(.card))
        .accessibilityLabel(Text(label))
        .accessibilityAddTraits(isOn ? .isSelected : [])
        .sensoryFeedback(.impact(weight: .light), trigger: isOn)
        .onChange(of: isOn) { _, isOn in
            if isOn, !reduceMotion { bounce += 1 }
        }
    }
}

/// `CircleIconButton` for a page outside the app.
struct CircleIconLink: View {
    let systemImage: String
    /// What VoiceOver reads; the link shows no text.
    let label: LocalizedStringKey
    let destination: URL

    var body: some View {
        Link(destination: destination) {
            CircleIcon(systemImage: systemImage)
        }
        .buttonStyle(PressableStyle(.card))
        .accessibilityLabel(Text(label))
    }
}

/// The face of a round icon button: 40pt drawn, 44pt to tap. Use `CircleIconButton` or
/// `CircleIconLink` where they fit; this is for controls that bring their own button,
/// such as `ShareLink`. Those need `.buttonStyle(PressableStyle(.card))` as well.
struct CircleIcon: View {
    let systemImage: String
    var color: Color = .ink
    /// Each new value makes the icon jump once.
    var bounce = 0

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.controlFill) private var controlFill
    @ScaledMetric(relativeTo: .body) private var iconSize: CGFloat = 16

    var body: some View {
        Image(systemName: systemImage)
            .font(.system(size: min(iconSize, 22), weight: .bold))
            .contentTransition(reduceMotion ? .opacity : .symbolEffect(.replace))
            .foregroundStyle(color)
            .keyframeAnimator(initialValue: 1.0, trigger: bounce) { icon, scale in
                icon.scaleEffect(scale)
            } keyframes: { _ in
                SpringKeyframe(1.32, duration: 0.14)
                SpringKeyframe(1, duration: 0.5, spring: Spring(duration: 0.5, bounce: 0.42))
            }
            .animation(Motion.unless(reduceMotion, Motion.pop), value: systemImage)
            .animation(Motion.unless(reduceMotion, Motion.select), value: color)
            .frame(width: 40, height: 40)
            .background(controlFill, in: .circle)
            .padding(2)
    }
}

// MARK: - Select button

/// A small capsule showing the current choice. Pressing it opens a tray of the others.
struct SelectButton: View {
    private let title: Text
    /// Tells one choice from another, so that a new one replaces the old.
    private let titleID: String
    private let label: LocalizedStringKey?
    private let action: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    /// - Parameter label: What is being chosen ("Region"), read by VoiceOver before
    ///   the current choice.
    init(title: LocalizedStringKey, label: LocalizedStringKey? = nil, action: @escaping () -> Void) {
        self.title = Text(title)
        titleID = String(describing: title)
        self.label = label
        self.action = action
    }

    /// For titles that are data, not copy.
    @_disfavoredOverload
    init(title: String, label: LocalizedStringKey? = nil, action: @escaping () -> Void) {
        self.title = Text(verbatim: title)
        titleID = title
        self.label = label
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            HStack(spacing: 6) {
                // The old choice is gone before the pill has closed in on it. Rolling its
                // letters over would leave the end of a longer name outside the pill.
                ZStack(alignment: .leading) {
                    title
                        .id(titleID)
                        .transition(.makingWay(reduceMotion: reduceMotion))
                }
                Image(systemName: "chevron.down")
                    .font(.system(size: 10, weight: .heavy))
                    .foregroundStyle(Color.inkSoft)
                    .accessibilityHidden(true)
            }
        }
        .buttonStyle(.pillSmallQuiet)
        .animation(Motion.unless(reduceMotion, Motion.select), value: titleID)
        .accessibilityLabel(label.map { Text($0) } ?? title)
        .accessibilityValue(label == nil ? Text(verbatim: "") : title)
    }
}

// MARK: - Toggle

/// The app's switch. The whole row is the target, label included.
struct FlankToggle: ToggleStyle {
    func makeBody(configuration: Configuration) -> some View {
        Button {
            configuration.isOn.toggle()
        } label: {
            configuration.label
        }
        .buttonStyle(SwitchRowStyle(isOn: configuration.isOn))
        .sensoryFeedback(.impact(weight: .light), trigger: configuration.isOn)
        .accessibilityRepresentation {
            Toggle(isOn: configuration.$isOn) { configuration.label }
        }
    }
}

extension ToggleStyle where Self == FlankToggle {
    static var flank: FlankToggle { FlankToggle() }
}

/// A button style because that is where the pressed state lives.
private struct SwitchRowStyle: ButtonStyle {
    let isOn: Bool

    func makeBody(configuration: Configuration) -> some View {
        SwitchRow(label: configuration.label, isOn: isOn, isPressed: configuration.isPressed)
    }
}

private struct SwitchRow<Label: View>: View {
    let label: Label
    let isOn: Bool
    let isPressed: Bool

    @Environment(\.labelsVisibility) private var labelsVisibility
    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// Keeps the knob stretched for the first part of its trip, however short the tap.
    @State private var isTravelling = false

    private let knob: CGFloat = 26

    var body: some View {
        HStack(spacing: 16) {
            if labelsVisibility != .hidden {
                label
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            track
        }
        .frame(minHeight: 44)
        .contentShape(.rect)
        .opacity(isEnabled ? 1 : 0.4)
    }

    private var track: some View {
        Capsule(style: .circular)
            .fill(isOn ? Color.positive : Color.inkFaint)
            .frame(width: 54, height: 32)
            .overlay(alignment: isOn ? .trailing : .leading) {
                Capsule(style: .circular)
                    .fill(.white)
                    .frame(width: isStretched ? knob + 7 : knob, height: knob)
                    .padding(3)
            }
            .animation(Motion.unless(reduceMotion, Motion.select), value: isOn)
            .animation(Motion.unless(reduceMotion, Motion.select), value: isStretched)
            .onChange(of: isOn) {
                isTravelling = true
                Task {
                    try? await Task.sleep(for: .milliseconds(140))
                    isTravelling = false
                }
            }
    }

    private var isStretched: Bool {
        (isPressed || isTravelling) && !reduceMotion
    }
}

// MARK: - Option row

/// One choice in a tray: an optional picture, the name, and a round check.
struct OptionRow<Leading: View>: View {
    private let title: Text
    private let subtitle: Text?
    private let isSelected: Bool
    private let action: () -> Void
    private let leading: Leading

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    init(
        title: LocalizedStringKey,
        subtitle: LocalizedStringKey? = nil,
        isSelected: Bool,
        action: @escaping () -> Void,
        @ViewBuilder leading: () -> Leading
    ) {
        self.title = Text(title)
        self.subtitle = subtitle.map { Text($0) }
        self.isSelected = isSelected
        self.action = action
        self.leading = leading()
    }

    /// For names that are data, not copy: teams, regions, players.
    @_disfavoredOverload
    init(
        title: String,
        subtitle: String? = nil,
        isSelected: Bool,
        action: @escaping () -> Void,
        @ViewBuilder leading: () -> Leading
    ) {
        self.title = Text(verbatim: title)
        self.subtitle = subtitle.map { Text(verbatim: $0) }
        self.isSelected = isSelected
        self.action = action
        self.leading = leading()
    }

    var body: some View {
        Button(action: action) {
            HStack(spacing: 14) {
                // Beside the name, or above it once the name needs the whole width.
                let layout = dynamicTypeSize.isAccessibilitySize
                    ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8))
                    : AnyLayout(HStackLayout(spacing: 14))
                layout {
                    leading
                        .accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: 2) {
                        title
                            .font(.body.weight(.semibold))
                            .foregroundStyle(Color.ink)
                        subtitle?
                            .font(.subheadline)
                            .foregroundStyle(Color.inkSoft)
                    }
                    .multilineTextAlignment(.leading)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                CheckCircle(isOn: isSelected)
            }
            .padding(.vertical, Space.row)
            .frame(minHeight: 52)
        }
        .buttonStyle(PressableStyle(.row))
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(isSelected ? [.isButton, .isSelected] : .isButton)
        .sensoryFeedback(.selection, trigger: isSelected) { _, isSelected in isSelected }
    }
}

extension OptionRow where Leading == EmptyView {
    init(
        title: LocalizedStringKey,
        subtitle: LocalizedStringKey? = nil,
        isSelected: Bool,
        action: @escaping () -> Void
    ) {
        self.init(title: title, subtitle: subtitle, isSelected: isSelected, action: action) { EmptyView() }
    }

    @_disfavoredOverload
    init(title: String, subtitle: String? = nil, isSelected: Bool, action: @escaping () -> Void) {
        self.init(title: title, subtitle: subtitle, isSelected: isSelected, action: action) { EmptyView() }
    }
}

/// An empty ring that fills in with a tick.
struct CheckCircle: View {
    let isOn: Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ScaledMetric(relativeTo: .body) private var scaledSize: CGFloat = 24

    private var size: CGFloat { min(scaledSize, 36) }

    var body: some View {
        ZStack {
            Circle()
                .strokeBorder(Color.inkFaint, lineWidth: 2)
            Circle()
                .fill(Color.ink)
                .overlay {
                    Image(systemName: "checkmark")
                        .font(.system(size: size * 0.46, weight: .heavy))
                        .foregroundStyle(Color.onInk)
                }
                .scaleEffect(isOn || reduceMotion ? 1 : 0.4)
                .opacity(isOn ? 1 : 0)
        }
        .frame(width: size, height: size)
        // Popping in is the reward; the one losing its tick just steps back.
        .animation(Motion.unless(reduceMotion, isOn ? Motion.pop : Motion.press), value: isOn)
        .accessibilityHidden(true)
    }
}
