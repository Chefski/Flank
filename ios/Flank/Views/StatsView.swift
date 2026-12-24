//
//  StatsView.swift
//  Flank
//
//  Created by Patryk Radziszewski on 03/02/2025.
//

import SwiftUI

/// Where players compete. Raw values are the stats endpoint's `region`.
enum StatsRegion: String, CaseIterable, Identifiable {
    case all, americas, emea, pacific, china
    case international = "intl"

    var id: Self { self }

    var title: LocalizedStringKey {
        switch self {
        case .all: "All regions"
        case .americas: "Americas"
        case .emea: "EMEA"
        case .pacific: "Pacific"
        case .china: "China"
        case .international: "International"
        }
    }
}

/// How far back stats go. Raw values are the stats endpoint's `timespan`.
enum StatsPeriod: String, CaseIterable, Identifiable {
    case month = "30"
    case twoMonths = "60"
    case threeMonths = "90"
    case allTime = "all"

    var id: Self { self }

    var title: LocalizedStringKey {
        switch self {
        case .month: "Last 30 days"
        case .twoMonths: "Last 60 days"
        case .threeMonths: "Last 90 days"
        case .allTime: "All time"
        }
    }
}

/// The Players board of the Rankings tab: players and their rating, with every other
/// number a tap away in a tray. `RankingsHubView` owns its data and filters and puts it
/// in a scroll view.
struct StatsView: View {
    @ObservedObject var store: ShowStats
    @Binding var region: StatsRegion
    @Binding var period: StatsPeriod
    let retry: () -> Void
    let openProfile: (PlayerProfileLink) -> Void

    @State private var isChoosingRegion = false
    @State private var isChoosingPeriod = false
    @State private var openStat: PlayerStats?

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            filters
            content
        }
        .padding(.horizontal, Space.gutter)
        .flankTray(isPresented: $isChoosingRegion, title: "Region") {
            StatsOptions(options: StatsRegion.allCases, selection: $region, title: \.title)
        }
        .flankTray(isPresented: $isChoosingPeriod, title: "Period") {
            StatsOptions(options: StatsPeriod.allCases, selection: $period, title: \.title)
        }
        .flankTray(item: $openStat, title: { "\($0.player)" }) { stat in
            PlayerStatTray(stat: stat, openProfile: openProfile)
        }
    }

    private var filters: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 8) {
                buttons
                // The outer display of iPhone Duo only just has room for them in one row.
                Spacer(minLength: 4)
                numberLabel
            }
            VStack(alignment: .leading, spacing: 4) {
                buttons
                numberLabel
            }
        }
        .frame(minHeight: 48)
    }

    /// Says what the numbers below it are.
    private var numberLabel: some View {
        Text("Rating")
            .font(.subheadline.weight(.medium))
            .foregroundStyle(Color.inkSoft)
            .lineLimit(1)
    }

    @ViewBuilder
    private var buttons: some View {
        SelectButton(title: region.title, label: "Region") { isChoosingRegion = true }
        SelectButton(title: period.title, label: "Period") { isChoosingPeriod = true }
    }

    @ViewBuilder
    private var content: some View {
        if store.stats.isEmpty {
            switch store.state {
            case .idle, .loading:
                SkeletonRows(count: 8)
            case .failed(let message, let retryable):
                FailureState(title: "Stats unavailable", message: message, retryable: retryable, retry: retry)
            case .empty, .loaded, .showingSaved:
                EmptyState(.chart, title: "No player stats", message: "Try another region or period.")
            }
        } else {
            if case .showingSaved(let message, let isOffline) = store.state {
                SavedDataNotice(
                    offlineText: "Offline — showing saved stats",
                    failedText: "Couldn’t refresh — showing saved stats",
                    message: message,
                    isOffline: isOffline
                )
                .padding(.vertical, 8)
            }
            LazyVStack(spacing: 0) {
                ForEach(Array(store.stats.enumerated()), id: \.element.id) { index, stat in
                    PlayerStatTab(stat: stat) { openStat = stat }
                        .appearIn(index: index, list: "\(region)-\(period)")
                }
            }
        }
    }
}

/// One tray of choices that closes on a pick.
private struct StatsOptions<Option: Identifiable & Hashable>: View {
    let options: [Option]
    @Binding var selection: Option
    let title: (Option) -> LocalizedStringKey

    @Environment(\.trayNavigator) private var tray

    var body: some View {
        VStack(spacing: 0) {
            ForEach(options) { option in
                OptionRow(title: title(option), isSelected: option == selection) {
                    selection = option
                    tray?.dismiss()
                }
            }
        }
    }
}

#Preview {
    @Previewable @State var region = StatsRegion.all
    @Previewable @State var period = StatsPeriod.month
    @Previewable @StateObject var store = ShowStats()
    ScrollView {
        StatsView(store: store, region: $region, period: $period, retry: {}, openProfile: { _ in })
    }
    .task { await store.fetch(for: region.rawValue, for: period.rawValue) }
}
