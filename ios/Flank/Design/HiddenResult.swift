//
//  HiddenResult.swift
//  Flank
//
//  What stands in for a result while spoiler-free mode hides it.
//

import SwiftUI

/// Where a score would be. Takes its size from the surroundings.
struct HiddenResultMark: View {
    var color: Color = .inkSoft

    var body: some View {
        Image(systemName: "eye.slash.fill")
            .imageScale(.medium)
            .foregroundStyle(color)
            .accessibilityLabel("Result hidden")
    }
}

/// Stands in for a part of a page that is all results, with the button that shows it.
struct HiddenResults: View {
    let title: LocalizedStringKey
    let message: LocalizedStringKey
    let actionTitle: LocalizedStringKey
    let show: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        EmptyState(.closedEye, title: title, message: message, actionTitle: actionTitle) {
            withAnimation(Motion.unless(reduceMotion, Motion.move), show)
        }
        .padding(.horizontal, Space.gutter)
        // Gone before the results it makes way for can be read.
        .transition(.makingWay(reduceMotion: reduceMotion))
    }
}
