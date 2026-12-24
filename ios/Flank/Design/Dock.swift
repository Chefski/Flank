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
    @State private var width: CGFloat = 0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.railEdge) private var railEdge
    @Environment(\.horizontalSizeClass) private var sizeClass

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
        .environment(\.isDockInRail, railEdge != nil)
        .environment(\.isSplit, SplitLayout.isSplit(width: width, sizeClass: sizeClass))
        .onGeometryChange(for: CGFloat.self, of: \.size.width) { width = $0 }
        // Pinned to the bottom of the screen, not the top of the keyboard, so it slides out
        // of sight instead of up over the content.
        .overlay(alignment: .bottom) {
            if railEdge == nil {
                dock(.horizontal)
                    .frame(maxHeight: .infinity, alignment: .bottom)
                    .ignoresSafeArea(.keyboard)
            }
        }
        .overlay {
            Color.clear
                .railDock { dock(.vertical) }
                .ignoresSafeArea(.keyboard)
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { notification in
            // Opening iPhone Duo announces a keyboard with no height, and never its leaving.
            let frame = notification.userInfo?[UIResponder.keyboardFrameEndUserInfoKey] as? CGRect
            isKeyboardUp = (frame?.height ?? 0) > 0
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { _ in
            isKeyboardUp = false
        }
    }

    private func dock(_ axis: Axis) -> some View {
        FlankDock(selection: $selection, axis: axis)
            .padding(.bottom, FlankDock.bottomGap)
            // Down, also from the rail: far enough to clear the bottom edge and the shadow.
            .offset(y: isDockHidden && !reduceMotion ? FlankDock.length(axis) + 80 : 0)
            .opacity(isDockHidden && reduceMotion ? 0 : 1)
            .animation(Motion.unless(reduceMotion, Motion.move), value: isDockHidden)
            .allowsHitTesting(!isDockHidden)
            .accessibilityHidden(isDockHidden)
    }
}

extension EnvironmentValues {
    /// Changes when the current tab is tapped again. `ScreenScaffold` scrolls to the top
    /// by itself; read this only in a tab root with its own scroll view.
    @Entry var scrollToTopTrigger = 0

    @Entry fileprivate var dockSlot: DockSlot?
}

// MARK: - Dock

/// A capsule of icons floating above the home indicator, or standing in the rail. Tap one,
/// or slide a finger along the dock and let go on the one you want.
struct FlankDock: View {
    /// Space between the dock and the bottom safe area.
    static let bottomGap: CGFloat = 4
    /// Bottom inset, on top of the safe area, that lets the end of a scrolling screen
    /// rest above the dock. `ScreenScaffold` already applies it.
    static let clearance: CGFloat = itemSize.height + inset * 2 + bottomGap + 20

    private static let itemSize = CGSize(width: 58, height: 48)
    private static let inset: CGFloat = 5

    @Binding var selection: FlankTab
    var axis: Axis = .horizontal

    /// How far the dock reaches up from its bottom gap.
    static func length(_ axis: Axis) -> CGFloat {
        let items = axis == .horizontal ? 1 : CGFloat(FlankTab.allCases.count)
        return itemSize.height * items + inset * 2
    }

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
        let layout = axis == .horizontal ? AnyLayout(HStackLayout(spacing: 0)) : AnyLayout(VStackLayout(spacing: 0))
        layout {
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
        let isHorizontal = axis == .horizontal
        let (along, across) = isHorizontal ? (location.x, location.y) : (location.y, location.x)
        let (length, thickness) = isHorizontal
            ? (Self.itemSize.width, Self.itemSize.height)
            : (Self.itemSize.height, Self.itemSize.width)
        guard (-60...thickness + 60).contains(across) else { return nil }
        let index = Int((along / length).rounded(.down))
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
    @Environment(\.isSplit) private var isSplit

    func makeUIViewController(context: Context) -> Controller {
        Controller()
    }

    func updateUIViewController(_ controller: Controller, context: Context) {
        controller.slot = slot
        controller.isSplit = isSplit
    }

    static func dismantleUIViewController(_ controller: Controller, coordinator: ()) {
        // Covers a stack emptied while its tab was off screen, which has no transition.
        controller.report()
    }

    final class Controller: UIViewController {
        var slot: DockSlot?
        /// Opening, closing and turning iPhone Duo moves pages between the list's stack and
        /// one next to it, without them coming or going.
        var isSplit = false {
            didSet {
                guard isSplit != oldValue else { return }
                // Once the pages are in their new place.
                DispatchQueue.main.async { [weak self] in self?.report() }
            }
        }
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
                self?.report()
            }
        }

        func report() {
            if let navigationController {
                stack = navigationController
            }
            guard let stack else { return }
            // Next to its list, a page has a side of its own and leaves the dock alone.
            let isBesideList = stack.splitViewController?.isCollapsed == false
            // UIKit updates `viewControllers` before the transition starts.
            setPushed(!isBesideList && stack.viewControllers.count > 1)
        }

        private func setPushed(_ isPushed: Bool) {
            // A sheet inherits the tab's environment, but its stack isn't the tab's.
            guard let slot, let stack, stack.presentingViewController == nil else { return }
            slot.visibility.setPushed(isPushed, in: slot.tab)
        }
    }
}
