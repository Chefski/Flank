//
//  Dock.swift
//  Flank
//
//  The floating tab bar, the tab container that carries it, and how it gets out of the
//  way when a detail screen is pushed.
//

import SwiftUI
import UIKit

// MARK: - Tabs

/// The app's top-level places, in dock order.
enum FlankTab: String, CaseIterable, Identifiable {
    case matches
    case events
    /// Team rankings and player stats, switched inside the tab.
    case rankings
    case news
    case search

    var id: Self { self }

    var title: LocalizedStringKey {
        switch self {
        case .matches: "Matches"
        case .events: "Events"
        case .rankings: "Rankings"
        case .news: "News"
        case .search: "Search"
        }
    }

    fileprivate var symbol: String {
        switch self {
        case .matches: "gamecontroller"
        case .events: "trophy"
        case .rankings: "medal"
        case .news: "newspaper"
        case .search: "magnifyingglass"
        }
    }

    /// The magnifying glass has no filled variant; it gets heavier instead.
    fileprivate var selectedSymbol: String {
        self == .search ? symbol : symbol + ".fill"
    }
}

// MARK: - Tab container

/// The app's `TabView` with `FlankDock` in place of the system bar.
///
/// Each tab keeps its state, gets its own `scrollToTopTrigger`, and has its own idea of
/// whether the dock is hidden, so switching to a tab with a pushed detail is right.
struct DockTabView<Content: View>: View {
    @Binding var selection: FlankTab
    /// Bumped by the owner, per tab, when a tab should scroll to its top.
    let scrollToTopTriggers: [FlankTab: Int]
    @ViewBuilder let content: (FlankTab) -> Content

    @State private var visibility = DockVisibility()
    @State private var isKeyboardUp = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var isDockHidden: Bool {
        isKeyboardUp || visibility.pushedTabs.contains(selection)
    }

    var body: some View {
        TabView(selection: $selection) {
            ForEach(FlankTab.allCases) { tab in
                Tab(tab.title, systemImage: tab.symbol, value: tab) {
                    content(tab)
                        .environment(\.scrollToTopTrigger, scrollToTopTriggers[tab, default: 0])
                        .environment(\.dockSlot, DockSlot(tab: tab, visibility: visibility))
                        .toolbarVisibility(.hidden, for: .tabBar)
                }
            }
        }
        .overlay(alignment: .bottom) {
            FlankDock(selection: $selection)
                .padding(.bottom, FlankDock.bottomGap)
                // Far enough to clear the home indicator area and the shadow.
                .offset(y: isDockHidden && !reduceMotion ? 140 : 0)
                .opacity(isDockHidden && reduceMotion ? 0 : 1)
                .animation(Motion.unless(reduceMotion, Motion.move), value: isDockHidden)
                .allowsHitTesting(!isDockHidden)
                .accessibilityHidden(isDockHidden)
                // Pinned to the bottom of the screen, not the top of the keyboard, so it
                // slides out of sight instead of up over the content.
                .frame(maxHeight: .infinity, alignment: .bottom)
                .ignoresSafeArea(.keyboard)
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { _ in
            isKeyboardUp = true
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { _ in
            isKeyboardUp = false
        }
    }
}

extension EnvironmentValues {
    /// Changes when the current tab is tapped again. `ScreenScaffold` scrolls to the top
    /// by itself; read this only in a tab root with its own scroll view.
    @Entry var scrollToTopTrigger = 0

    @Entry fileprivate var dockSlot: DockSlot?
}

// MARK: - Dock

/// A capsule of icons floating above the home indicator. Tap one, or slide a finger
/// along the dock and let go on the one you want.
struct FlankDock: View {
    /// Space between the dock and the bottom safe area.
    static let bottomGap: CGFloat = 4
    /// Bottom inset, on top of the safe area, that lets the end of a scrolling screen
    /// rest above the dock. `ScreenScaffold` already applies it.
    static let clearance: CGFloat = itemSize.height + inset * 2 + bottomGap + 20

    private static let itemSize = CGSize(width: 58, height: 48)
    private static let inset: CGFloat = 5

    @Binding var selection: FlankTab

    /// The tab under a sliding finger. The screen changes on release, so passing over
    /// a tab doesn't load it.
    @State private var hovered: FlankTab?
    @State private var bounces: [FlankTab: Int] = [:]
    @State private var hapticTrigger = 0
    @Namespace private var pill
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var highlighted: FlankTab { hovered ?? selection }

    var body: some View {
        HStack(spacing: 0) {
            ForEach(FlankTab.allCases) { tab in
                item(tab)
            }
        }
        .background {
            Capsule()
                .fill(Color.surfaceStrong)
                .matchedGeometryEffect(id: highlighted, in: pill, isSource: false)
        }
        // The large content viewer has its own press-and-slide at these sizes.
        .highPriorityGesture(slide, isEnabled: !dynamicTypeSize.isAccessibilitySize)
        .padding(Self.inset)
        .background {
            Capsule()
                .fill(Color.raised)
                .shadow(color: .black.opacity(colorScheme == .dark ? 0 : 0.12), radius: 18, y: 6)
        }
        .contentShape(.capsule)
        .animation(Motion.unless(reduceMotion, Motion.select), value: highlighted)
        .sensoryFeedback(.selection, trigger: hapticTrigger)
        .accessibilityElement(children: .contain)
        .accessibilityAddTraits(.isTabBar)
    }

    private func item(_ tab: FlankTab) -> some View {
        Button {
            select(tab)
        } label: {
            DockIcon(tab: tab, isSelected: highlighted == tab, bounce: bounces[tab, default: 0])
                .frame(width: Self.itemSize.width, height: Self.itemSize.height)
                .contentShape(.capsule)
        }
        .buttonStyle(DockItemStyle())
        .matchedGeometryEffect(id: tab, in: pill)
        .accessibilityLabel(Text(tab.title))
        .accessibilityAddTraits(selection == tab ? .isSelected : [])
        .accessibilityShowsLargeContentViewer {
            Label(tab.title, systemImage: tab.selectedSymbol)
        }
    }

    private var slide: some Gesture {
        DragGesture(minimumDistance: 10)
            .onChanged { value in
                let tab = tab(at: value.location)
                guard tab != hovered else { return }
                if let tab, tab != highlighted {
                    hapticTrigger += 1
                }
                hovered = tab
            }
            .onEnded { value in
                if let tab = tab(at: value.location), tab != selection {
                    bounces[tab, default: 0] += 1
                    selection = tab
                }
                hovered = nil
            }
    }

    /// Nil once the finger has clearly left the dock, which calls the slide off.
    private func tab(at location: CGPoint) -> FlankTab? {
        guard (-60...Self.itemSize.height + 60).contains(location.y) else { return nil }
        let index = Int((location.x / Self.itemSize.width).rounded(.down))
        return FlankTab.allCases[min(max(index, 0), FlankTab.allCases.count - 1)]
    }

    private func select(_ tab: FlankTab) {
        bounces[tab, default: 0] += 1
        if tab != selection {
            hapticTrigger += 1
        }
        // Set even when unchanged: the owner turns a repeat into "scroll to top".
        selection = tab
    }
}

private struct DockIcon: View {
    let tab: FlankTab
    let isSelected: Bool
    let bounce: Int

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        // Both variants stay in place and crossfade, so the shape fills in rather than
        // being swapped.
        ZStack {
            Image(systemName: tab.symbol)
                .fontWeight(.medium)
                .foregroundStyle(Color.inkSoft)
                .opacity(isSelected ? 0 : 1)
            Image(systemName: tab.selectedSymbol)
                .fontWeight(tab == .search ? .bold : .medium)
                .foregroundStyle(Color.ink)
                .opacity(isSelected ? 1 : 0)
        }
        // Fixed: the dock doesn't grow with Dynamic Type; see the large content viewer.
        .font(.system(size: 20))
        .phaseAnimator([false, true], trigger: bounce) { icon, isSquashed in
            icon.scaleEffect(
                x: isSquashed && !reduceMotion ? 1.14 : 1,
                y: isSquashed && !reduceMotion ? 0.84 : 1,
                anchor: .bottom
            )
        } animation: { isSquashed in
            isSquashed ? Motion.press : Motion.pop
        }
    }
}

private struct DockItemStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed && !reduceMotion ? 0.88 : 1)
            .opacity(configuration.isPressed && reduceMotion ? 0.6 : 1)
            .animation(Motion.unless(reduceMotion, Motion.press), value: configuration.isPressed)
    }
}

// MARK: - Hiding

extension View {
    /// Hides the dock while this screen, or anything pushed on top of it, is showing.
    ///
    /// Put it on the root view of a pushed screen. `detailScreen(title:)` includes it,
    /// and a `ScreenScaffold` root hides the dock for everything pushed from it, so it is
    /// only needed on its own for a pushed screen that uses neither. Does nothing in
    /// sheets or outside `DockTabView`.
    func hidesDock() -> some View {
        background {
            NavigationDepthReader()
                .frame(width: 0, height: 0)
                .accessibilityHidden(true)
        }
    }
}

/// Which tabs have a screen pushed. Per tab, so each remembers its own.
@MainActor
@Observable
private final class DockVisibility {
    private(set) var pushedTabs: Set<FlankTab> = []

    func setPushed(_ isPushed: Bool, in tab: FlankTab) {
        guard isPushed != pushedTabs.contains(tab) else { return }
        if isPushed {
            pushedTabs.insert(tab)
        } else {
            pushedTabs.remove(tab)
        }
    }
}

/// Lets a screen reach the dock for the tab it is in.
private struct DockSlot: Equatable {
    let tab: FlankTab
    let visibility: DockVisibility

    static func == (lhs: DockSlot, rhs: DockSlot) -> Bool {
        lhs.tab == rhs.tab && lhs.visibility === rhs.visibility
    }
}

/// Reports whether the enclosing navigation stack is heading for a pushed screen.
///
/// SwiftUI's `onDisappear` only fires once a pop has finished, which would bring the dock
/// back late. UIKit's appearance callbacks fire as the transition starts, and its
/// transition coordinator says when a swipe back is let go of halfway.
private struct NavigationDepthReader: UIViewControllerRepresentable {
    @Environment(\.dockSlot) private var slot

    func makeUIViewController(context: Context) -> Controller {
        Controller()
    }

    func updateUIViewController(_ controller: Controller, context: Context) {
        controller.slot = slot
    }

    static func dismantleUIViewController(_ controller: Controller, coordinator: ()) {
        // Covers a stack emptied while its tab was off screen, which has no transition.
        controller.report()
    }

    final class Controller: UIViewController {
        var slot: DockSlot?
        /// Kept because `navigationController` is already nil once this has been popped.
        private weak var stack: UINavigationController?

        override func viewWillAppear(_ animated: Bool) {
            super.viewWillAppear(animated)
            follow()
        }

        override func viewDidAppear(_ animated: Bool) {
            super.viewDidAppear(animated)
            report()
        }

        override func viewWillDisappear(_ animated: Bool) {
            super.viewWillDisappear(animated)
            follow()
        }

        private func follow() {
            report()
            stack?.transitionCoordinator?.notifyWhenInteractionChanges { [weak self] context in
                // Only a pop is interactive, so cancelling one leaves a screen pushed.
                guard context.isCancelled else { return }
                self?.setPushed(true)
            }
        }

        func report() {
            if let navigationController {
                stack = navigationController
            }
            guard let stack else { return }
            // UIKit updates `viewControllers` before the transition starts.
            setPushed(stack.viewControllers.count > 1)
        }

        private func setPushed(_ isPushed: Bool) {
            // A sheet inherits the tab's environment, but its stack isn't the tab's.
            guard let slot, let stack, stack.presentingViewController == nil else { return }
            slot.visibility.setPushed(isPushed, in: slot.tab)
        }
    }
}
