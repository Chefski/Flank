//
//  ListsGallery.swift
//  Flank
//
//  Made-up rows and numbers, only to see the components.
//

#if DEBUG
import SwiftUI

struct ListsGallery: View {
    private enum Part: String, CaseIterable {
        case rows, facts, empty, loading
    }

    @State private var part: Part = {
        // `-part <name>` opens one part directly.
        let arguments = ProcessInfo.processInfo.arguments
        guard let flag = arguments.firstIndex(of: "-part"), arguments.indices.contains(flag + 1) else { return .rows }
        return Part(rawValue: arguments[flag + 1]) ?? .rows
    }()
    @State private var replay = 0

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                switch part {
                case .rows: RowsPart()
                case .facts: FactsPart()
                case .empty: EmptyPart()
                case .loading: LoadingPart()
                }
            }
            .padding(.horizontal, Space.gutter)
            .padding(.vertical, 20)
        }
        .entranceScope()
        .id("\(part.rawValue)-\(replay)")
        .background(Color.canvas)
        .safeAreaInset(edge: .bottom) {
            HStack(spacing: 4) {
                ForEach(Part.allCases, id: \.self) { item in
                    Button(item.rawValue.capitalized) { part = item }
                        .foregroundStyle(item == part ? Color.ink : .inkSoft)
                        .frame(maxWidth: .infinity, minHeight: 44)
                }
                Button("Replay", systemImage: "arrow.counterclockwise") { replay += 1 }
                    .labelStyle(.iconOnly)
                    .frame(width: 44, height: 44)
            }
            .font(.allo(fixedSize: 15).weight(.semibold))
            .buttonStyle(.plain)
            .padding(.horizontal, Space.gutter)
            .background(Color.canvas)
        }
    }
}

private struct RowsPart: View {
    private struct Sample: Identifiable {
        let id: Int
        let title: String
        let subtitle: String
        let value: String
    }

    @State private var samples: [Sample] = [
        Sample(id: 1, title: "Paper Rex", subtitle: "Singapore", value: "1"),
        Sample(id: 2, title: "Kaizen Valorant Championship Season 1: Division 1", subtitle: "Ends on Sunday", value: "$250,000"),
        Sample(id: 3, title: "meowwwwwwwwww", subtitle: "A real name that goes on for longer than the row", value: "1.32"),
        Sample(id: 4, title: "Sentinels", subtitle: "Los Angeles", value: "4"),
    ] + (5...24).map { Sample(id: $0, title: "Team \($0)", subtitle: "Scroll-in rows don’t animate", value: "\($0)") }

    private let logo = "https://owcdn.net/img/62bbebb185a7e.png"

    var body: some View {
        SectionTitle("Ranking") {
            Button("Add on top") {
                samples.insert(Sample(id: 100 + samples.count, title: "New team", subtitle: "Arrived with a refresh", value: "–"), at: 0)
            }
        }
        ForEach(Array(samples.prefix(6).enumerated()), id: \.element.id) { index, sample in
            ListRow(title: sample.title, subtitle: sample.subtitle) {
                switch sample.id {
                case 1: RoundThumb(.team, url: logo, name: sample.title)
                case 2: RoundThumb(.event, url: nil)
                case 3: RoundThumb(.person, url: "https://owcdn.net/missing.png", name: sample.title)
                default: RoundThumb(.team, url: nil, name: sample.title)
                }
            } trailing: {
                Text(sample.value)
            }
            .appearIn(index: index)
        }

        SectionTitle("Thumbnails", trailing: "32–72")
            .padding(.top, Space.section)
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 12) {
                RoundThumb(.team, url: logo, name: "Paper Rex", size: 72)
                RoundThumb(.event, url: logo, size: 72)
                RoundThumb(flag: "🇸🇬", size: 56)
                RoundThumb(.person, url: nil, name: "f0rsakeN", size: 44)
                RoundThumb(.person, url: nil, size: 32)
            }
        }
        .padding(.vertical, 12)

        SectionTitle("Optional sides")
            .padding(.top, Space.section)
        ListRow(title: "Title only")
        ListRow(title: "No visual", subtitle: "With a value", trailing: { Text("2–1") })

        ForEach(Array(samples.dropFirst(6).enumerated()), id: \.element.id) { index, sample in
            ListRow(title: sample.title, subtitle: sample.subtitle) {
                RoundThumb(.team, url: nil, name: sample.title)
            }
            .appearIn(index: index + 6)
        }
    }
}

private struct FactsPart: View {
    @State private var step = 0

    var body: some View {
        SectionTitle("At a glance") {
            Button("Change") { step += 1 }
        }
        StatGrid {
            StatTile(value: step.isMultiple(of: 2) ? "1" : "3", label: "Rank")
            StatTile(value: "\(1_984 + step * 37)", label: "Rating")
            StatTile(value: "103–\(61 + step)", label: "Record")
            StatTile(value: "$1,401,150", label: "Winnings")
            StatTile(value: "\(2_061 + step * 8)", label: "Peak")
        }
        .padding(.top, 14)

        SectionTitle("Bars")
            .padding(.top, Space.section)
        VStack(spacing: 18) {
            ProgressBar(value: step.isMultiple(of: 2) ? 0.72 : 0.34, tint: .sky)
            ProgressBar(value: 0.01, tint: .brand)
            ProgressBar(value: 1)
            SplitBar(left: step.isMultiple(of: 2) ? 13 : 5, right: 7, leftTint: .live, rightTint: .sky)
            SplitBar(left: 0, right: 13, leftTint: .live, rightTint: .sky)
            SplitBar(left: 1, right: 60, leftTint: .live, rightTint: .sky)
            SplitBar(left: 0, right: 0, leftTint: .live, rightTint: .sky)
        }
        .padding(.top, 14)

        SectionTitle("Details")
            .padding(.top, Space.section)
        InfoList {
            InfoRow(label: "Prize pool", value: "$250,000")
            InfoRow(label: "Dates", value: "Dec 3 – 21")
            InfoRow(label: "Event", value: "Kaizen Valorant Championship Season 1: Division 1")
            InfoRow(label: "Result") {
                Text("Won").foregroundStyle(Color.positive)
            }
        }
        .padding(.top, 14)

        SurfaceCard {
            ListRow(title: "In a card", subtitle: "Shapes step up a shade") {
                RoundThumb(.team, url: nil, name: "Card")
            } trailing: {
                Text("7")
            }
            StatGrid {
                StatTile(value: "24", label: "Kills")
                StatTile(value: "16", label: "Deaths")
            }
        }
        .padding(.top, Space.section)
    }
}

private struct EmptyPart: View {
    var body: some View {
        FailureState(
            title: "Matches unavailable",
            message: "VLR.GG didn’t answer. Try again in a moment.",
            retryable: true,
            retry: {}
        )
        EmptyState(.calendar, title: "No matches today", message: "New ones show up here as soon as they’re announced.")
        EmptyState(
            .star, title: "No favourites yet", message: "Follow a team to see its matches first.",
            actionTitle: "Find teams", action: {}
        )
        EmptyState(.trophy, title: "No events right now")
        EmptyState(.magnifier, title: "Nothing found", message: "Check the spelling, or try a shorter name.")
        EmptyState(.newspaper, title: "No news yet")
        EmptyState(.chart, title: "No stats yet", message: "They appear once a map has been played.")
        EmptyState(.pencil, title: "Keep typing", message: "Two letters are enough to search.")
    }
}

private struct LoadingPart: View {
    private struct Item: Identifiable { let id: Int }

    private enum Paging: CaseIterable { case loading, manual, failed }

    @State private var isLoaded = false
    @State private var paging = Paging.loading
    @State private var automaticRequests = 0
    @State private var taps = 0

    private var pagingState: ListPaging {
        var state = ListPaging(maximumPage: 9)
        let refresh = state.beginRefresh()
        _ = state.applyFirstPage([Item(id: 1)], refresh: refresh, to: [], keepingOlderPages: false)
        state.endRefresh()
        guard paging != .manual, let request = state.beginPage(automatic: false) else { return state }
        if paging == .failed { state.failPage(URLError(.notConnectedToInternet), for: request) }
        return state
    }

    var body: some View {
        SavedDataNotice(
            offlineText: "Offline, showing saved matches",
            failedText: "Couldn’t refresh, showing saved matches",
            message: "", isOffline: true
        )
        SavedDataNotice(
            offlineText: "Offline, showing saved matches",
            failedText: "Couldn’t refresh, showing saved matches",
            message: "The data service had a problem (502).", isOffline: false
        )
        .padding(.top, 14)

        SectionTitle("Rows") {
            Button(isLoaded ? "Unload" : "Load") { isLoaded.toggle() }
        }
        .padding(.top, Space.section)
        if isLoaded {
            ForEach(0..<4, id: \.self) { index in
                ListRow(title: "Paper Rex", subtitle: "Singapore") {
                    RoundThumb(.team, url: nil, name: "Paper Rex")
                } trailing: {
                    Text("2–1")
                }
                .appearIn(index: index, list: "loaded")
            }
        } else {
            SkeletonRows(count: 4)
        }

        VStack(spacing: 14) {
            SkeletonCard(height: 120)
            SkeletonTiles()
        }
        .skeletonGroup()
        .padding(.top, Space.section)

        SectionTitle("Paging") {
            Button("Next state") {
                let all = Paging.allCases
                paging = all[((all.firstIndex(of: paging) ?? 0) + 1) % all.count]
            }
        }
        .padding(.top, Space.section)
        PagingFooter(paging: pagingState, title: "Show older results") { automatic in
            if automatic { automaticRequests += 1 } else { taps += 1 }
        }
        Text("Asked by scrolling: \(automaticRequests), by tapping: \(taps)")
            .font(.footnote)
            .foregroundStyle(Color.inkSoft)
            .frame(maxWidth: .infinity)
    }
}
#endif
