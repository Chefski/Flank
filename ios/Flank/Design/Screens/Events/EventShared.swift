//
//  EventShared.swift
//  Flank
//
//  Small pieces the event screens and Search have in common.
//

import SwiftUI

/// VLR.GG tags international and unknown locations "un", which isn't a country to
/// show a flag for.
func isInternationalRegion(_ code: String?) -> Bool {
    guard let code = code?.nilIfBlank?.lowercased() else { return false }
    return code == "un" || code == "int" || code == "world"
}

/// The flag for an event's region code, or nil for international and unknown regions.
func eventRegionFlag(_ code: String?) -> String? {
    isInternationalRegion(code) ? nil : countryFlag(code)
}

/// VLR.GG's dates with a range dash where lists print an em dash, "Dec 5—27".
func eventDates(_ text: String?) -> String? {
    text.nilIfBlank?.replacingOccurrences(of: "—", with: "–")
}

/// The one thing worth calling out about an event in a list: a match is on right now.
struct EventLiveLabel: View {
    var body: some View {
        HStack(spacing: 8) {
            LiveDot()
            Text("Live")
        }
    }
}

/// A quiet word at the end of a `SectionTitle` that does or opens something. The finger
/// gets 44 points without the heading growing to match.
struct SectionAction: View {
    private let title: LocalizedStringKey
    private let action: () -> Void

    init(_ title: LocalizedStringKey, action: @escaping () -> Void) {
        self.title = title
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            Text(title)
                .fontWeight(.semibold)
                .foregroundStyle(Color.inkSoft)
                .padding(.vertical, 13)
        }
        .buttonStyle(PressableStyle())
        .padding(.vertical, -13)
    }
}

/// Pushes the team's page when it has an ID; otherwise just shows the content.
struct EventTeamLink<Content: View>: View {
    let team: V3TeamRef?
    var style = PressableStyle(.row)
    @ViewBuilder let content: () -> Content

    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        if let team, let teamID = team.id {
            NavigationLink {
                TeamProfileView(
                    teamID: teamID,
                    name: team.name,
                    logo: team.image.preferred(for: colorScheme)
                )
            } label: {
                content()
            }
            .buttonStyle(style)
            .accessibilityHint("Opens the team")
        } else {
            content()
        }
    }
}

/// A team as a round mark with its name underneath, for grids and scrolling rows.
struct TeamToken: View {
    let mark: TeamMark
    let name: String

    static let markSize: CGFloat = 60

    init(team: V3TeamRef) {
        mark = TeamMark(team: team, matchID: nil, position: 0, size: Self.markSize)
        name = team.name
    }

    init(name: String, logo: String?) {
        mark = TeamMark(image: V3Image(url: logo, lightURL: nil, darkURL: nil), name: name, size: Self.markSize)
        self.name = name
    }

    var body: some View {
        VStack(spacing: 8) {
            mark
            Text(name)
                .font(.footnote.weight(.semibold))
                .foregroundStyle(Color.ink)
                .multilineTextAlignment(.center)
                // One long word shrinks to fit; on two lines it would break in the middle.
                .lineLimit(name.contains(" ") ? 2 : 1)
                .minimumScaleFactor(0.75)
        }
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .combine)
    }
}
