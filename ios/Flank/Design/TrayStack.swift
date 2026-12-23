//
//  TrayStack.swift
//  Flank
//

import SwiftUI

/// A further step inside a tray, usually a case of an enum the tray's content owns.
protocol TrayStep: Hashable {
    /// Replaces the tray's title while this step is showing.
    var trayTitle: LocalizedStringKey { get }
}

/// What a tray's content can ask of the tray around it: `@Environment(\.trayNavigator)`.
/// It is nil outside a tray.
@MainActor
@Observable
final class TrayNavigator {
    fileprivate(set) var stepTitle: LocalizedStringKey?
    /// How many steps in the tray is. Zero is where it opened.
    fileprivate(set) var depth = 0
    @ObservationIgnored fileprivate var goBack: () -> Void = {}
    @ObservationIgnored var close: () -> Void = {}

    /// Goes back one step. Does nothing on the first.
    func pop() {
        guard depth > 0 else { return }
        goBack()
    }

    /// Closes the whole tray, from any step.
    func dismiss() {
        close()
    }
}

extension EnvironmentValues {
    @Entry var trayNavigator: TrayNavigator?
}

/// Tray content with more than one step. Append to `path` to go a step in: the content
/// slides across, the tray's title changes, its X becomes a back chevron, and its height
/// springs to fit.
///
///     .flankTray(isPresented: $isShowingFilters, title: "Filters") {
///         TrayStack(path: $path) {
///             SelectButton(title: region.name) { path.append(FilterStep.region) }
///         } step: { step in
///             switch step { case .region: RegionOptions(…) }
///         }
///     }
///
/// Keep `path` in the content's own view, so the tray opens on its first step each time.
struct TrayStack<Step: TrayStep, Root: View, Content: View>: View {
    @Binding private var path: [Step]
    private let root: Root
    private let content: (Step) -> Content

    @Environment(\.trayNavigator) private var navigator
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var course = SwitchCourse<[Step]>()

    init(
        path: Binding<[Step]>,
        @ViewBuilder root: () -> Root,
        @ViewBuilder step: @escaping (Step) -> Content
    ) {
        _path = path
        self.root = root()
        self.content = step
    }

    var body: some View {
        course.head(to: path) { previous in path.count >= previous.count }
        return ZStack(alignment: .top) {
            Group {
                if let step = path.last {
                    content(step)
                } else {
                    root
                }
            }
            .frame(maxWidth: .infinity, alignment: .top)
            .id(path)
            .transition(DirectionalTransition(course: course, travel: reduceMotion ? 0 : 44, snapsHeight: true))
        }
        .animation(Motion.unless(reduceMotion, Motion.move), value: path)
        .onChange(of: path, initial: true) {
            guard let navigator else { return }
            // Only the binding, or the navigator would hold itself through this view.
            navigator.goBack = { [$path] in _ = $path.wrappedValue.popLast() }
            navigator.stepTitle = path.last?.trayTitle
            navigator.depth = path.count
        }
        .onDisappear {
            navigator?.stepTitle = nil
            navigator?.depth = 0
        }
    }
}
