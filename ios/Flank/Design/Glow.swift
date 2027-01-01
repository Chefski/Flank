//
//  Glow.swift
//  Flank
//
//  The light at the top of a screen, in the colours of what the screen is about. It
//  belongs to the canvas: everything that covers content with the canvas, such as the top
//  bar, draws the same light in the same place, so that no edge shows.
//

import SwiftUI

/// The colours at the top of a screen. Pass it to `ScreenScaffold` or `detailScreen`.
struct ScreenGlow: Equatable {
    /// How far down it reaches.
    static let height: CGFloat = 380
    /// How far a screen scrolls until it is gone, so that it never sits behind a list.
    static let fadeDistance: CGFloat = 160

    var leading: Color?
    var trailing: Color?

    static let none = ScreenGlow()
    /// For screens that aren't about a team or an event. Far deeper than `Color.brand` in dark
    /// mode: tabs in `inkSoft` lie on it, and have 4.5:1 there even where it is brightest.
    static let brand = ScreenGlow(trailing: Color(light: 0xFF8A1F, dark: 0x662E00))

    /// What is left of it once a screen has scrolled by `offset`.
    static func strength(at offset: CGFloat) -> CGFloat {
        min(max(1 - offset / fadeDistance, 0), 1)
    }
}

// MARK: - Colours

/// What a screen takes its glow from. The colours are those of `MatchCard`.
enum GlowSource: Hashable {
    /// One light per side, like the teams on the card.
    case match(first: TeamLogoLookup, second: TeamLogoLookup)
    case logo(String?)

    static func match(_ match: V3Match) -> GlowSource {
        .match(match.teams, matchID: match.id)
    }

    static func match(_ teams: [V3TeamRef], matchID: Int) -> GlowSource {
        .match(
            first: TeamLogoLookup(team: teams.first, matchID: matchID, position: 0),
            second: TeamLogoLookup(team: teams.dropFirst().first, matchID: matchID, position: 1)
        )
    }

    /// The glow if the logos were seen before, for a page that has just been opened.
    @MainActor
    var cached: ScreenGlow {
        switch self {
        case .match(let first, let second):
            ScreenGlow(leading: Self.cachedColor(first.darkLogo), trailing: Self.cachedColor(second.darkLogo))
        case .logo(let logo):
            ScreenGlow(trailing: Self.cachedColor(logo))
        }
    }

    /// Flank's own glow when none of the logos has a colour.
    @MainActor
    func load() async -> ScreenGlow {
        let glow: ScreenGlow
        switch self {
        case .match(let first, let second):
            async let leading = Self.color(of: first)
            async let trailing = Self.color(of: second)
            glow = await ScreenGlow(leading: leading, trailing: trailing)
        case .logo(let logo):
            glow = ScreenGlow(trailing: MatchCardColor.fill(from: await LogoColorSampler.colors(for: logo)))
        }
        return glow == .none ? .brand : glow
    }

    @MainActor
    private static func cachedColor(_ logo: String?) -> Color? {
        MatchCardColor.fill(from: LogoColorSampler.cachedColors(for: logo))
    }

    @MainActor
    private static func color(of team: TeamLogoLookup) async -> Color? {
        var logo = team.darkLogo
        if logo == nil { logo = await team.fetch()?.preferred(for: .dark) }
        return MatchCardColor.fill(from: await LogoColorSampler.colors(for: logo))
    }
}

private extension TeamLogoLookup {
    var darkLogo: String? { team?.image.preferred(for: .dark) }
}

extension View {
    /// Keeps `glow` in the colours of `source`. Nil leaves it as it is, for a screen that
    /// doesn't know yet what it will show.
    func updatesGlow(_ glow: Binding<ScreenGlow>, from source: GlowSource?) -> some View {
        modifier(GlowUpdater(glow: glow, source: source))
    }
}

private struct GlowUpdater: ViewModifier {
    @Binding var glow: ScreenGlow
    let source: GlowSource?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func body(content: Content) -> some View {
        content.task(id: source) {
            guard let source else { return }
            let new = await source.load()
            guard !Task.isCancelled, new != glow else { return }
            withAnimation(Motion.unless(reduceMotion, .easeInOut(duration: 0.6))) { glow = new }
        }
    }
}

// MARK: - Drawing

extension EnvironmentValues {
    /// The side on which a list and its open page touch. Each has a glow of its own, which
    /// ends before that edge: two colours would meet there in a hard line.
    @Entry var glowSeam: HorizontalEdge?
}

/// The canvas with the glow at its top. It has to start at the top of the screen and be as
/// wide, so that two of them lie exactly over each other.
struct GlowingCanvas: View {
    let glow: ScreenGlow
    /// Read in here only: it changes on every frame of a scroll.
    let strength: @MainActor () -> CGFloat

    var body: some View {
        Color.canvas
            .overlay(alignment: .top) {
                GlowLights(glow: glow).opacity(strength())
            }
            .clipped()
            .allowsHitTesting(false)
            .accessibilityHidden(true)
    }
}

private struct GlowLights: View {
    let glow: ScreenGlow

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.colorSchemeContrast) private var contrast
    @Environment(\.glowSeam) private var seam

    /// Falls off slowly at both ends; a plain fade shows where it stops.
    private static let falloff: [(strength: Double, location: CGFloat)] = [
        (1, 0), (0.94, 0.12), (0.78, 0.28), (0.54, 0.44), (0.3, 0.6), (0.12, 0.76), (0.03, 0.9), (0, 1)
    ]

    /// Light mode only gets a tint: ink has to stay readable on it.
    private var opacity: Double {
        if contrast == .increased { return 0 }
        return colorScheme == .dark ? 0.65 : 0.24
    }

    var body: some View {
        GeometryReader { proxy in
            let width = proxy.size.width
            // A light of its own reaches across; two keep to their sides.
            let reach = glow.leading == nil || glow.trailing == nil ? width * 0.95 : width * 0.66
            light(glow.leading, reach: reach)
                .position(x: width * 0.06, y: 0)
            light(glow.trailing, reach: reach)
                .position(x: width * 0.94, y: 0)
        }
        .frame(height: ScreenGlow.height)
        .mask {
            HStack(spacing: 0) {
                seamFade(.leading)
                Color.black
                seamFade(.trailing)
            }
            // The lights reach past the frame, which is cut by the canvas.
            .frame(height: ScreenGlow.height * 2)
        }
        .opacity(opacity)
    }

    @ViewBuilder
    private func seamFade(_ edge: HorizontalEdge) -> some View {
        if seam == edge {
            LinearGradient(
                stops: [
                    .init(color: .black.opacity(0), location: 0),
                    .init(color: .black.opacity(0.2), location: 0.3),
                    .init(color: .black.opacity(0.8), location: 0.7),
                    .init(color: .black, location: 1)
                ],
                startPoint: edge == .leading ? .leading : .trailing,
                endPoint: edge == .leading ? .trailing : .leading
            )
            .frame(width: 150)
        }
    }

    private func light(_ color: Color?, reach: CGFloat) -> some View {
        EllipticalGradient(stops: Self.falloff.map {
            Gradient.Stop(color: (color ?? .clear).opacity($0.strength), location: $0.location)
        })
        .frame(width: reach * 2, height: ScreenGlow.height * 2)
    }
}

/// The canvas behind something rows scroll under, which they melt into at its lower edge.
/// Make it the background of a bar or a stuck header.
struct CanvasEdge: View {
    static let standardTail: CGFloat = 20

    let glow: ScreenGlow
    let strength: @MainActor () -> CGFloat
    /// How far this is from the edges of the screen, where the glow starts. Nil for a bar,
    /// which reaches them itself.
    var insets: EdgeInsets?
    var isFilled = true
    var tailOpacity: CGFloat = 1

    var body: some View {
        if let insets {
            canvas
                .padding(.top, -insets.top)
                .padding(.leading, -insets.leading)
                .padding(.trailing, -insets.trailing)
                .mask { shape }
        } else {
            canvas
                .mask { shape }
                // Sideways too: content that scrolls reaches a little into the rail.
                .ignoresSafeArea(edges: [.top, .horizontal])
        }
    }

    private var canvas: some View {
        GlowingCanvas(glow: glow, strength: strength)
            .padding(.bottom, -Self.standardTail)
    }

    private var shape: some View {
        VStack(spacing: 0) {
            Color.black.opacity(isFilled ? 1 : 0)
            LinearGradient(colors: [.black, .black.opacity(0)], startPoint: .top, endPoint: .bottom)
                .frame(height: Self.standardTail)
                .opacity(tailOpacity)
        }
        .padding(.bottom, -Self.standardTail)
    }
}
