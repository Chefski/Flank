//
//  Lists.swift
//  Flank
//
//  Rows, section titles and thumbnails. Nothing here adds the page gutter: the screen
//  pads its content by `Space.gutter` once.
//

import SwiftUI

// MARK: - Row

/// The basic row: a 44pt visual, a bold title with one grey line, and one value.
///
/// Purely visual, so wrap it in a `NavigationLink` or `Button`. Titles are taken as they
/// are, because most are names; use `String(localized:)` for the app's own words.
struct ListRow<Leading: View, Trailing: View>: View {
    private let title: String
    private let subtitle: String?
    private let leading: Leading
    private let trailing: Trailing

    init(
        title: String,
        subtitle: String? = nil,
        @ViewBuilder leading: () -> Leading,
        @ViewBuilder trailing: () -> Trailing
    ) {
        self.title = title
        self.subtitle = subtitle
        self.leading = leading()
        self.trailing = trailing()
    }

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        ListRowLayout {
            leading
        } text: {
            Text(title)
                .font(ListRowMetrics.titleFont)
                .foregroundStyle(Color.ink)
                // A single long word can only wrap by breaking apart, so it shrinks instead.
                .lineLimit(dynamicTypeSize.isAccessibilitySize ? nil : title.contains(" ") ? 2 : 1)
                .minimumScaleFactor(0.8)
            if let subtitle = subtitle.nilIfBlank {
                Text(subtitle)
                    .font(ListRowMetrics.subtitleFont)
                    .foregroundStyle(Color.inkSoft)
                    .lineLimit(dynamicTypeSize.isAccessibilitySize ? nil : 1)
            }
        } trailing: {
            trailing
        }
        .accessibilityElement(children: .combine)
    }
}

extension ListRow where Leading == EmptyView {
    /// Label the closure (`trailing: { … }`): a bare one is taken as the leading visual.
    @_disfavoredOverload
    init(title: String, subtitle: String? = nil, @ViewBuilder trailing: () -> Trailing) {
        self.init(title: title, subtitle: subtitle, leading: { EmptyView() }, trailing: trailing)
    }
}

extension ListRow where Trailing == EmptyView {
    init(title: String, subtitle: String? = nil, @ViewBuilder leading: () -> Leading) {
        self.init(title: title, subtitle: subtitle, leading: leading, trailing: { EmptyView() })
    }
}

extension ListRow where Leading == EmptyView, Trailing == EmptyView {
    init(title: String, subtitle: String? = nil) {
        self.init(title: title, subtitle: subtitle, leading: { EmptyView() }, trailing: { EmptyView() })
    }
}

enum ListRowMetrics {
    static let visual: CGFloat = 44
    static let gap: CGFloat = 14
    static let lineSpacing: CGFloat = 2
    static let titleFont = Font.body.weight(.bold)
    static let subtitleFont = Font.subheadline
}

/// The row's geometry, shared with `SkeletonRow` so loaded content lands exactly where
/// its placeholder was.
struct ListRowLayout<Leading: View, Label: View, Trailing: View>: View {
    @ViewBuilder let leading: Leading
    @ViewBuilder let text: Label
    @ViewBuilder let trailing: Trailing

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        let stacked = dynamicTypeSize.isAccessibilitySize
        HStack(alignment: stacked ? .top : .center, spacing: ListRowMetrics.gap) {
            if Leading.self != EmptyView.self {
                leading
                    .frame(minWidth: ListRowMetrics.visual, minHeight: ListRowMetrics.visual)
            }
            if stacked {
                VStack(alignment: .leading, spacing: 6) {
                    texts
                    value
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            } else {
                texts
                    .frame(maxWidth: .infinity, alignment: .leading)
                value
                    .multilineTextAlignment(.trailing)
                    .lineLimit(1)
                    .layoutPriority(1)
            }
        }
        .multilineTextAlignment(.leading)
        .frame(minHeight: ListRowMetrics.visual)
        .padding(.vertical, Space.row)
        .contentShape(.rect)
    }

    private var texts: some View {
        VStack(alignment: .leading, spacing: ListRowMetrics.lineSpacing) { text }
    }

    @ViewBuilder
    private var value: some View {
        if Trailing.self != EmptyView.self {
            trailing
                .font(.body.weight(.semibold).monospacedDigit())
                .foregroundStyle(Color.ink)
        }
    }
}

// MARK: - Section title

/// Heading of a section, with room for one quiet value or action on the right.
struct SectionTitle<Trailing: View>: View {
    private let title: Text
    private let trailing: Trailing

    init(_ title: LocalizedStringKey, @ViewBuilder trailing: () -> Trailing) {
        self.title = Text(title)
        self.trailing = trailing()
    }

    @_disfavoredOverload
    init(_ title: String, @ViewBuilder trailing: () -> Trailing) {
        self.title = Text(title)
        self.trailing = trailing()
    }

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .firstTextBaseline, spacing: 12) {
                heading.lineLimit(1)
                Spacer(minLength: 0)
                accessory
            }
            VStack(alignment: .leading, spacing: 4) {
                heading
                accessory
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var heading: some View {
        title
            .font(.title3.weight(.bold))
            .foregroundStyle(Color.ink)
            .accessibilityAddTraits(.isHeader)
    }

    private var accessory: some View {
        trailing
            .font(.subheadline.weight(.medium).monospacedDigit())
            .foregroundStyle(Color.inkSoft)
    }
}

extension SectionTitle where Trailing == EmptyView {
    init(_ title: LocalizedStringKey) {
        self.init(title) { EmptyView() }
    }

    @_disfavoredOverload
    init(_ title: String) {
        self.init(title) { EmptyView() }
    }
}

extension SectionTitle where Trailing == Text {
    init(_ title: LocalizedStringKey, trailing: String) {
        self.init(title) { Text(trailing) }
    }

    @_disfavoredOverload
    init(_ title: String, trailing: String) {
        self.init(title) { Text(trailing) }
    }
}

// MARK: - Thumbnail

/// A soft round holder for a remote picture: circles for people and teams, rounded
/// squares for events and flags. Decorative; the row's text names what it shows.
struct RoundThumb: View {
    enum Kind {
        /// A photo, cropped to fill the circle.
        case person
        /// A logo, inset so its corners stay inside the circle.
        case team
        /// A logo in a rounded square.
        case event
    }

    private enum Picture {
        case remote(V3Image, fallback: String?)
        case emoji(String)
    }

    private let kind: Kind
    private let picture: Picture
    private let name: String?
    private let size: CGFloat

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.controlFill) private var fill
    @State private var measured: Measured?

    private struct Measured {
        let logo: String?
        let tone: LogoTone?
    }

    /// - Parameter name: Whose picture it is. Its first letter stands in when there is
    ///   no picture; events always fall back to a trophy.
    init(_ kind: Kind, url: String?, name: String? = nil, size: CGFloat = 44) {
        self.kind = kind
        picture = .remote(.emptyValue, fallback: url)
        self.name = name
        self.size = size
    }

    /// Picks the light or dark variant of the logo to suit the appearance.
    init(_ kind: Kind, image: V3Image, fallbackURL: String? = nil, name: String? = nil, size: CGFloat = 44) {
        self.kind = kind
        picture = .remote(image, fallback: fallbackURL)
        self.name = name
        self.size = size
    }

    /// A country's flag, as an emoji.
    init(flag: String, size: CGFloat = 44) {
        kind = .event
        picture = .emoji(flag)
        name = nil
        self.size = size
    }

    var body: some View {
        content
            .frame(width: size, height: size)
            .background(isLight ? Color.white : fill)
            .environment(\.colorScheme, isLight ? .light : colorScheme)
            .clipShape(.rect(cornerRadius: cornerRadius, style: .continuous))
            .accessibilityHidden(true)
            .task(id: logo) {
                guard kind != .person, colorScheme == .dark,
                      LogoColorSampler.cachedTone(for: logo) == nil else { return }
                let logo = logo
                let tone = await LogoColorSampler.tone(for: logo)
                guard !Task.isCancelled else { return }
                measured = Measured(logo: logo, tone: tone)
            }
    }

    private var logo: String? {
        guard case .remote(let image, let fallback) = picture else { return nil }
        return image.preferred(for: colorScheme) ?? fallback
    }

    /// The whole holder turns light behind a dark, coloured logo in dark mode, as in
    /// `TeamMark`, instead of `logoContrast` putting a second tile inside it.
    private var isLight: Bool {
        guard kind != .person, colorScheme == .dark, let logo else { return false }
        return (LogoColorSampler.cachedTone(for: logo) ?? (measured?.logo == logo ? measured?.tone : nil)) == .darkColored
    }

    private var cornerRadius: CGFloat {
        switch kind {
        case .person, .team: size / 2
        case .event: min(size * 0.32, Radius.medium)
        }
    }

    @ViewBuilder
    private var content: some View {
        switch picture {
        case .emoji(let emoji):
            Text(emoji)
                .font(.system(size: size * 0.56))
        case .remote(let image, let fallback):
            remote(image.preferred(for: colorScheme) ?? fallback)
        }
    }

    @ViewBuilder
    private func remote(_ logo: String?) -> some View {
        if let url = VLRAPI.imageURL(from: logo) {
            RemoteImage(url, size: kind == .person ? .portrait : .logo, animation: Motion.reduced) { phase in
                switch phase {
                case .success(let image):
                    if kind == .person {
                        image.resizable().scaledToFill()
                    } else {
                        image
                            .resizable()
                            .scaledToFit()
                            .logoContrast(for: logo)
                            .padding(size * (kind == .team ? 0.2 : 0.16))
                    }
                case .failure:
                    placeholder
                case .empty:
                    // Blank rather than the initial, which would flash on every scroll.
                    Color.clear
                }
            }
        } else {
            placeholder
        }
    }

    @ViewBuilder
    private var placeholder: some View {
        if kind != .event, let initial = name.nilIfBlank?.first {
            Text(String(initial).uppercased())
                .font(.allo(fixedSize: size * 0.42).weight(.bold))
                .foregroundStyle(Color.inkSoft)
        } else {
            Image(systemName: symbol)
                .font(.system(size: size * 0.38, weight: .semibold))
                .foregroundStyle(Color.inkFaint)
        }
    }

    private var symbol: String {
        switch kind {
        case .person: "person.fill"
        case .team: "person.2.fill"
        case .event: "trophy.fill"
        }
    }
}

// MARK: - Grouping

/// A plain grouped container, for the few places that need one. Quiet fills inside step
/// up a shade, so thumbnails, tiles and pills don't disappear into it.
struct SurfaceCard<Content: View>: View {
    private let padding: CGFloat
    private let content: Content

    init(padding: CGFloat = 18, @ViewBuilder content: () -> Content) {
        self.padding = padding
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) { content }
            .environment(\.controlFill, .surfaceStrong)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(padding)
            .background(Color.surface, in: .rect(cornerRadius: Radius.medium, style: .continuous))
    }
}

// MARK: - First appearance

extension View {
    /// Eases the first rows of a list up into place, one after another, when the list
    /// first loads. Rows that scroll in or arrive with a refresh are simply there.
    ///
    /// Put `.entranceScope()` on the screen so rows know whether their list has already
    /// made its entrance; without it, each row only remembers its own.
    ///
    /// - Parameter list: Tells lists on one screen apart, such as the segments of a
    ///   switcher, so that each gets its own entrance.
    func appearIn(index: Int, list: String = "") -> some View {
        modifier(AppearInModifier(index: index, list: list))
    }

    /// Remembers which lists below have made their entrance; see `appearIn(index:list:)`.
    func entranceScope() -> some View {
        modifier(EntranceScopeModifier())
    }
}

/// Not observable on purpose: rows ask once as they are created, and nothing should
/// redraw when the answer changes.
@MainActor
final class EntranceLog {
    /// Rows laid out this soon after a list's first row belong to the same load.
    private static let window: Duration = .milliseconds(300)

    private var firstRows: [String: ContinuousClock.Instant] = [:]

    func isOver(for list: String) -> Bool {
        guard let first = firstRows[list] else { return false }
        return first.duration(to: .now) > Self.window
    }

    func begin(_ list: String) {
        if firstRows[list] == nil { firstRows[list] = .now }
    }
}

private extension EnvironmentValues {
    @Entry var entranceLog: EntranceLog?
}

private struct EntranceScopeModifier: ViewModifier {
    @State private var log = EntranceLog()

    func body(content: Content) -> some View {
        content.environment(\.entranceLog, log)
    }
}

private struct AppearInModifier: ViewModifier {
    /// As many rows as fit on the tallest phone, so none is there before the ones above it.
    private static let limit = 10

    let index: Int
    let list: String

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.entranceLog) private var log
    @State private var hasArrived = false

    private var isWaiting: Bool {
        !hasArrived && index < Self.limit && !reduceMotion && log?.isOver(for: list) != true
    }

    func body(content: Content) -> some View {
        let isWaiting = isWaiting
        content
            .opacity(isWaiting ? 0 : 1)
            .offset(y: isWaiting ? 12 : 0)
            .onAppear {
                guard !hasArrived else { return }
                log?.begin(list)
                if isWaiting {
                    withAnimation(Motion.settle.delay(Double(index) * 0.045)) { hasArrived = true }
                } else {
                    hasArrived = true
                }
            }
    }
}
