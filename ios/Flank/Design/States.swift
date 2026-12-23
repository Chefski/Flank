//
//  States.swift
//  Flank
//
//  What a list shows when it isn't showing rows: loading, empty, failed, saved data and
//  the end of the page.
//

import SwiftUI

extension Motion {
    /// The slow breathing of placeholders while something loads. Repeats.
    static let breathe = Animation.easeInOut(duration: breatheDuration)
    fileprivate static let breatheDuration: TimeInterval = 1.1
}

// MARK: - Empty and failed

/// Nothing to show: a drawing, one bold line, one grey line and at most one action.
struct EmptyState: View {
    private let illustration: Illustration
    private let title: Text
    private let message: Text?
    private let actionTitle: LocalizedStringKey?
    private let action: (() -> Void)?

    init(
        _ illustration: Illustration,
        title: LocalizedStringKey,
        message: LocalizedStringKey? = nil,
        actionTitle: LocalizedStringKey? = nil,
        action: (() -> Void)? = nil
    ) {
        self.init(
            illustration, title: Text(title), message: message.map { Text($0) },
            actionTitle: actionTitle, action: action
        )
    }

    /// For text that is already localised, or that the API sent.
    @_disfavoredOverload
    init(
        _ illustration: Illustration,
        title: String,
        message: String? = nil,
        actionTitle: LocalizedStringKey? = nil,
        action: (() -> Void)? = nil
    ) {
        self.init(
            illustration, title: Text(title), message: message.nilIfBlank.map { Text($0) },
            actionTitle: actionTitle, action: action
        )
    }

    fileprivate init(
        _ illustration: Illustration,
        title: Text,
        message: Text?,
        actionTitle: LocalizedStringKey?,
        action: (() -> Void)?
    ) {
        self.illustration = illustration
        self.title = title
        self.message = message
        self.actionTitle = actionTitle
        self.action = action
    }

    var body: some View {
        VStack(spacing: 0) {
            IllustrationView(illustration)
                .padding(.bottom, 20)
            VStack(spacing: 6) {
                title
                    .font(.title3.weight(.bold))
                    .foregroundStyle(Color.ink)
                message?
                    .font(.callout)
                    .foregroundStyle(Color.inkSoft)
            }
            .accessibilityElement(children: .combine)
            if let actionTitle, let action {
                Button(actionTitle, action: action)
                    .buttonStyle(.pillSmallQuiet)
                    .padding(.top, 20)
            }
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: 300)
        .frame(maxWidth: .infinity)
        .padding(.vertical, 40)
    }
}

/// A list that couldn't load and has nothing saved to show instead.
struct FailureState: View {
    private let title: Text
    private let message: String
    private let retryable: Bool
    private let retry: () -> Void

    init(title: LocalizedStringKey, message: String, retryable: Bool, retry: @escaping () -> Void) {
        self.title = Text(title)
        self.message = message
        self.retryable = retryable
        self.retry = retry
    }

    @_disfavoredOverload
    init(title: String, message: String, retryable: Bool, retry: @escaping () -> Void) {
        self.title = Text(title)
        self.message = message
        self.retryable = retryable
        self.retry = retry
    }

    var body: some View {
        EmptyState(
            .cloud,
            title: title,
            message: message.nilIfBlank.map { Text($0) },
            actionTitle: retryable ? "Try again" : nil,
            action: retryable ? retry : nil
        )
    }
}

// MARK: - Notices

/// One quiet line about the content below it, such as part of a page being missing.
struct Notice: View {
    private let text: Text
    private let systemImage: String
    private let detail: String?

    init(_ text: LocalizedStringKey, systemImage: String = "exclamationmark.circle", detail: String? = nil) {
        self.text = Text(text)
        self.systemImage = systemImage
        self.detail = detail
    }

    @_disfavoredOverload
    init(_ text: String, systemImage: String = "exclamationmark.circle", detail: String? = nil) {
        self.text = Text(text)
        self.systemImage = systemImage
        self.detail = detail
    }

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            Image(systemName: systemImage)
                .imageScale(.medium)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                text
                    .fontWeight(.medium)
                if let detail = detail.nilIfBlank {
                    Text(detail)
                }
            }
        }
        .font(.footnote)
        .foregroundStyle(Color.inkSoft)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }
}

/// Shown above a list's saved copy after a refresh failed. It only says "Offline" when
/// the connection was the problem; otherwise it gives the reason, such as a server
/// error, so a broken data service isn't mistaken for no signal.
struct SavedDataNotice: View {
    let offlineText: LocalizedStringKey
    let failedText: LocalizedStringKey
    let message: String
    let isOffline: Bool

    var body: some View {
        Notice(
            isOffline ? offlineText : failedText,
            systemImage: isOffline ? "icloud.slash" : "exclamationmark.icloud",
            detail: isOffline ? nil : message
        )
    }
}

// MARK: - Skeletons

extension View {
    /// Makes the skeletons inside breathe together and read as a single "Loading" to
    /// VoiceOver. Skeletons outside a group do this on their own.
    func skeletonGroup() -> some View {
        modifier(SkeletonModifier())
    }
}

private extension EnvironmentValues {
    @Entry var isInSkeletonGroup = false
}

private struct SkeletonModifier: ViewModifier {
    @Environment(\.isInSkeletonGroup) private var isInGroup
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func body(content: Content) -> some View {
        if isInGroup {
            content
        } else {
            breathing(content.environment(\.isInSkeletonGroup, true))
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("Loading")
        }
    }

    @ViewBuilder
    private func breathing(_ content: some View) -> some View {
        // The stronger grey at part strength: `surface` itself would vanish at the low
        // point of each breath.
        if reduceMotion {
            content.opacity(0.7)
        } else {
            content.modifier(Breathing())
        }
    }
}

/// Scoped to the opacity: a `phaseAnimator` also catches the layout settling as a screen
/// first appears, and slides the placeholders into place at breathing speed.
private struct Breathing: ViewModifier {
    @State private var isLow = false

    func body(content: Content) -> some View {
        content
            .animation(Motion.breathe) { view in
                view.opacity(isLow ? 0.4 : 0.8)
            }
            .alternating($isLow, every: Motion.breatheDuration)
    }
}

/// A soft bar as tall as a line of text in the font around it.
private struct SkeletonLine: View {
    let width: CGFloat

    var body: some View {
        Text(verbatim: "0")
            .hidden()
            .frame(maxWidth: width, alignment: .leading)
            .overlay {
                Capsule()
                    .fill(Color.surfaceStrong)
                    .padding(.vertical, 3)
            }
    }
}

/// A `ListRow` that hasn't loaded, with exactly its geometry.
struct SkeletonRow: View {
    /// Whether the real row has a value on the right.
    var showsTrailing = true
    /// Whether the real row has a visual on the left.
    var showsLeading = true
    /// Varies the line lengths, so a list doesn't look like a stamp.
    var index = 0

    private static let titleWidths: [CGFloat] = [148, 112, 168, 126]
    private static let subtitleWidths: [CGFloat] = [96, 132, 84, 116]

    var body: some View {
        Group {
            if showsLeading {
                ListRowLayout { circle } text: { lines } trailing: { value }
            } else {
                ListRowLayout { EmptyView() } text: { lines } trailing: { value }
            }
        }
        .modifier(SkeletonModifier())
    }

    private var circle: some View {
        Circle()
            .fill(Color.surfaceStrong)
            .frame(width: ListRowMetrics.visual, height: ListRowMetrics.visual)
    }

    @ViewBuilder
    private var lines: some View {
        SkeletonLine(width: Self.titleWidths[index % Self.titleWidths.count])
            .font(ListRowMetrics.titleFont)
        SkeletonLine(width: Self.subtitleWidths[index % Self.subtitleWidths.count])
            .font(ListRowMetrics.subtitleFont)
    }

    @ViewBuilder
    private var value: some View {
        if showsTrailing {
            SkeletonLine(width: 40)
        }
    }
}

/// A list that hasn't loaded, fading out towards the bottom.
struct SkeletonRows: View {
    private let count: Int
    private let showsLeading: Bool
    private let showsTrailing: Bool

    init(count: Int = 6, showsLeading: Bool = true, showsTrailing: Bool = true) {
        self.count = max(1, count)
        self.showsLeading = showsLeading
        self.showsTrailing = showsTrailing
    }

    var body: some View {
        VStack(spacing: 0) {
            ForEach(0..<count, id: \.self) { index in
                SkeletonRow(showsTrailing: showsTrailing, showsLeading: showsLeading, index: index)
                    .opacity(1 - 0.75 * Double(index) / Double(count))
            }
        }
        .skeletonGroup()
    }
}

/// A card that hasn't loaded, such as the match card.
struct SkeletonCard: View {
    let height: CGFloat
    var cornerRadius = Radius.large

    var body: some View {
        RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
            .fill(Color.surfaceStrong)
            .frame(height: height)
            .modifier(SkeletonModifier())
    }
}

/// A `StatGrid` that hasn't loaded.
struct SkeletonTiles: View {
    var count = 3

    var body: some View {
        StatGrid {
            ForEach(0..<count, id: \.self) { _ in
                StatTileLayout {
                    Text(verbatim: "0").hidden()
                } label: {
                    Text(verbatim: "0").hidden()
                }
            }
        }
        .environment(\.controlFill, .surfaceStrong)
        .modifier(SkeletonModifier())
    }
}

// MARK: - Paging

/// The bottom of a paged list: bouncing dots while a page loads, a retry after a failure,
/// or a button for the next page. Shows nothing once the list has ended.
struct PagingFooter: View {
    private let isLoading: Bool
    private let error: String?
    private let canLoadMore: Bool
    private let title: LocalizedStringKey
    private let loadsAutomatically: Bool
    private let action: (_ automatic: Bool) -> Void

    /// - Parameters:
    ///   - loadsAutomatically: Turn off while the list is filtered: a page can add no
    ///     visible rows, so the footer would stay on screen and load page after page.
    ///   - action: Called with true when scrolling asked for the page, false for a tap.
    init(
        paging: ListPaging,
        title: LocalizedStringKey,
        loadsAutomatically: Bool = true,
        action: @escaping (_ automatic: Bool) -> Void
    ) {
        self.init(
            // Also covers a refresh, so the button appears (and loads) after it.
            isLoading: paging.isLoadingMore || (paging.isRefreshing && paging.canLoadMore),
            error: paging.error,
            canLoadMore: paging.canLoadMore,
            title: title,
            loadsAutomatically: loadsAutomatically,
            action: action
        )
    }

    /// For stores that don't page through `ListPaging`, such as events.
    init(
        isLoading: Bool,
        error: String?,
        canLoadMore: Bool,
        title: LocalizedStringKey,
        loadsAutomatically: Bool = true,
        action: @escaping (_ automatic: Bool) -> Void
    ) {
        self.isLoading = isLoading
        self.error = error
        self.canLoadMore = canLoadMore
        self.title = title
        self.loadsAutomatically = loadsAutomatically
        self.action = action
    }

    var body: some View {
        if isLoading {
            BouncingDots()
                .frame(maxWidth: .infinity, minHeight: 44)
                .padding(.vertical, 12)
                .accessibilityElement()
                .accessibilityLabel("Loading more")
        } else if let error {
            VStack(spacing: 12) {
                Text(error)
                    .font(.footnote)
                    .foregroundStyle(Color.inkSoft)
                    .multilineTextAlignment(.center)
                Button("Try again") { action(false) }
                    .buttonStyle(.pillSmallQuiet)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 12)
        } else if canLoadMore {
            Button(title) { action(false) }
                .buttonStyle(.pillSmallQuiet)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 12)
                .onAppear {
                    if loadsAutomatically { action(true) }
                }
        }
    }
}

/// Three dots hopping one after another. Under Reduce Motion they take turns fading.
struct BouncingDots: View {
    var color = Color.inkFaint
    var size: CGFloat = 9

    private static let period = 1.1

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        TimelineView(.animation) { timeline in
            let time = timeline.date.timeIntervalSinceReferenceDate
            HStack(spacing: size * 0.7) {
                ForEach(0..<3, id: \.self) { index in
                    let lift = Self.lift(at: time - Double(index) * 0.14)
                    Circle()
                        .fill(color)
                        .frame(width: size, height: size)
                        .opacity(reduceMotion ? 0.45 + 0.55 * lift : 1)
                        .offset(y: reduceMotion ? 0 : size * (0.35 - 0.9 * lift))
                }
            }
        }
    }

    /// 0 on the ground, 1 at the top: one soft hop, then a rest before the next.
    private static func lift(at time: Double) -> Double {
        let progress = (time / period).truncatingRemainder(dividingBy: 1)
        guard progress < 0.6 else { return 0 }
        let wave = sin(progress / 0.6 * .pi)
        return wave * wave
    }
}
