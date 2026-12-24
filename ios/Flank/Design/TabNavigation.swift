//
//  TabNavigation.swift
//  Flank
//
//  How a tab opens pages: on top of its list, or next to it on a display with the room.
//

import SwiftUI
import UIKit

// MARK: - Navigation

/// The navigation of a tab. Put a `ScreenScaffold` in it, and open pages from there with
/// `NavigationLink` or `navigationDestination` as in any stack.
///
/// On the open display of iPhone Duo held sideways, the list stays on one side and the
/// page opens on the other. Everywhere else it is a stack. Closing, opening and turning
/// the phone goes from one to the other and keeps every page as it was.
struct TabNavigation<Element: Hashable, Root: View, Destination: View>: View {
    private let tab: FlankTab
    private let path: Binding<[Element]>?
    private let root: Root
    private let destination: (Element) -> Destination

    @State private var openPage = OpenPage()
    @Environment(\.isSplit) private var isSplit

    /// - Parameters:
    ///   - path: Set it to one element to open that page from code. Pages opened with a
    ///     link don't have to show up in it.
    ///   - destination: The page of an element of `path`, or of a link's `value`.
    init(
        _ tab: FlankTab,
        path: Binding<[Element]>,
        @ViewBuilder root: () -> Root,
        @ViewBuilder destination: @escaping (Element) -> Destination
    ) {
        self.tab = tab
        self.path = path
        self.root = root()
        self.destination = destination
    }

    var body: some View {
        Group {
            if #available(iOS 27.1, *) {
                split
            } else {
                stack
            }
        }
        .environment(\.openPage, openPage)
    }

    @ViewBuilder
    private var stack: some View {
        if let path {
            NavigationStack(path: path) {
                root.navigationDestination(for: Element.self, destination: destination)
            }
        } else {
            NavigationStack { root }
        }
    }

    /// Also where only one column fits: it is the split view that carries the open pages
    /// over when the phone is closed or opened.
    private var split: some View {
        NavigationSplitView {
            Group {
                if let path {
                    root
                        .navigationDestination(for: Element.self, destination: destination)
                        .navigationDestination(item: last(of: path), destination: destination)
                } else {
                    root
                }
            }
            // The scaffold hides the bar too, but a split view only listens out here.
            .toolbar(removing: .sidebarToggle)
            .toolbarVisibility(.hidden, for: .navigationBar)
            .keepsBarHidden(true)
            // No maximum: half-open, the system widens the list up to the fold.
            .navigationSplitViewColumnWidth(min: 320, ideal: SplitLayout.listWidth)
        } detail: {
            NavigationStack { NothingOpen(tab: tab) }
        }
        .navigationSplitViewStyle(.balanced)
        // Upright, the system would show the page and hide the list with no way back.
        .environment(\.horizontalSizeClass, isSplit ? .regular : .compact)
    }

    private func last(of path: Binding<[Element]>) -> Binding<Element?> {
        Binding(
            get: { path.wrappedValue.last },
            set: { path.wrappedValue = $0.map { [$0] } ?? [] }
        )
    }
}

extension TabNavigation where Element == Never, Destination == EmptyView {
    init(_ tab: FlankTab, @ViewBuilder root: () -> Root) {
        self.tab = tab
        path = nil
        self.root = root()
        destination = { (_: Never) -> EmptyView in }
    }
}

enum SplitLayout {
    /// Room for a list and a page that are each at least as wide as a small iPhone.
    static let minimumWidth: CGFloat = 760
    /// As much room for the rows as on the outer display, so that nothing wraps on opening.
    static let listWidth: CGFloat = 384

    static func isSplit(width: CGFloat, sizeClass: UserInterfaceSizeClass?) -> Bool {
        sizeClass == .regular && width >= minimumWidth
    }
}

/// The other half of the display before anything has been opened.
private struct NothingOpen: View {
    let tab: FlankTab

    var body: some View {
        Group {
            switch tab {
            case .matches: EmptyState(.calendar, title: "No match open", message: "Pick one from the list.")
            case .events: EmptyState(.trophy, title: "No event open", message: "Pick one from the list.")
            case .rankings: EmptyState(.chart, title: "No profile open", message: "Pick a team or a player.")
            case .news: EmptyState(.newspaper, title: "No story open", message: "Pick one from the list.")
            case .search: EmptyState(.magnifier, title: "Nothing open", message: "Pick a result from the list.")
            }
        }
        .frame(maxHeight: .infinity)
        .background(Color.canvas.ignoresSafeArea())
        .toolbarVisibility(.hidden, for: .navigationBar)
    }
}

// MARK: - What is open

/// A page that rows lead to.
enum FlankPage: Hashable {
    case match(Int)
    case event(Int)
    case team(Int)
    case player(Int)
    case article(Int)
}

/// The page next to the list, so that the list can mark its row.
@MainActor
@Observable
final class OpenPage {
    var page: FlankPage?
}

extension EnvironmentValues {
    /// Whether a list has its open page next to it. Set by `DockTabView`.
    @Entry var isSplit = false
    @Entry fileprivate var openPage: OpenPage?
}

extension View {
    /// Marks this row while the page it leads to is open next to the list.
    func marksOpenPage(_ page: FlankPage?) -> some View {
        modifier(OpenPageMark(page: page))
    }

    /// Follows where a pushed page is: says whether it can go back, and tells the list
    /// when it is the page next to it. Part of `detailScreen(title:)`.
    func tracksPlace(as page: FlankPage?, canGoBack: Binding<Bool>) -> some View {
        modifier(PlaceTracker(page: page, canGoBack: canGoBack))
    }

    /// Runs `action` when this page has been closed. Unlike `onDisappear`, it doesn't run
    /// when another page opens on top of this one, or when another tab is picked.
    func onPageClosed(perform action: @escaping () -> Void) -> some View {
        background {
            PageLevelReader(onLevel: { _ in }, onRemoved: action)
                .frame(width: 0, height: 0)
                .accessibilityHidden(true)
        }
    }
}

private struct OpenPageMark: ViewModifier {
    let page: FlankPage?

    @Environment(\.isSplit) private var isSplit
    @Environment(\.openPage) private var openPage
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    /// How far the mark reaches past the row, which has no padding of its own.
    private static let outset: CGFloat = 10

    func body(content: Content) -> some View {
        let isOpen = isSplit && page != nil && openPage?.page == page
        content
            .background {
                RoundedRectangle(cornerRadius: Radius.medium, style: .continuous)
                    .fill(Color.surface)
                    .padding(.horizontal, -Self.outset)
                    .opacity(isOpen ? 1 : 0)
                    .animation(Motion.unless(reduceMotion, Motion.reduced), value: isOpen)
            }
            .accessibilityAddTraits(isOpen ? .isSelected : [])
    }
}

private struct PlaceTracker: ViewModifier {
    let page: FlankPage?
    @Binding var canGoBack: Bool

    /// 1 for a page opened from the list, 2 for one opened from that, and so on. Stays the
    /// same when the phone is closed or opened.
    @State private var level: Int?
    @Environment(\.isSplit) private var isSplit
    @Environment(\.openPage) private var openPage

    func body(content: Content) -> some View {
        content
            .background {
                PageLevelReader(
                    onLevel: { level = $0 },
                    onRemoved: { [openPage] in
                        if let page, openPage?.page == page { openPage?.page = nil }
                    }
                )
                .frame(width: 0, height: 0)
                .accessibilityHidden(true)
            }
            // The page next to the list has nothing before it to go back to.
            .onChange(of: isSplit && level == 1, initial: true) { _, isBesideList in
                canGoBack = !isBesideList
            }
            .onChange(of: level == 1 ? page : nil, initial: true) { _, page in
                if let page { openPage?.page = page }
            }
    }
}

private struct PageLevelReader: UIViewControllerRepresentable {
    let onLevel: (Int) -> Void
    let onRemoved: () -> Void

    func makeUIViewController(context: Context) -> Controller { Controller() }

    func updateUIViewController(_ controller: Controller, context: Context) {
        controller.onLevel = onLevel
        controller.onRemoved = onRemoved
    }

    static func dismantleUIViewController(_ controller: Controller, coordinator: ()) {
        controller.onRemoved?()
    }

    final class Controller: UIViewController {
        var onLevel: ((Int) -> Void)?
        var onRemoved: (() -> Void)?
        private var level: Int?

        override func viewWillAppear(_ animated: Bool) {
            super.viewWillAppear(animated)
            report()
        }

        override func viewDidAppear(_ animated: Bool) {
            super.viewDidAppear(animated)
            // Not in the stack yet when a screen appears without a transition.
            report()
        }

        private func report() {
            guard level == nil, let stack = navigationController else { return }
            var screen: UIViewController = self
            while let parent = screen.parent, parent !== stack { screen = parent }
            guard let index = stack.viewControllers.firstIndex(of: screen) else { return }
            // Beside the list, the page is the first in a stack of its own.
            let isBesideList = stack.splitViewController?.isCollapsed == false
            level = isBesideList ? index + 1 : index
            onLevel?(isBesideList ? index + 1 : index)
        }
    }
}
