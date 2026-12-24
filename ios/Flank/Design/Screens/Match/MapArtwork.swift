//
//  MapArtwork.swift
//  Flank
//

import SwiftUI

/// Wide map artwork from valorant-api.com's media CDN, keyed by map name.
enum MapArtwork {
    private static let uuids: [String: String] = [
        "ascent": "7eaecc1b-4337-bbf6-6ab9-04b8f06b3319",
        "split": "d960549e-485c-e861-8d71-aa9d1aed12a2",
        "fracture": "b529448b-4d60-346e-e89e-00a4c527a405",
        "bind": "2c9d57ec-4431-9c5e-2939-8f9ef6dd5cba",
        "breeze": "2fb9a4fd-47b8-4e7d-a969-74b4046ebd53",
        "abyss": "224b0a95-48b9-f703-1bd8-67aca101a61f",
        "lotus": "2fe4ed3a-450a-948b-6d6b-e89a78e680a9",
        "sunset": "92584fbe-486a-b1b2-9faa-39b0f486b498",
        "pearl": "fd267378-4d1d-484f-ff52-77821ed10dc2",
        "summit": "756da597-416b-c0f2-f47b-afbdf28670bc",
        "icebox": "e2ad5c54-4114-a870-9641-8ea21279579a",
        "corrode": "1c18ab1f-420d-0d8b-71d0-77ad3c439115",
        "haven": "2bee0dc9-4ffe-519b-1cbd-7fbe763a6047",
    ]

    static var names: [String] { Array(uuids.keys) }

    static func url(for mapName: String?) -> URL? {
        guard let key = mapName?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(),
              let uuid = uuids[key] else { return nil }
        return URL(string: "https://media.valorant-api.com/maps/\(uuid)/listviewicon.png")
    }
}

/// A map's artwork cropped to fill whatever frame it is given.
struct MapPicture: View {
    let mapName: String?
    var cornerRadius: CGFloat = Radius.small
    var isDimmed = false

    @Environment(\.controlFill) private var fill

    var body: some View {
        Rectangle()
            .fill(fill)
            .overlay {
                if let url = MapArtwork.url(for: mapName) {
                    RemoteImage(url, size: .wide, animation: Motion.reduced) { phase in
                        if let image = phase.image {
                            image
                                .resizable()
                                .scaledToFill()
                                .saturation(isDimmed ? 0 : 1)
                                .opacity(isDimmed ? 0.4 : 1)
                        }
                    }
                } else {
                    Image(systemName: "map.fill")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(Color.inkFaint)
                }
            }
            .clipShape(.rect(cornerRadius: cornerRadius, style: .continuous))
            .accessibilityHidden(true)
    }
}

/// The small picture at the start of a map's row.
struct MapThumb: View {
    let mapName: String?
    var isDimmed = false

    var body: some View {
        MapPicture(mapName: mapName, isDimmed: isDimmed)
            .frame(width: 60, height: 44)
    }
}

/// Which map a section is about: a small button that opens a tray of the match's maps.
struct MapPicker: View {
    let board: MatchBoard
    let games: [V3Game]
    /// Offers every map together as the first choice, which is what `nil` stands for.
    var includesAll = true
    @Binding var selection: Int?

    @State private var isChoosing = false

    var body: some View {
        SelectButton(title: title, label: "Map") { isChoosing = true }
            .flankTray(isPresented: $isChoosing, title: "Choose a map") {
                VStack(spacing: 0) {
                    if includesAll {
                        OptionRow(
                            title: String(localized: "All maps"),
                            isSelected: selection == nil
                        ) {
                            choose(nil)
                        } leading: {
                            Image(systemName: "square.stack.fill")
                                .font(.system(size: 17, weight: .semibold))
                                .foregroundStyle(Color.inkSoft)
                                .frame(width: 60, height: 44)
                                .background(Color.raisedSurface, in: .rect(cornerRadius: Radius.small, style: .continuous))
                        }
                    }
                    ForEach(games) { game in
                        OptionRow(
                            title: board.mapTitle(game),
                            subtitle: score(game),
                            isSelected: selection == game.id
                        ) {
                            choose(game.id)
                        } leading: {
                            MapThumb(mapName: game.mapName)
                        }
                    }
                }
            }
    }

    private var title: String {
        games.first { $0.id == selection }.map(board.mapTitle) ?? String(localized: "All maps")
    }

    private func score(_ game: V3Game) -> String? {
        guard let first = game.score.team1, let second = game.score.team2 else { return nil }
        return "\(first)–\(second)"
    }

    private func choose(_ id: Int?) {
        selection = id
        isChoosing = false
    }
}
