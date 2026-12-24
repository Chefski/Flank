//
//  Tray.swift
//  Flank
//
//  The floating card that holds anything one tap away from a page.
//
//  Presented with a clear `fullScreenCover` that appears without UIKit's animation; the
//  tray draws and moves itself inside. A system sheet can't be made into this: it snaps
//  between measured detents instead of springing with its content, sets its own corners
//  and margins, and owns the drag. The cover is still a real presentation, so it sits
//  above the dock, takes VoiceOver with it, inherits the environment, and is closed by
//  `MatchRouter.dismissPresentedScreens()`.
//

import SwiftUI

extension View {
    /// Shows a tray while `isPresented` is true. Content gets the tray's side and bottom
    /// margins, and scrolls by itself when it is taller than the screen allows, so don't
    /// wrap it in a scroll view.
    ///
    /// Close it from inside with `@Environment(\.trayNavigator)`, or by setting
    /// `isPresented` to false.
    func flankTray<Content: View>(
        isPresented: Binding<Bool>,
        title: LocalizedStringKey,
        @ViewBuilder content: @escaping () -> Content
    ) -> some View {
        modifier(TrayPresenter(isPresented: isPresented, title: title, trayContent: content))
    }

    /// Shows a tray for `item`. Setting another item while it is open updates it in place.
    func flankTray<Item, Content: View>(
        item: Binding<Item?>,
        title: @escaping (Item) -> LocalizedStringKey,
        @ViewBuilder content: @escaping (Item) -> Content
    ) -> some View {
        modifier(ItemTrayPresenter(item: item, title: title, trayContent: content))
    }

    func flankTray<Item, Content: View>(
        item: Binding<Item?>,
        title: LocalizedStringKey,
        @ViewBuilder content: @escaping (Item) -> Content
    ) -> some View {
        flankTray(item: item, title: { _ in title }, content: content)
    }
}

// MARK: - Presentation

private struct TrayPresenter<TrayContent: View>: ViewModifier {
    @Binding var isPresented: Bool
    let title: LocalizedStringKey
    @ViewBuilder let trayContent: () -> TrayContent

    /// Outlives `isPresented` by the time the tray takes to leave.
    @State private var isCovering = false

    func body(content: Content) -> some View {
        content
            .onChange(of: isPresented, initial: true) {
                if isPresented { setCovering(true) }
            }
            .fullScreenCover(isPresented: covering) {
                TraySurface(isPresented: $isPresented, title: title, onClosed: { setCovering(false) }) {
                    trayContent()
                }
                .presentationBackground(.clear)
            }
    }

    /// SwiftUI writes false here when something else closes the cover: `dismiss()` in the
    /// content, or UIKit clearing the screen for a match.
    private var covering: Binding<Bool> {
        Binding(
            get: { isCovering },
            set: { newValue in
                guard !newValue else { return }
                isPresented = false
                setCovering(false)
            }
        )
    }

    private func setCovering(_ newValue: Bool) {
        guard isCovering != newValue else { return }
        var transaction = Transaction()
        transaction.disablesAnimations = true
        withTransaction(transaction) { isCovering = newValue }
    }
}

private struct ItemTrayPresenter<Item, TrayContent: View>: ViewModifier {
    @Binding var item: Item?
    let title: (Item) -> LocalizedStringKey
    @ViewBuilder let trayContent: (Item) -> TrayContent

    /// Keeps the tray filled while it leaves, when `item` is already nil.
    @State private var lastItem: Item?

    func body(content: Content) -> some View {
        let shown = item ?? lastItem
        content
            .modifier(TrayPresenter(
                isPresented: Binding(get: { item != nil }, set: { isPresented in
                    guard !isPresented else { return }
                    // The item may have been swapped for another while the tray was open.
                    lastItem = item ?? lastItem
                    item = nil
                }),
                title: shown.map(title) ?? ""
            ) {
                if let shown { trayContent(shown) }
            })
            .onChange(of: item != nil, initial: true) { lastItem = item ?? lastItem }
    }
}

// MARK: - Area

/// The part of the screen a tray may cover, as insets. Leaves out the rail with its camera
/// and, on a half-open phone, one side of the fold: a tray across it would be bent.
struct TrayArea: Equatable {
    /// From the top of the safe area.
    var top: CGFloat = 0
    /// From the edges of the screen.
    var leading: CGFloat = 0
    var trailing: CGFloat = 0

    /// - Parameter fold: The fold while the phone is bent, in the safe area's coordinates.
    init(safeArea: EdgeInsets, fold: CGRect?) {
        leading = safeArea.leading
        trailing = safeArea.trailing
        guard let fold else { return }
        if fold.height > fold.width {
            leading = safeArea.leading + fold.maxX
        } else {
            top = max(fold.maxY, 0)
        }
    }

    fileprivate init(_ screen: GeometryProxy) {
        var fold: CGRect?
        if #available(iOS 27.1, *) {
            fold = screen.reservedRegions(kind: .division).first?.frame
        }
        self.init(safeArea: screen.safeAreaInsets, fold: fold)
    }
}

// MARK: - Surface

/// The dimmed page and the tray itself.
private struct TraySurface<Content: View>: View {
    @Binding var isPresented: Bool
    let title: LocalizedStringKey
    let onClosed: () -> Void
    @ViewBuilder let content: () -> Content

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var colorScheme

    @State private var navigator = TrayNavigator()
    /// 1 is below the screen, 0 is in place.
    @State private var closed: CGFloat = 1
    /// Points the finger has moved the tray from its place.
    @State private var drag: CGFloat = 0
    /// Where the tray was when the finger landed.
    @State private var dragStart: CGFloat = 0
    @State private var live = LivePosition()
    @State private var closings = 0
    /// The margin the tray had when it started to leave. The keyboard goes at the same
    /// moment, and without this the tray would drop to the bottom before sliding away.
    @State private var leavingGap: CGFloat?
    @State private var trayHeight: CGFloat = 0
    /// Nil until the content has been laid out once; the tray waits for it to open.
    @State private var contentHeight: CGFloat?
    @State private var scrollPosition = ScrollPosition(edge: .top)
    @State private var isScrolled = false

    private let sideMargin: CGFloat = 10
    private let padding: CGFloat = 20

    var body: some View {
        GeometryReader { screen in
            let bottomGap = leavingGap ?? bottomGap(for: screen.safeAreaInsets.bottom)
            let area = TrayArea(screen)
            ZStack(alignment: .bottom) {
                dim
                tray
                    .frame(maxWidth: 480)
                    .frame(
                        maxHeight: screen.size.height - area.top + screen.safeAreaInsets.bottom - bottomGap - sideMargin,
                        alignment: .bottom
                    )
                    .modifier(TrayPlacement(
                        closed: closed,
                        drag: drag,
                        travel: trayHeight + bottomGap,
                        gap: bottomGap,
                        fades: reduceMotion,
                        live: live
                    ))
                    .padding(.horizontal, sideMargin)
                    .padding(.leading, area.leading)
                    .padding(.trailing, area.trailing)
                    .padding(.bottom, bottomGap)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
            .ignoresSafeArea()
        }
        .background { ModalForVoiceOver() }
        .environment(\.trayNavigator, navigator)
        .environment(\.controlFill, .raisedSurface)
        .onAppear {
            // Only the binding: capturing the view would have the navigator hold itself.
            navigator.close = { [$isPresented] in $isPresented.wrappedValue = false }
        }
        .onChange(of: isPresented) { move() }
        .onChange(of: contentHeight == nil) { move() }
    }

    /// Clear of the home indicator, or a small step above the keyboard.
    private func bottomGap(for inset: CGFloat) -> CGFloat {
        let isKeyboardUp = inset > 100
        return isKeyboardUp ? inset + sideMargin : max(sideMargin, inset - 10)
    }

    private var dim: some View {
        Color.black
            // Covers the page from its first frame. The cover's size only settles as the
            // tray starts to open, and would otherwise grow up the screen on its spring.
            .transaction { $0.animation = nil }
            .opacity(colorScheme == .dark ? 0.62 : 0.46)
            .opacity((1 - closed) * (1 - max(0, drag) / max(trayHeight, 1)))
            .contentShape(.rect)
            .onTapGesture { isPresented = false }
            .accessibilityHidden(true)
    }

    private var tray: some View {
        VStack(spacing: 0) {
            header
            scroller
        }
        .background(Color.raised)
        .clipShape(.rect(cornerRadius: Radius.tray, style: .continuous))
        .contentShape(.rect(cornerRadius: Radius.tray, style: .continuous))
        .geometryGroup()
        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { trayHeight = $0 }
        .gesture(TrayPanGesture(isEnabled: isPresented, onChange: pan))
        .accessibilityElement(children: .contain)
        .accessibilityAddTraits(.isModal)
        .accessibilityAction(.escape) { isPresented = false }
    }

    private var header: some View {
        HStack(alignment: .top, spacing: 12) {
            Text(navigator.stepTitle ?? title)
                .font(.title3.weight(.bold))
                .foregroundStyle(Color.ink)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)
                .id(navigator.depth)
                .transition(reduceMotion ? AnyTransition.opacity : AnyTransition(.blurReplace))
                .frame(maxWidth: .infinity, minHeight: 32, alignment: .leading)
            Button {
                if navigator.depth > 0 {
                    navigator.pop()
                } else {
                    isPresented = false
                }
            } label: {
                Image(systemName: navigator.depth > 0 ? "chevron.backward" : "xmark")
                    .font(.system(size: 12, weight: .heavy))
                    .contentTransition(reduceMotion ? .opacity : .symbolEffect(.replace))
                    .foregroundStyle(Color.inkSoft)
                    .frame(width: 32, height: 32)
                    .background(Color.raisedSurface, in: .circle)
                    .padding(6)
            }
            .buttonStyle(PressableStyle())
            .accessibilityLabel(navigator.depth > 0 ? Text("Back") : Text("Close"))
            // The target is 44pt; only the 32pt circle lines up with the margins.
            .padding(-6)
        }
        .padding(.horizontal, padding)
        .padding(.top, padding)
        .padding(.bottom, 12)
        .animation(Motion.unless(reduceMotion, Motion.move), value: navigator.depth)
    }

    private var scroller: some View {
        ScrollView {
            content()
                // Content that changes size moves on the tray's own spring, so what sits
                // at the bottom stays at the bottom while the tray grows.
                .transaction { transaction in
                    if transaction.animation == nil, !transaction.disablesAnimations {
                        transaction.animation = Motion.unless(reduceMotion, Motion.move)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, padding)
                .padding(.bottom, padding)
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height in
                    guard contentHeight != nil else {
                        contentHeight = height
                        return
                    }
                    withAnimation(Motion.unless(reduceMotion, Motion.move)) { contentHeight = height }
                }
        }
        .scrollPosition($scrollPosition)
        .scrollBounceBehavior(.basedOnSize)
        .onScrollGeometryChange(for: Bool.self) { $0.contentOffset.y > 1 } action: { isScrolled = $1 }
        // Long content melts away under the title instead of being cut off by it.
        .mask {
            VStack(spacing: 0) {
                LinearGradient(colors: [.black.opacity(isScrolled ? 0 : 1), .black], startPoint: .top, endPoint: .bottom)
                    .frame(height: 16)
                Color.black
            }
            .animation(Motion.settle, value: isScrolled)
        }
        .frame(maxHeight: contentHeight ?? 0)
        .onChange(of: navigator.depth) { scrollPosition.scrollTo(edge: .top) }
    }

    // MARK: Moving

    private func move() {
        guard contentHeight != nil else {
            // Closed again before it was ever drawn.
            if !isPresented { onClosed() }
            return
        }
        if isPresented {
            withAnimation(Motion.unless(reduceMotion, Motion.move)) {
                closed = 0
                drag = 0
                leavingGap = nil
            }
            return
        }
        leavingGap = live.gap
        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
        closings += 1
        let closing = closings
        // Quicker than it came: the page underneath can't be used until it is gone.
        withAnimation(Motion.unless(reduceMotion, Motion.select), completionCriteria: .logicallyComplete) {
            closed = 1
            drag = 0
        } completion: {
            // Opening again, or a later closing, takes over from this one.
            if !isPresented, closing == closings { onClosed() }
        }
    }

    private func pan(_ phase: TrayPanGesture.Phase) {
        switch phase {
        case .began:
            // Picks the tray up from where it is on screen, even halfway through opening.
            dragStart = live.offset
            follow(dragStart)
        case .moved(let translation):
            follow(rubberBanded(dragStart + translation))
        case .ended(let translation, let velocity):
            let landing = dragStart + translation + velocity * 0.15
            if landing > trayHeight * 0.45 {
                isPresented = false
            } else {
                withAnimation(Motion.unless(reduceMotion, Motion.move)) { drag = 0 }
            }
        }
    }

    /// Moves with the finger, remembering its speed for the spring that follows.
    private func follow(_ offset: CGFloat) {
        var transaction = Transaction()
        transaction.tracksVelocity = true
        withTransaction(transaction) {
            closed = 0
            drag = offset
        }
    }

    /// Down is free; up gives less and less, and never more than about 40 points.
    private func rubberBanded(_ offset: CGFloat) -> CGFloat {
        guard offset < 0 else { return offset }
        let limit: CGFloat = 40
        return -limit * (1 - 1 / (-offset * 0.4 / limit + 1))
    }
}

/// Keeps VoiceOver out of the page behind. A clear cover leaves that page in the window,
/// and SwiftUI's modal trait only reaches the views beside it inside the cover.
private struct ModalForVoiceOver: UIViewRepresentable {
    func makeUIView(context: Context) -> UIView { Probe() }
    func updateUIView(_ view: UIView, context: Context) {}

    private final class Probe: UIView {
        override func didMoveToWindow() {
            super.didMoveToWindow()
            guard let window else { return }
            var top: UIView = self
            while let parent = top.superview, parent !== window { top = parent }
            top.accessibilityViewIsModal = true
        }
    }
}

/// Where the tray is on screen right now, animation included.
@MainActor
private final class LivePosition {
    var offset: CGFloat = 0
    var gap: CGFloat = 0
}

/// Moves the tray, and reports each animated step to `live`.
private struct TrayPlacement: ViewModifier, @MainActor Animatable {
    var closed: CGFloat
    var drag: CGFloat
    let travel: CGFloat
    let gap: CGFloat
    /// Fades in place instead of travelling, for Reduce Motion.
    let fades: Bool
    let live: LivePosition

    var animatableData: AnimatablePair<CGFloat, CGFloat> {
        get { AnimatablePair(closed, drag) }
        set {
            closed = newValue.first
            drag = newValue.second
        }
    }

    func body(content: Content) -> some View {
        let offset = drag + (fades ? 0 : closed * travel)
        live.offset = offset
        live.gap = gap
        return content
            .offset(y: offset)
            .opacity(fades ? 1 - closed : (closed >= 1 ? 0 : 1))
    }
}
