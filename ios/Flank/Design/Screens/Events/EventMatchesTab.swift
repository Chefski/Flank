//
//  EventMatchesTab.swift
//  Flank
//

import SwiftUI

/// All of an event's matches by day. Results only get a tab of their own while there is
/// something still to be played.
struct EventMatchesTab: View {
    enum Filter: String, CaseIterable {
        case upcoming
        case results

        var title: LocalizedStringKey {
            switch self {
            case .upcoming: "Upcoming"
            case .results: "Results"
            }
        }
    }

    let matches: [V3Match]
    let state: ListLoadState
    @Binding var filter: Filter
    let retry: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if case .showingSaved(let message, let isOffline) = state {
                SavedDataNotice(
                    offlineText: "Offline. Showing saved matches.",
                    failedText: "Couldn’t refresh. Showing saved matches.",
                    message: message,
                    isOffline: isOffline
                )
                .padding(.bottom, 16)
            }

            if matches.isEmpty {
                switch state {
                case .idle, .loading:
                    SkeletonRows(count: 6)
                case .failed(let message, let retryable):
                    FailureState(title: "Matches unavailable", message: message, retryable: retryable, retry: retry)
                case .empty, .loaded, .showingSaved:
                    EmptyState(
                        .calendar,
                        title: "No matches yet",
                        message: "VLR.GG hasn’t scheduled any matches for this event."
                    )
                }
            } else {
                lists
            }
        }
        .padding(.horizontal, Space.gutter)
    }

    @ViewBuilder
    private var lists: some View {
        let results = matches.filter { $0.status == .completed }
        if results.isEmpty || results.count == matches.count {
            list(results.isEmpty ? .upcoming : .results)
        } else {
            TextTabs(selection: $filter, items: Filter.allCases.map { TabItem($0.title, value: $0) })
                .padding(.bottom, 12)
            DirectionalSwitcher(selection: filter, order: Filter.allCases) { filter in
                list(filter)
            }
        }
    }

    private func list(_ filter: Filter) -> some View {
        let hasStages = Set(matches.map(\.event.stage)).count > 1
        return LazyVStack(alignment: .leading, spacing: 0) {
            switch filter {
            case .upcoming:
                let live = matches.filter { $0.status == .live }
                if !live.isEmpty {
                    SectionTitle("Live now")
                    ForEach(live) { row($0, hasStages: hasStages) }
                    Color.clear.frame(height: Space.section - Space.row)
                }
                days(matches.filter { $0.status == .scheduled || $0.status == .unknown }, hasStages: hasStages)
            case .results:
                // Listed oldest first by VLR.GG; the latest results matter most.
                days(matches.filter { $0.status == .completed }.reversed(), hasStages: hasStages)
            }
        }
    }

    /// The round leads the grey line, as it is what tells these matches apart. The stage
    /// follows only when the event has more than one.
    private func row(_ match: V3Match, hasStages: Bool) -> some View {
        let note = [match.event.series.nilIfBlank, hasStages ? match.event.stage.nilIfBlank : nil]
            .compactMap { $0 }
            .joined(separator: " · ")
        return NavigationLink {
            MatchDetailView(match: match)
        } label: {
            MatchRowLabel(facts: MatchFacts(match), note: note.nilIfBlank)
        }
        .buttonStyle(PressableStyle(.row))
        .accessibilityHint("Opens the match")
    }

    private func days(_ matches: [V3Match], hasStages: Bool) -> some View {
        ForEach(MatchDay.grouping(matches)) { day in
            MatchDayHeader(date: day.date)
            ForEach(day.matches) { row($0, hasStages: hasStages) }
            Color.clear.frame(height: Space.section - Space.row)
        }
    }
}
