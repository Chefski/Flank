//
//  NavigationGallery.swift
//  Flank
//
//  The real tab container, dock and scaffolds, filled with made-up rows.
//

#if DEBUG
import SwiftUI

struct NavigationGallery: View {
    @State private var selection: FlankTab = .matches
    @State private var triggers: [FlankTab: Int] = [:]

    var body: some View {
        DockTabView(
            selection: Binding {
                selection
            } set: { tab in
                if tab == selection {
                    triggers[tab, default: 0] += 1
                }
                selection = tab
            },
            scrollToTopTriggers: triggers
        ) { tab in
            NavigationStack {
                switch tab {
                case .matches: PinnedPage()
                case .search: SearchPage()
                default: PlainPage(tab: tab)
                }
            }
        }
    }
}

/// Title, buttons, pinned tabs and pull to refresh.
private struct PinnedPage: View {
    @State private var section = "Upcoming"

    var body: some View {
        ScreenScaffold("Matches", resetID: section) {
            GalleryRows(prefix: section, count: 40)
        } trailing: {
            StandInButton(systemImage: "star")
            StandInButton(systemImage: "gearshape")
        } pinned: {
            HStack(spacing: 18) {
                ForEach(["Upcoming", "Results"], id: \.self) { name in
                    Button(name) { section = name }
                        .buttonStyle(.plain)
                        .font(.title3.bold())
                        .foregroundStyle(section == name ? Color.ink : .inkSoft)
                        .frame(minHeight: 44)
                }
            }
        }
        .refreshable { try? await Task.sleep(for: .seconds(1.5)) }
    }
}

/// Only a title and rows. News has a title long enough to wrap.
private struct PlainPage: View {
    let tab: FlankTab

    var body: some View {
        ScreenScaffold(tab == .news ? "Kaizen Valorant Championship Season 1: Division 1" : tab.title) {
            GalleryRows(prefix: "Row", count: 24)
        }
    }
}

/// The dock leaves while the keyboard is up.
private struct SearchPage: View {
    @State private var text = ""

    var body: some View {
        ScreenScaffold("Search") {
            GalleryRows(prefix: "Result", count: 24)
        } pinned: {
            TextField("Teams, players, events", text: $text)
                .padding(.horizontal, 18)
                .frame(minHeight: 48)
                .background(Color.surface, in: .capsule)
                .padding(.bottom, 8)
        }
        .scrollDismissesKeyboard(.interactively)
    }
}

private struct GalleryRows: View {
    let prefix: String
    let count: Int

    var body: some View {
        ForEach(1...count, id: \.self) { index in
            NavigationLink {
                DetailPage(name: "\(prefix) \(index)", depth: 1)
            } label: {
                HStack(spacing: 14) {
                    Circle()
                        .fill(Color.surface)
                        .frame(width: 44, height: 44)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(verbatim: "\(prefix) \(index)")
                            .font(.headline)
                            .foregroundStyle(Color.ink)
                        Text(verbatim: index == count ? "The last one" : "Some quiet support")
                            .font(.subheadline)
                            .foregroundStyle(Color.inkSoft)
                    }
                    Spacer()
                }
                .padding(.horizontal, Space.gutter)
                .padding(.vertical, Space.row)
                .contentShape(.rect)
            }
            .buttonStyle(.plain)
        }
    }
}

private struct DetailPage: View {
    let name: String
    let depth: Int

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Space.section) {
                VStack(alignment: .leading, spacing: 6) {
                    Text(verbatim: name)
                        .font(.title.bold())
                        .foregroundStyle(Color.ink)
                        .detailHeading()
                    Text(verbatim: "Kaizen Valorant Championship Season 1: Division 1")
                        .foregroundStyle(Color.inkSoft)
                }
                RoundedRectangle(cornerRadius: Radius.large, style: .continuous)
                    .fill(Color.sky)
                    .frame(height: 200)
                NavigationLink("Go deeper") {
                    DetailPage(name: "\(name), level \(depth + 1)", depth: depth + 1)
                }
                .font(.headline)
                .foregroundStyle(Color.ink)
                ForEach(1...20, id: \.self) { line in
                    Text(verbatim: "Line \(line)")
                        .foregroundStyle(Color.ink)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, Space.gutter)
        }
        .detailScreen(title: name)
    }
}

/// Holds the place of `CircleIconButton` so this gallery stands alone.
private struct StandInButton: View {
    let systemImage: String

    var body: some View {
        Button {} label: {
            Image(systemName: systemImage)
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(Color.ink)
                .frame(width: 44, height: 44)
                .background(Color.surface, in: .circle)
        }
        .buttonStyle(.plain)
    }
}
#endif
