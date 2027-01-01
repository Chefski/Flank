//
//  Screen.swift
//  Flank
//
//  The two kinds of screen: `ScreenScaffold` for the root of a tab and
//  `.detailScreen(title:)` for anything pushed from it.
//

import SwiftUI

// MARK: - Tab roots

/// The root screen of a tab: a big title that shrinks into a thin bar as you scroll,
/// round buttons that stay put, and room at the end for the dock.
///
/// Put it directly inside the tab's `NavigationStack`:
///
///     NavigationStack {
///         ScreenScaffold("Matches") {
///             LazyVStack { ForEach(matches) { MatchRow($0) } }
///         } trailing: {
///             CircleIconButton(systemImage: "gearshape", label: "Settings") { … }
///         } pinned: {
///             ChipPicker(…)
///         }
///         .refreshable { await reload() }
///         .navigationDestination(for: …) { … }
///     }
///
/// - `content` goes into a leading-aligned stack that spans the full width, so rows add
///   `Space.gutter` themselves and horizontal scrollers can reach the edges.
/// - The stack isn't lazy, so a long list brings one `LazyVStack` of its own. Never nest
///   two: SwiftUI then redraws every row on screen on every frame of a scroll.
/// - `trailing` and `pinned` are optional. `trailing` goes in the rail where there is one;
///   see `rail(buttons:)`. `pinned` scrolls with the content until it
///   meets the bar, then sticks below it. It gets the gutter and a canvas background.
/// - `lead` goes above `pinned`, for a hero that scrolls away first. Like `content` it
///   spans the full width and adds its own gutter.
/// - `glow` is the light at its top. It fades as the screen scrolls.
/// - It hides the system navigation bar and scrolls to the top when the tab is tapped
///   again. Screens pushed from it hide the dock without doing anything themselves.
/// - Don't wrap it in, or put inside it, another vertical `ScrollView` or `List`.
struct ScreenScaffold<Content: View, Trailing: View, Lead: View, Pinned: View>: View {
    private let title: LocalizedStringKey
    private let glow: ScreenGlow
    private let spacing: CGFloat
    private let resetID: AnyHashable?
    private let content: Content
    private let trailing: Trailing
    private let lead: Lead
    private let pinned: Pinned

    @State private var scroll = ScaffoldScroll()
    @State private var position = ScrollPosition(edge: .top)
    @Environment(\.scrollToTopTrigger) private var scrollToTopTrigger
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.railEdge) private var railEdge
    @Environment(\.isDockInRail) private var isDockInRail
    @Environment(\.isSplit) private var isSplit

    /// - Parameters:
    ///   - spacing: Between the views in `content`.
    ///   - resetID: When this changes the screen jumps back to its top, or to where
    ///     `pinned` sticks if there is a `lead` above it. Pass the selection of tabs in
    ///     `pinned`, so a new list doesn't open halfway down.
    init(
        _ title: LocalizedStringKey,
        glow: ScreenGlow = .brand,
        spacing: CGFloat = 0,
        resetID: AnyHashable? = nil,
        @ViewBuilder content: () -> Content,
        @ViewBuilder trailing: () -> Trailing = { EmptyView() },
        @ViewBuilder lead: () -> Lead = { EmptyView() },
        @ViewBuilder pinned: () -> Pinned = { EmptyView() }
    ) {
        self.title = title
        self.glow = glow
        self.spacing = spacing
        self.resetID = resetID
        self.content = content()
        self.trailing = trailing()
        self.lead = lead()
        self.pinned = pinned()
    }

    private var hasPinned: Bool { Pinned.self != EmptyView.self }
    private var hasLead: Bool { Lead.self != EmptyView.self }

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                TallTitleSpacer(scroll: scroll)
                if hasLead {
                    // The stack still has a height, zero, when the lead turns out empty.
                    VStack(spacing: 0) { lead }
                        .frame(maxWidth: .infinity)
                        .onGeometryChange(for: CGFloat.self, of: \.size.height) { scroll.leadHeight = $0 }
                }
                if hasPinned {
                    pinnedHeader
                        .sticksToTop()
                }
                VStack(alignment: .leading, spacing: spacing) {
                    content
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .scrollIndicators(.hidden)
        .scrollPosition($position)
        .scrollEdgeEffectHidden(true, for: .all)
        .contentMargins(.bottom, isDockInRail ? 24 : FlankDock.clearance, for: .scrollContent)
        .onScrollGeometryChange(for: CGFloat.self) { geometry in
            // Past this nothing in the bar changes, so stop updating it.
            min(max(geometry.contentOffset.y + geometry.contentInsets.top, 0), 1500)
        } action: { _, offset in
            scroll.offset = offset
        }
        .onGeometryChange(for: EdgeInsets.self, of: \.screenInsets) { scroll.insets = $0 }
        .safeAreaInset(edge: .top, spacing: 0) {
            ScaffoldBar(
                title: title,
                glow: glow,
                trailing: railEdge == nil ? trailing : nil,
                hasPinned: hasPinned,
                scroll: scroll
            )
        }
        .overlay(alignment: .bottom) {
            if !isDockInRail { DockFade() }
        }
        .keepsOffTopEdge()
        .rail(glow: glow, strength: { scroll.glowStrength }) { trailing }
        .environment(\.controlFill, .clearSurface)
        .background { GlowingCanvas(glow: glow) { scroll.glowStrength }.ignoresSafeArea() }
        .onChange(of: scrollToTopTrigger) {
            withAnimation(Motion.unless(reduceMotion, Motion.move)) {
                position.scrollTo(edge: .top)
            }
        }
        .onChange(of: resetID) {
            if !hasLead {
                position.scrollTo(edge: .top)
            } else if scroll.offset > scroll.pinnedOffset {
                let target = scroll.pinnedOffset
                position.scrollTo(y: target)
                Task {
                    // Measuring the new rows makes the lazy stack shift the content a
                    // little to keep its place, which here is the wrong one.
                    try? await Task.sleep(for: .milliseconds(30))
                    if abs(scroll.offset - target) < 200 { position.scrollTo(y: target) }
                }
            }
        }
        // Hidden, but still what the system calls this screen.
        .navigationTitle(title)
        // With a large title UIKit puts the refresh spinner in the bar, hidden or not,
        // and pulling to refresh does nothing.
        .navigationBarTitleDisplayMode(.inline)
        .toolbarVisibility(.hidden, for: .navigationBar)
        .hidesDock()
        .environment(\.glowSeam, isSplit ? .trailing : nil)
    }

    private var pinnedHeader: some View {
        pinned
            .padding(.horizontal, Space.gutter)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background { PinnedCanvas(glow: glow, scroll: scroll) }
    }
}

extension View {
    /// Keeps a header at the top of the scroll view once it gets there. It needs to be in
    /// a plain stack, ahead of the content it covers.
    ///
    /// Stands in for `LazyVStack(pinnedViews:)`: the lists under these headers are lazy
    /// themselves, and a lazy stack inside another is redrawn on every frame of a scroll.
    /// This only moves the header as it is drawn.
    func sticksToTop() -> some View {
        visualEffect { content, proxy in
            content.offset(y: max(0, -proxy.frame(in: .scrollView(axis: .vertical)).minY))
        }
        .zIndex(1)
    }
}

/// Scroll state read only by the small views that move with it, so a scrolling screen
/// doesn't rebuild its content on every frame.
@MainActor
@Observable
private final class ScaffoldScroll {
    static let barHeight: CGFloat = 52
    /// Titles and buttons centre on the same line as the system bar's back button, so
    /// nothing hops when a screen is pushed.
    static let rowHeight: CGFloat = 44

    /// How far the content has moved up from rest. Never negative.
    var offset: CGFloat = 0
    /// Taller than the bar once larger text wraps the title.
    var titleHeight: CGFloat = barHeight
    var leadHeight: CGFloat = 0
    /// From the edges of the screen to the content below the bar.
    var insets = EdgeInsets()

    var glowStrength: CGFloat { ScreenGlow.strength(at: offset) }

    /// The part of a tall title that hangs below the bar at rest.
    var titleOverhang: CGFloat { max(0, titleHeight - Self.barHeight) }

    /// 0 with the big title in place, 1 once the small one has taken over.
    var collapse: CGFloat { min(offset / max(titleHeight - 16, 1), 1) }

    /// Fades the bar's edge in once there is content under it.
    var edge: CGFloat { min(max(offset - titleOverhang, 0) / 16, 1) }

    /// Where the pinned view meets the bar.
    var pinnedOffset: CGFloat { titleOverhang + leadHeight }

    /// Hands the soft edge over from the bar to the pinned view as the two meet.
    var pinnedEdge: CGFloat { min(max(offset - pinnedOffset, 0) / 16, 1) }
    var barTail: CGFloat { min(max(pinnedOffset - offset, 0) / CanvasEdge.standardTail, 1) }
}

private struct ScaffoldBar<Trailing: View>: View {
    let title: LocalizedStringKey
    let glow: ScreenGlow
    /// Nil while the buttons are in the rail.
    let trailing: Trailing?
    let hasPinned: Bool
    let scroll: ScaffoldScroll

    @State private var trailingWidth: CGFloat = 0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let collapse = scroll.collapse
        // The small title waits until the big one is mostly gone.
        let smallTitle = min(max(collapse - 0.55, 0) / 0.45, 1)

        ZStack(alignment: .top) {
            Text(title)
                .font(.largeTitle.bold())
                .foregroundStyle(Color.ink)
                .frame(maxWidth: .infinity, minHeight: ScaffoldScroll.rowHeight, alignment: .leading)
                // Wraps past the bar's height, which it would otherwise be squeezed into.
                .fixedSize(horizontal: false, vertical: true)
                .padding(.trailing, trailingWidth > 0 ? trailingWidth + 12 : 0)
                .padding(.bottom, ScaffoldScroll.barHeight - ScaffoldScroll.rowHeight)
                .onGeometryChange(for: CGFloat.self, of: \.size.height) { scroll.titleHeight = $0 }
                .offset(y: -scroll.offset)
                .opacity(1 - min(collapse * 1.5, 1))
                .accessibilityAddTraits(.isHeader)
                .accessibilityHidden(collapse > 0.6)
                .allowsHitTesting(false)

            Text(title)
                .font(.headline)
                .foregroundStyle(Color.ink)
                .lineLimit(1)
                // The bar is thin at every text size; the big title does the growing.
                .dynamicTypeSize(...DynamicTypeSize.xxLarge)
                .padding(.horizontal, trailingWidth + 12)
                .frame(maxWidth: .infinity, minHeight: ScaffoldScroll.rowHeight)
                .offset(y: reduceMotion ? 0 : (1 - smallTitle) * 10)
                .opacity(smallTitle)
                .accessibilityAddTraits(.isHeader)
                .accessibilityHidden(collapse <= 0.6)
                .allowsHitTesting(false)

            HStack(spacing: 8) {
                trailing
            }
            .onGeometryChange(for: CGFloat.self, of: \.size.width) { trailingWidth = $0 }
            .frame(maxWidth: .infinity, minHeight: ScaffoldScroll.rowHeight, alignment: .trailing)
        }
        .padding(.horizontal, Space.gutter)
        .frame(height: ScaffoldScroll.barHeight, alignment: .top)
        .background {
            CanvasEdge(
                glow: glow,
                strength: { scroll.glowStrength },
                tailOpacity: hasPinned ? scroll.barTail : 1
            )
            .opacity(scroll.edge)
        }
        // Read before the content it sits above.
        .accessibilityElement(children: .contain)
        .accessibilitySortPriority(1)
    }
}

/// Rows dissolve into the canvas behind the dock instead of colliding with it and the
/// home indicator.
private struct DockFade: View {
    var body: some View {
        LinearGradient(
            stops: [
                .init(color: .canvas.opacity(0), location: 0),
                .init(color: .canvas.opacity(0.85), location: 0.6),
                .init(color: .canvas, location: 1)
            ],
            startPoint: .top,
            endPoint: .bottom
        )
        .frame(height: FlankDock.clearance)
        .background(alignment: .bottom) {
            // Carries on through the home indicator area.
            Color.canvas
                .frame(height: 60)
                .offset(y: 60)
        }
        .frame(maxHeight: .infinity, alignment: .bottom)
        .ignoresSafeArea(.keyboard)
        .allowsHitTesting(false)
    }
}

private struct TallTitleSpacer: View {
    let scroll: ScaffoldScroll

    var body: some View {
        Color.clear.frame(height: scroll.titleOverhang)
    }
}

/// Hides the rows under a pinned view and softens its edge, while it is stuck. Until then
/// nothing is under it, and the glow shows through.
private struct PinnedCanvas: View {
    let glow: ScreenGlow
    let scroll: ScaffoldScroll

    var body: some View {
        CanvasEdge(
            glow: glow,
            strength: { scroll.glowStrength },
            insets: scroll.insets,
            isFilled: scroll.offset > scroll.pinnedOffset,
            tailOpacity: scroll.pinnedEdge
        )
    }
}

private extension GeometryProxy {
    /// Without the bottom, which changes with the keyboard.
    var screenInsets: EdgeInsets {
        EdgeInsets(
            top: safeAreaInsets.top,
            leading: safeAreaInsets.leading,
            bottom: 0,
            trailing: safeAreaInsets.trailing
        )
    }
}

// MARK: - Pushed screens

extension View {
    /// Makes this the content of a pushed screen: canvas background, a quiet navigation
    /// bar with our own round back button, and no dock.
    ///
    ///     ScrollView {
    ///         Text(event.name).font(.title.bold()).detailHeading()
    ///         …
    ///     }
    ///     .detailScreen(title: event.name) {
    ///         CircleIconLink(systemImage: "arrow.up.right", label: "View on VLR.GG", destination: url)
    ///     }
    ///
    /// `trailing` holds the bar's buttons, made of `CircleIconButton` and its relatives.
    /// Don't add a `.toolbar` for them: the system puts glass around whatever is in it.
    ///
    /// `title` shows small in the bar only after the content's own heading has scrolled
    /// away: once the view marked with `detailHeading()` is under the bar, or after a
    /// short scroll if nothing is marked. Pass nil for a bar that never has a title.
    ///
    /// `picture` comes and goes with the title, just before it. Make it a small copy
    /// of the page's own, a `RoundThumb` or `TeamMark` of about 28 points.
    ///
    /// `page` is what rows call this screen in `marksOpenPage(_:)`.
    ///
    /// `glow` is the light at the top, which fades as the page scrolls.
    ///
    /// Where there is a rail, the buttons go in there and the bar goes away, title and all.
    func detailScreen<Trailing: View, Picture: View>(
        title: String?,
        page: FlankPage? = nil,
        glow: ScreenGlow = .brand,
        @ViewBuilder trailing: () -> Trailing = { EmptyView() },
        @ViewBuilder picture: () -> Picture = { EmptyView() }
    ) -> some View {
        modifier(
            DetailScreenModifier(title: title, page: page, glow: glow, trailing: trailing(), picture: picture())
        )
    }

    /// Marks the heading that the bar's small title takes over from; see
    /// `detailScreen(title:)`. Use it on one view per screen.
    func detailHeading() -> some View {
        modifier(DetailHeadingModifier())
    }

    /// Marks a pinned section header, such as `ChipPicker`: gives it the canvas behind, and
    /// moves the bar's soft edge below it while it is stuck to the bar.
    func detailPinnedHeader() -> some View {
        modifier(DetailPinnedHeaderModifier())
    }
}

@MainActor
@Observable
private final class DetailScroll {
    /// Bottom of the navigation bar, in global coordinates.
    var barBottom: CGFloat = 0
    /// Nil until a view is marked with `detailHeading()`.
    var isHeadingGone: Bool?
    var isPastFallback = false
    var edge: CGFloat = 0
    var glow = ScreenGlow.none
    var glowStrength: CGFloat = 1
    /// From the edges of the screen to the content below the bar.
    var insets = EdgeInsets()
    /// How far a pinned header still is from the bar. Nil without one.
    var pinnedDistance: CGFloat?

    /// Hands the soft edge over from the bar to the pinned header as the two meet.
    var barTail: CGFloat { pinnedDistance.map { min(max($0, 0) / CanvasEdge.standardTail, 1) } ?? 1 }

    var showsTitle: Bool { isHeadingGone ?? isPastFallback }
}

private extension EnvironmentValues {
    @Entry var detailScroll: DetailScroll?
}

private struct DetailScreenModifier<Trailing: View, Picture: View>: ViewModifier {
    /// Roughly a one-line heading, for screens that don't mark theirs.
    private var fallbackDistance: CGFloat { 56 }

    let title: String?
    let page: FlankPage?
    let glow: ScreenGlow
    let trailing: Trailing
    let picture: Picture
    @State private var scroll = DetailScroll()
    @State private var canGoBack = true
    @Environment(\.railEdge) private var railEdge
    @Environment(\.isSplit) private var isSplit

    func body(content: Content) -> some View {
        content
            .environment(\.detailScroll, scroll)
            .scrollEdgeEffectHidden(true, for: .all)
            .onScrollGeometryChange(for: CGFloat.self) { geometry in
                let offset = geometry.contentOffset.y + geometry.contentInsets.top
                return min(max(offset, 0), max(fallbackDistance, ScreenGlow.fadeDistance))
            } action: { _, offset in
                scroll.edge = min(offset / 16, 1)
                scroll.isPastFallback = offset >= fallbackDistance
                scroll.glowStrength = ScreenGlow.strength(at: offset)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .onGeometryChange(for: CGFloat.self) { proxy in
                proxy.frame(in: .global).minY
            } action: { top in
                scroll.barBottom = top
            }
            .onGeometryChange(for: EdgeInsets.self, of: \.screenInsets) { scroll.insets = $0 }
            .onChange(of: glow, initial: true) { _, glow in scroll.glow = glow }
            .overlay(alignment: .top) {
                DetailEdge(scroll: scroll)
            }
            .keepsOffTopEdge()
            .rail(glow: glow, strength: { scroll.glowStrength }) {
                if canGoBack { DetailBackButton() }
                trailing
            }
            .tracksPlace(as: page, canGoBack: $canGoBack)
            .environment(\.controlFill, .clearSurface)
            .background { GlowingCanvas(glow: glow) { scroll.glowStrength }.ignoresSafeArea() }
            .navigationTitle(title ?? "")
            .navigationBarTitleDisplayMode(.inline)
            .toolbarVisibility(railEdge == nil ? .visible : .hidden, for: .navigationBar)
            .keepsBarHidden(railEdge != nil)
            .toolbarBackgroundVisibility(.hidden, for: .navigationBar)
            .navigationBarBackButtonHidden()
            .keepsBackSwipe()
            .toolbar {
                // Our buttons draw their own circles, so the system's glass stays off.
                if canGoBack {
                    ToolbarItem(placement: .topBarLeading) {
                        DetailBackButton()
                            .environment(\.controlFill, .clearSurface)
                    }
                    .sharedBackgroundVisibility(.hidden)
                }
                ToolbarItem(placement: .principal) {
                    DetailBarTitle(title: title, picture: picture, scroll: scroll)
                }
                if Trailing.self != EmptyView.self {
                    ToolbarItem(placement: .topBarTrailing) {
                        HStack(spacing: 8) { trailing }
                            .environment(\.controlFill, .clearSurface)
                    }
                    .sharedBackgroundVisibility(.hidden)
                }
            }
            .tint(Color.ink)
            .hidesDock()
            .environment(\.glowSeam, isSplit ? .leading : nil)
    }
}

private struct DetailBackButton: View {
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        CircleIconButton(systemImage: "chevron.backward", label: "Back") { dismiss() }
    }
}

private struct DetailBarTitle<Picture: View>: View {
    let title: String?
    let picture: Picture
    let scroll: DetailScroll
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let isShown = scroll.showsTitle
        HStack(spacing: 8) {
            picture
            Text(verbatim: title ?? "")
                .font(.headline)
                .foregroundStyle(Color.ink)
                .lineLimit(1)
        }
        .dynamicTypeSize(...DynamicTypeSize.xxLarge)
        .offset(y: isShown || reduceMotion ? 0 : 10)
        .opacity(isShown ? 1 : 0)
        .animation(Motion.unless(reduceMotion, Motion.move), value: isShown)
        .accessibilityHidden(!isShown)
    }
}

private struct DetailEdge: View {
    let scroll: DetailScroll

    var body: some View {
        Color.clear
            .frame(height: 0)
            .background(alignment: .bottom) {
                CanvasEdge(
                    glow: scroll.glow,
                    strength: { scroll.glowStrength },
                    tailOpacity: scroll.barTail
                )
            }
            .opacity(scroll.edge)
            .allowsHitTesting(false)
    }
}

private struct DetailHeadingModifier: ViewModifier {
    @Environment(\.detailScroll) private var scroll

    func body(content: Content) -> some View {
        content.onGeometryChange(for: CGFloat.self) { proxy in
            proxy.frame(in: .global).maxY
        } action: { bottom in
            guard let scroll else { return }
            let isGone = bottom < scroll.barBottom
            if scroll.isHeadingGone != isGone {
                scroll.isHeadingGone = isGone
            }
        }
    }
}

private struct DetailPinnedHeaderModifier: ViewModifier {
    @Environment(\.detailScroll) private var scroll

    func body(content: Content) -> some View {
        content
            .frame(maxWidth: .infinity, alignment: .leading)
            .background {
                if let scroll { DetailPinnedCanvas(scroll: scroll) }
            }
            .onGeometryChange(for: CGFloat.self) { proxy in
                proxy.frame(in: .global).minY
            } action: { top in
                guard let scroll else { return }
                scroll.pinnedDistance = min(top - scroll.barBottom, CanvasEdge.standardTail)
            }
    }
}

private struct DetailPinnedCanvas: View {
    let scroll: DetailScroll

    var body: some View {
        let distance = scroll.pinnedDistance ?? CanvasEdge.standardTail
        CanvasEdge(
            glow: scroll.glow,
            strength: { scroll.glowStrength },
            insets: scroll.insets,
            // Nothing is under it until it is stuck, and the glow shows through.
            isFilled: distance <= 0.5,
            tailOpacity: 1 - min(max(distance, 0) / CanvasEdge.standardTail, 1)
        )
    }
}
