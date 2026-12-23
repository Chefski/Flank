//
//  WebPage.swift
//  Flank
//

import BetterSafariView
import SwiftUI

/// The web pages the app itself links to, opened in an in-app Safari.
enum WebPage: String, Identifiable {
    case terms = "https://chef.ski/flank-terms-conditions"
    case privacy = "https://chef.ski/flank-privacy-policy"
    case dataSource = "https://www.vlr.gg/"

    var id: Self { self }
}

extension View {
    func webPage(_ page: Binding<WebPage?>) -> some View {
        safariView(item: page) { page in
            SafariView(
                url: URL(string: page.rawValue)!,
                configuration: SafariView.Configuration(
                    entersReaderIfAvailable: false,
                    barCollapsingEnabled: true
                )
            )
            .preferredBarAccentColor(.clear)
            .preferredControlAccentColor(.accentColor)
            .dismissButtonStyle(.done)
        }
    }
}
