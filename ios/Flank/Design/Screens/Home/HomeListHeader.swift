//
//  HomeListHeader.swift
//  Flank
//

import SwiftUI

/// Upcoming or Results, and a magnifier that opens into a field for narrowing them down.
/// The tabs stay: one search looks through both lists.
struct HomeListHeader: View {
    @Binding var list: HomeMatchList
    @Binding var isSearching: Bool
    @Binding var searchText: String

    @FocusState private var isFieldFocused: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            if isSearching {
                SearchField(
                    text: $searchText,
                    prompt: "Team or event",
                    isFocused: $isFieldFocused,
                    onCancel: close
                )
                .onAppear { isFieldFocused = true }
                .transition(fieldTransition)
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
        }
        .padding(.bottom, 4)
        // Leaving an empty field, or emptying one that was left, ends the search: without
        // focus it has no Cancel button to do it with.
        .onChange(of: isFieldFocused) { closeIfAbandoned() }
        .onChange(of: searchText) { closeIfAbandoned() }
    }

    /// Unrolls from the button's corner, where the finger is.
    private var fieldTransition: AnyTransition {
        reduceMotion
            ? .opacity
            : .modifier(active: Unrolled(amount: 0), identity: Unrolled(amount: 1))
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

/// Clips a field to a capsule that grows from a circle at its trailing edge.
private struct Unrolled: ViewModifier {
    let amount: CGFloat

    func body(content: Content) -> some View {
        content
            .clipShape(TrailingCapsule(amount: amount))
            .opacity(min(amount * 3, 1))
    }
}

private struct TrailingCapsule: Shape {
    var amount: CGFloat

    var animatableData: CGFloat {
        get { amount }
        set { amount = newValue }
    }

    func path(in rect: CGRect) -> Path {
        let width = rect.height + max(rect.width - rect.height, 0) * amount
        return Capsule(style: .circular).path(
            in: CGRect(x: rect.maxX - width, y: rect.minY, width: width, height: rect.height)
        )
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
            removal: change.animation(Motion.unless(reduceMotion, Motion.press))
        )
    }
}
