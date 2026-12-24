//
//  DesignGallery.swift
//  Flank
//
//  Debug builds only: launch with `-gallery <page>` to see one family of components on
//  its own, in every state, without needing live data.
//

#if DEBUG
import SwiftUI

struct DesignGallery: View {
    enum Page: String {
        case navigation, controls, matches, lists, activity
    }

    static var requestedPage: Page? {
        let arguments = ProcessInfo.processInfo.arguments
        guard let flag = arguments.firstIndex(of: "-gallery"), arguments.indices.contains(flag + 1) else { return nil }
        return Page(rawValue: arguments[flag + 1])
    }

    let page: Page

    var body: some View {
        switch page {
        case .navigation: NavigationGallery()
        case .controls: ControlsGallery()
        case .matches: MatchesGallery()
        case .lists: ListsGallery()
        case .activity: ActivityGallery()
        }
    }
}
#endif
