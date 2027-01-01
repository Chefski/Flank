//
//  HomeListHeader.swift
//  Flank
//

import SwiftUI

/// Upcoming or Results, and a magnifier that opens into a field for narrowing them down.
/// The tabs stay: one search looks through both lists, and through every day of them.
struct HomeListHeader: View {
    @Binding var list: HomeMatchList
    @Binding var isSearching: Bool
    @Binding var searchText: String
    /// The days of the list. Empty leaves their row out.
    let days: [Date]
    /// Keeps room for the days while they are still to come.
    let isLoading: Bool
    @Binding var day: Date?
    let onReachLastDay: () -> Void

    @FocusState private var isFieldFocused: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            if isSearching {
                SearchField(
                    text: $searchText,
                    prompt: "Team or event",
                    isFocused: $isFieldFocused,
                    opensFocused: true,
                    onCancel: close
                )
                .onAppear { isFieldFocused = true }
                .transition(StretchTransition(isStill: reduceMotion))
            }
            HStack(alignment: .top, spacing: 12) {
                TextTabs(selection: $list, items: [
                    TabItem("Upcoming", value: .upcoming),
                    TabItem("Results", value: .results)
                ])
                .frame(maxWidth: .infinity, alignment: .leading)
                if !isSearching {
                    CircleIconButton(systemImage: "magnifyingglass", label: "Search matches", action: open)
                        .transition(.clearingOut(scale: 0.5, reduceMotion: reduceMotion))
                }
            }
            if !isSearching, !days.isEmpty {
                HomeDayPicker(days: days, selection: $day, onReachEnd: onReachLastDay)
                    // One for each list: the chips have nothing to do with each other.
                    .id(list)
                    // It scrolls from edge to edge.
                    .padding(.horizontal, -Space.gutter)
                    .transition(.makingWay(reduceMotion: reduceMotion))
            } else if !isSearching, isLoading {
                HomeDayPickerSkeleton()
            }
        }
        .padding(.bottom, 4)
        // Leaving an empty field, or emptying one that was left, ends the search: without
        // focus it has no Cancel button to do it with.
        .onChange(of: isFieldFocused) { closeIfAbandoned() }
        .onChange(of: searchText) { closeIfAbandoned() }
    }

    private func open() {
        withAnimation(Motion.unless(reduceMotion, Motion.move)) { isSearching = true }
    }

    private func close() {
        withAnimation(Motion.unless(reduceMotion, Motion.move)) {
            isSearching = false
            searchText = ""
        }
    }

    private func closeIfAbandoned() {
        if isSearching, !isFieldFocused, searchText.isEmpty { close() }
    }
}

extension AnyTransition {
    /// Shrinks away quickly, so it is gone before other things move into its place, and
    /// comes back once they have left it.
    static func clearingOut(scale: CGFloat, anchor: UnitPoint = .center, reduceMotion: Bool) -> AnyTransition {
        let change = reduceMotion
            ? AnyTransition.opacity
            : AnyTransition.scale(scale: scale, anchor: anchor).combined(with: .opacity)
        return .asymmetric(
            insertion: change.animation(Motion.unless(reduceMotion, Motion.settle.delay(0.12))),
            removal: change.animation(Motion.leave)
        )
    }
}
