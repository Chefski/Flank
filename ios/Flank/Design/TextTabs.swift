//
//  TextTabs.swift
//  Flank
//
//  Big words that switch between a page's two or three equal halves. The sections of a
//  detail page are chips instead: see `ChipPicker`.
//

import SwiftUI

/// One tab: the value it selects and the word people read.
struct TabItem<Value: Hashable>: Identifiable {
    let value: Value
    fileprivate let title: Text

    var id: Value { value }

    init(_ title: LocalizedStringKey, value: Value) {
        self.value = value
        self.title = Text(title)
    }

    /// For titles that are data, not copy, such as an event's stage names.
    init(verbatim title: String, value: Value) {
        self.value = value
        self.title = Text(verbatim: title)
    }
}

// MARK: - Text tabs

/// Plain big words side by side: the selected one in ink, the others greyed. Words that
/// don't fit wrap onto the next line, so it holds up at accessibility sizes.
struct TextTabs<Value: Hashable>: View {
    @Binding private var selection: Value
    private let items: [TabItem<Value>]

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    init(selection: Binding<Value>, items: [TabItem<Value>]) {
        _selection = selection
        self.items = items
    }

    var body: some View {
        WordWrapLayout(spacing: 18) {
            ForEach(items) { item in
                let isSelected = item.value == selection
                Button {
                    selection = item.value
                } label: {
                    item.title
                        .font(.title2.weight(.bold))
                        .foregroundStyle(isSelected ? Color.ink : Color.inkSoft)
                        .multilineTextAlignment(.leading)
                        .frame(minHeight: 44)
                }
                .buttonStyle(PressableStyle())
                .accessibilityAddTraits(isSelected ? .isSelected : [])
            }
        }
        .animation(Motion.unless(reduceMotion, Motion.select), value: selection)
        .accessibilityElement(children: .contain)
        .accessibilityAddTraits(.isTabBar)
        .sensoryFeedback(.selection, trigger: selection)
    }
}

/// Left to right, then onto the next line, like text.
struct WordWrapLayout: Layout {
    let spacing: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let frames = frames(in: proposal.width ?? .infinity, subviews: subviews)
        return CGSize(
            width: frames.map(\.maxX).max() ?? 0,
            height: frames.map(\.maxY).max() ?? 0
        )
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        for (subview, frame) in zip(subviews, frames(in: bounds.width, subviews: subviews)) {
            subview.place(
                at: CGPoint(x: bounds.minX + frame.minX, y: bounds.minY + frame.minY),
                proposal: ProposedViewSize(frame.size)
            )
        }
    }

    private func frames(in width: CGFloat, subviews: Subviews) -> [CGRect] {
        var origin = CGPoint.zero
        var lineHeight: CGFloat = 0
        return subviews.map { subview in
            let size = subview.sizeThatFits(ProposedViewSize(width: width, height: nil))
            // Half a point of slack: the width we return comes back slightly rounded.
            if origin.x > 0, origin.x + size.width > width + 0.5 {
                origin = CGPoint(x: 0, y: origin.y + lineHeight)
                lineHeight = 0
            }
            defer {
                origin.x += size.width + spacing
                lineHeight = max(lineHeight, size.height)
            }
            return CGRect(origin: origin, size: size)
        }
    }
}
