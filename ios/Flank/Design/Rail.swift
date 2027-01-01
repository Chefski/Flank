//
//  Rail.swift
//  Flank
//
//  The strip beside the camera of iPhone Duo. Its displays are wide and short, so the
//  dock and a screen's round buttons go in there instead of above and below the content.
//

import SwiftUI

extension EnvironmentValues {
    /// The side with the rail, or nil where bars go at the top and bottom: on every other
    /// iPhone, on the open display held upright, and in the list next to an open page.
    var railEdge: HorizontalEdge? {
        if #available(iOS 27.1, *) { toolbarVerticalEdge } else { nil }
    }

    /// Whether the dock is in the rail, so that nothing has to stay clear of it. Not the
    /// same as `railEdge`, which is nil in a list that has an open page next to it.
    @Entry var isDockInRail = false
}

// MARK: - Placing things in the rail

extension View {
    /// Puts a screen's buttons in the rail, below the camera and the clock. Rows that scroll
    /// sideways melt away where the rail starts, instead of passing under the buttons.
    /// Shows nothing where there is no rail.
    func rail(
        glow: ScreenGlow,
        strength: @escaping @MainActor () -> CGFloat,
        @ViewBuilder buttons: () -> some View
    ) -> some View {
        overlay { RailBackdrop(canvas: GlowingCanvas(glow: glow, strength: strength)) }
            .overlay { Rail(alignment: .top, content: VStack(spacing: 8, content: buttons)) }
    }

    /// Puts the dock at the bottom of the rail.
    func railDock(@ViewBuilder dock: () -> some View) -> some View {
        overlay { Rail(alignment: .bottom, content: dock()) }
    }

    /// Keeps the top of a screen off the edge of the display where no status bar or
    /// navigation bar does. Changes nothing on displays with a status bar at the top.
    func keepsOffTopEdge() -> some View {
        modifier(TopEdgeGap())
    }
}

private struct Rail<Content: View>: View {
    let alignment: VerticalAlignment
    let content: Content

    @Environment(\.railEdge) private var edge

    var body: some View {
        if let edge {
            GeometryReader { proxy in
                let side: Edge.Set = edge == .leading ? .leading : .trailing
                let inset = edge == .leading ? proxy.safeAreaInsets.leading : proxy.safeAreaInsets.trailing
                let width = RailLayout.width(inset: inset)
                content
                    .frame(width: width)
                    .padding(.top, alignment == .top ? top(proxy, edge: edge, width: width) : 0)
                    .frame(
                        maxWidth: .infinity,
                        maxHeight: .infinity,
                        alignment: Alignment(horizontal: edge == .leading ? .leading : .trailing, vertical: alignment)
                    )
                    // The rail is outside the safe area, which this view fills.
                    .padding(side, -inset)
            }
        }
    }

    private func top(_ proxy: GeometryProxy, edge: HorizontalEdge, width: CGFloat) -> CGFloat {
        guard #available(iOS 27.1, *) else { return 0 }
        return RailLayout.top(
            occlusions: proxy.reservedRegions(kind: .occlusion).map(\.frame),
            rail: CGRect(
                x: edge == .leading ? -width : proxy.size.width,
                y: 0,
                width: width,
                height: proxy.size.height
            )
        )
    }
}

private struct RailBackdrop: View {
    let canvas: GlowingCanvas

    @Environment(\.railEdge) private var edge

    private static let fade: CGFloat = 14

    var body: some View {
        if let edge {
            canvas
                .ignoresSafeArea()
                .mask { strip(edge) }
        }
    }

    private func strip(_ edge: HorizontalEdge) -> some View {
        GeometryReader { proxy in
            let isLeading = edge == .leading
            let width = isLeading ? proxy.safeAreaInsets.leading : proxy.safeAreaInsets.trailing
            HStack(spacing: 0) {
                LinearGradient(colors: [.black.opacity(0), .black], startPoint: .leading, endPoint: .trailing)
                    .frame(width: Self.fade)
                Color.black
            }
            .scaleEffect(x: isLeading ? -1 : 1)
            .frame(width: width)
            .frame(maxWidth: .infinity, alignment: isLeading ? .leading : .trailing)
            .padding(isLeading ? .leading : .trailing, -width)
            .ignoresSafeArea(edges: .vertical)
        }
    }
}

enum RailLayout {
    /// The least there is above the first button.
    static let minimumTop: CGFloat = 14
    /// What the system reserves for bars at the side.
    static let standardWidth: CGFloat = 84

    /// For the left app in Split View, only the screens inside a tab are told about the rail.
    /// The dock is outside them and sees no inset.
    static func width(inset: CGFloat) -> CGFloat {
        inset > 0 ? inset : standardWidth
    }

    /// Where the rail is free from: below the camera and the clock, if they are in it.
    static func top(occlusions: [CGRect], rail: CGRect) -> CGFloat {
        let covered = occlusions
            // Only what sits at the top. Something further down leaves room above it.
            .filter { $0.intersects(rail) && $0.minY < rail.midY && $0.maxY < rail.maxY }
            .map(\.maxY)
            .max() ?? 0
        return max(covered, minimumTop)
    }
}

private struct TopEdgeGap: ViewModifier {
    @State private var inset: CGFloat?

    func body(content: Content) -> some View {
        content
            .safeAreaPadding(.top, inset.map { max(RailLayout.minimumTop - $0, 0) } ?? 0)
            .onGeometryChange(for: CGFloat.self, of: \.safeAreaInsets.top) { inset = $0 }
    }
}
