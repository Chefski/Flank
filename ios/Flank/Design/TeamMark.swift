//
//  TeamMark.swift
//  Flank
//

import SwiftUI

/// A team's logo inside a soft circle, like a token in a wallet. Teams without a logo
/// get their initial, so a row never shows a broken or generic picture.
struct TeamMark: View {
    enum Plate {
        /// Sits on the canvas.
        case surface
        /// Sits on a coloured card.
        case white
    }

    private let image: V3Image
    private let name: String?
    private let size: CGFloat
    private let plate: Plate
    private let lookup: TeamLogoLookup?

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.teamLogoDirectory) private var logoDirectory
    /// A step up inside trays, which are as light as `surface` in dark mode.
    @Environment(\.controlFill) private var fill
    @State private var found: Found?
    @State private var measured: Measured?

    /// A logo fetched later, and the team it belongs to: `@State` outlives a change of team.
    private struct Found {
        let lookup: TeamLogoLookup
        let image: V3Image
    }

    private struct Measured {
        let logo: String?
        let tone: LogoTone?
    }

    /// - Parameter name: Supplies the initial when there is no logo.
    init(image: V3Image, name: String? = nil, size: CGFloat, plate: Plate = .surface) {
        self.image = image
        self.name = name
        self.size = size
        self.plate = plate
        lookup = nil
    }

    /// A side of a match. A logo the list left out comes from `teamLogoDirectory`, or
    /// from the match page once the mark is on screen.
    init(team: V3TeamRef?, matchID: Int?, position: Int, size: CGFloat, plate: Plate = .surface) {
        image = team?.image ?? .emptyValue
        name = team?.name
        self.size = size
        self.plate = plate
        lookup = TeamLogoLookup(team: team, matchID: matchID, position: position)
    }

    private var logoScheme: ColorScheme {
        plate == .white ? .light : colorScheme
    }

    private var logo: String? {
        image.preferred(for: logoScheme)
            ?? logoDirectory.image(for: lookup?.team)?.preferred(for: logoScheme)
            ?? (found?.lookup == lookup ? found?.image.preferred(for: logoScheme) : nil)
    }

    /// VLR.GG's own mark, which it sends for every team without a logo.
    private var isGeneric: Bool {
        SearchEntity.placeholderImagePaths.contains { logo?.hasSuffix($0) == true }
    }

    private var tone: LogoTone? {
        LogoColorSampler.cachedTone(for: logo) ?? (measured?.logo == logo ? measured?.tone : nil)
    }

    /// In dark mode `logoContrast` puts dark, coloured logos on a small light tile. Here
    /// the whole circle turns light instead, which reads as one shape.
    private var isLight: Bool {
        plate == .white || (colorScheme == .dark && tone == .darkColored)
    }

    var body: some View {
        let drawnTone = tone
        content
            .frame(width: size, height: size)
            .background(isLight ? Color.white : fill, in: .circle)
            .environment(\.colorScheme, isLight ? .light : colorScheme)
            .accessibilityHidden(true)
            .task(id: logo) {
                // Only a dark plate cares, and only when it was drawn without a tone. The
                // cache may have been filled since, but nothing would redraw this view.
                guard plate == .surface, colorScheme == .dark, drawnTone == nil else { return }
                let logo = logo
                let tone = await LogoColorSampler.tone(for: logo)
                guard !Task.isCancelled else { return }
                measured = Measured(logo: logo, tone: tone)
            }
            .task(id: lookup) {
                guard logo == nil, let lookup, let image = await lookup.fetch() else { return }
                found = Found(lookup: lookup, image: image)
            }
    }

    @ViewBuilder
    private var content: some View {
        if let url = VLRAPI.imageURL(from: logo), !isGeneric {
            RemoteImage(url, animation: Motion.settle) { phase in
                switch phase {
                case .success(let image):
                    image
                        .resizable()
                        .scaledToFit()
                        .logoContrast(for: logo)
                        // Takes the edge off logos that are a solid square.
                        .clipShape(.rect(cornerRadius: size * 0.08, style: .continuous))
                        // The largest square that keeps clear of the circle's edge.
                        .frame(width: size * 0.64, height: size * 0.64)
                        .transition(.opacity)
                case .failure:
                    initial
                case .empty:
                    // An empty circle: an initial here would flash before every logo.
                    Color.clear
                }
            }
        } else {
            initial
        }
    }

    private var initial: some View {
        Text(verbatim: TeamLogoLookup.isUndecided(name) ? "?" : String(name?.nilIfBlank?.prefix(1) ?? "?").uppercased())
            .font(.allo(fixedSize: size * 0.42).weight(.semibold))
            .foregroundStyle(Color.inkSoft)
    }
}

/// Finds the logo of a team whose list entry came without one.
struct TeamLogoLookup: Hashable {
    let team: V3TeamRef?
    let matchID: Int?
    let position: Int

    /// Undecided bracket slots have no logo anywhere, so looking for one is wasted work.
    static func isUndecided(_ name: String?) -> Bool {
        guard let name = name?.nilIfBlank else { return true }
        return name.caseInsensitiveCompare("TBD") == .orderedSame
    }

    /// Asks for the light match detail, which costs one vlr.gg request instead of up to
    /// 11. The repository shares one request between everything that asks for a match.
    func fetch() async -> V3Image? {
        guard let matchID, matchID > 0, !Self.isUndecided(team?.name),
              let detail = try? await V3MatchDetailRepository.shared.detail(id: matchID, light: true).detail,
              !Task.isCancelled else { return nil }

        let sameTeam = detail.teams.first { candidate in
            if let id = team?.id, let candidateID = candidate.id { return id == candidateID }
            return candidate.name.compare(
                team?.name ?? "",
                options: [.caseInsensitive, .diacriticInsensitive]
            ) == .orderedSame
        }
        let samePlace = detail.teams.indices.contains(position) ? detail.teams[position] : nil
        return (sameTeam ?? samePlace)?.image
    }
}

/// Both sides of a match as overlapping marks. The first really has a bite taken out, not
/// a ring painted over it, so the pair also works on a pressed or tinted row.
struct TeamPair: View {
    let first: V3TeamRef?
    let second: V3TeamRef?
    let matchID: Int?
    /// Side of the square the pair fills.
    var size: CGFloat = 56

    private var mark: CGFloat { size * 0.66 }
    private var gap: CGFloat { 2.5 }

    var body: some View {
        ZStack {
            TeamMark(team: first, matchID: matchID, position: 0, size: mark)
                .frame(width: size, height: size, alignment: .topLeading)
                .mask {
                    Rectangle()
                        .overlay(alignment: .bottomTrailing) {
                            Circle()
                                .frame(width: mark + gap * 2, height: mark + gap * 2)
                                .offset(x: gap, y: gap)
                                .blendMode(.destinationOut)
                        }
                        .compositingGroup()
                }
            TeamMark(team: second, matchID: matchID, position: 1, size: mark)
                .frame(width: size, height: size, alignment: .bottomTrailing)
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}
