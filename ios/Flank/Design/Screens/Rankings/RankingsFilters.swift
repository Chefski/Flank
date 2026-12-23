//
//  RankingsFilters.swift
//  Flank
//
//  What the Teams board shows: which region, and a search by team name.
//

import SwiftUI

/// A region VLR.GG ranks teams in. The ids are the API's.
struct RankingsRegion: Identifiable, Hashable {
    let id: String
    let name: String
    /// The circuit's logo in the asset catalogue.
    let image: String

    static let all = [
        RankingsRegion(id: "na", name: String(localized: "North America"), image: "NA"),
        RankingsRegion(id: "eu", name: String(localized: "Europe"), image: "EU"),
        RankingsRegion(id: "br", name: String(localized: "Brazil"), image: "AMER"),
        RankingsRegion(id: "ap", name: String(localized: "Asia-Pacific"), image: "AP"),
        RankingsRegion(id: "la-s", name: String(localized: "LA South"), image: "AMER"),
        RankingsRegion(id: "kr", name: String(localized: "Korea"), image: "AP"),
        RankingsRegion(id: "cn", name: String(localized: "China"), image: "CN"),
        RankingsRegion(id: "gc", name: String(localized: "Game Changers"), image: "GC"),
        RankingsRegion(id: "la-n", name: String(localized: "LA North"), image: "LA"),
        RankingsRegion(id: "mn", name: String(localized: "MENA"), image: "MN")
    ]

    static func named(_ id: String) -> RankingsRegion {
        all.first { $0.id == id } ?? RankingsRegion(id: id, name: id.uppercased(), image: "AMER")
    }
}

/// The region on the left, a magnifier on the right. The magnifier stretches into a
/// search field over both.
struct RankingsFilterBar: View {
    let region: RankingsRegion
    @Binding var search: TeamSearch
    let chooseRegion: () -> Void

    @FocusState private var isFocused: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        ZStack(alignment: .trailing) {
            HStack(spacing: 12) {
                SelectButton(title: region.name, label: "Region", action: chooseRegion)
                Spacer(minLength: 0)
                CircleIconButton(systemImage: "magnifyingglass", label: "Search teams") {
                    search.isActive = true
                }
            }
            // Out of the way before the field has crossed it.
            .animation(Motion.unless(reduceMotion, Motion.press)) { bar in
                bar.opacity(search.isActive ? 0 : 1)
            }
            .allowsHitTesting(!search.isActive)
            .accessibilityHidden(search.isActive)

            if search.isActive {
                SearchField(text: $search.text, prompt: "Search teams", isFocused: $isFocused, onCancel: close)
                    .transition(StretchTransition(isStill: reduceMotion))
            }
        }
        .frame(minHeight: 48)
        .animation(Motion.unless(reduceMotion, Motion.move), value: search.isActive)
        .onChange(of: search.isActive) { _, isActive in
            isFocused = isActive
        }
        // Scrolling puts the keyboard away. With nothing typed there is nothing to keep.
        .onChange(of: isFocused) { _, isFocused in
            if !isFocused, search.text.nilIfBlank == nil { close() }
        }
    }

    private func close() {
        search = TeamSearch()
    }
}

/// Grows a field leftwards out of the round button it replaces.
private struct StretchTransition: Transition {
    let isStill: Bool

    func body(content: Content, phase: TransitionPhase) -> some View {
        content
            .clipShape(TrailingCapsule(progress: phase.isIdentity || isStill ? 1 : 0))
            .opacity(phase.isIdentity ? 1 : 0)
    }
}

/// A capsule against the trailing edge: a circle at 0, everything at 1.
private struct TrailingCapsule: Shape {
    var progress: CGFloat

    var animatableData: CGFloat {
        get { progress }
        set { progress = newValue }
    }

    func path(in rect: CGRect) -> Path {
        let radius = rect.height / 2
        let width = rect.height + (rect.width - rect.height) * progress
        // Ends a little outside once open, so the round end doesn't bite into "Cancel".
        let overhang = radius * progress
        return Path(
            roundedRect: CGRect(x: rect.maxX - width, y: rect.minY, width: width + overhang, height: rect.height),
            cornerRadius: radius
        )
    }
}

/// The regions as choices in a tray.
struct RankingsRegionOptions: View {
    @Binding var selection: String
    @Environment(\.trayNavigator) private var tray

    var body: some View {
        VStack(spacing: 0) {
            ForEach(RankingsRegion.all) { region in
                OptionRow(title: region.name, isSelected: region.id == selection) {
                    selection = region.id
                    tray?.dismiss()
                } leading: {
                    Image(decorative: region.image)
                        .resizable()
                        .scaledToFit()
                        .frame(width: 28, height: 28)
                }
            }
        }
    }
}
