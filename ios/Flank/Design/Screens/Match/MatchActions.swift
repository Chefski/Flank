//
//  MatchActions.swift
//  Flank
//

import EventKit
import SwiftUI

/// The one or two things worth doing about a match now, right under its card: watch it,
/// follow it on the Lock Screen, or put it in the calendar.
struct MatchActions: View {
    let detail: V3MatchDetail
    /// Whether `detail` is a saved copy, which is no start for following a score.
    let isStale: Bool

    @State private var isWatching = false
    @State private var isShowingCalendarAlert = false
    @State private var calendarMessage = ""
    @State private var isAddingToCalendar = false
    @State private var followProblem: FollowProblem?
    @State private var isStartingToFollow = false
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    static func isEmpty(for detail: V3MatchDetail, isStale: Bool) -> Bool {
        calendarDate(for: detail, isStale: isStale) == nil && detail.streams.isEmpty && detail.vods.isEmpty
            && !canFollow(detail, isStale: isStale)
            && !MatchActivityController.shared.followedMatches.contains(detail.id)
    }

    private static func canFollow(_ detail: V3MatchDetail, isStale: Bool) -> Bool {
        !isStale && MatchActivityPlanner.canFollow(detail, now: .now)
    }

    /// Only worth adding before the match starts.
    private static func calendarDate(for detail: V3MatchDetail, isStale: Bool) -> Date? {
        // Following takes its place in the last hour, when a calendar has little to add.
        guard detail.status != .live, detail.status != .completed, !canFollow(detail, isStale: isStale),
              let startsAt = detail.startsAt, startsAt > .now else { return nil }
        return startsAt
    }

    var body: some View {
        let calendarDate = Self.calendarDate(for: detail, isStale: isStale)
        let layout = dynamicTypeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(spacing: 10))
            : AnyLayout(HStackLayout(spacing: 10))
        layout {
            if let calendarDate {
                Button("Add to calendar") {
                    // A second tap before the alert would add the match twice.
                    guard !isAddingToCalendar else { return }
                    isAddingToCalendar = true
                    Task {
                        calendarMessage = await MatchCalendar.add(detail, startsAt: calendarDate)
                        isAddingToCalendar = false
                        isShowingCalendarAlert = true
                    }
                }
                .buttonStyle(.pill)
                .accessibilityHint("Adds this match using its exact scheduled time")
            }
            if !detail.streams.isEmpty || !detail.vods.isEmpty {
                watchButton(isMain: detail.status == .live)
            }
            if isFollowing || Self.canFollow(detail, isStale: isStale) { followButton }
        }
        .alert(
            "Couldn’t follow the match",
            isPresented: Binding(get: { followProblem != nil }, set: { if !$0 { followProblem = nil } }),
            presenting: followProblem
        ) { problem in
            if problem == .notAllowed {
                Button("Open Settings") {
                    if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                }
                Button("Cancel", role: .cancel) {}
            } else {
                Button("OK", role: .cancel) {}
            }
        } message: { problem in
            switch problem {
            case .notAllowed: Text("Allow Live Activities for Flank in Settings to see the score on your Lock Screen.")
            case .failed(let reason): Text(reason)
            }
        }
        .flankTray(isPresented: $isWatching, title: "Watch") {
            let isHidden = SpoilerGuard.shared.hidesResult(matchID: detail.id, status: detail.status)
            WatchTray(
                streams: detail.streams,
                vods: isHidden ? SpoilerFreeVods.safe(in: detail) : detail.vods,
                mayHideVods: isHidden && !detail.vods.isEmpty && SpoilerFreeVods.mayHideSome(format: detail.format)
            )
        }
        .alert("Calendar", isPresented: $isShowingCalendarAlert) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(calendarMessage)
        }
    }

    private enum FollowProblem: Equatable {
        case notAllowed
        case failed(String)
    }

    private var isFollowing: Bool {
        MatchActivityController.shared.followedMatches.contains(detail.id)
    }

    private var followButton: some View {
        let controller = MatchActivityController.shared
        return Button(isFollowing ? "Following" : "Follow live") {
            if isFollowing {
                Task { await controller.unfollow(matchID: detail.id) }
            } else if !controller.isAllowed {
                followProblem = .notAllowed
            } else {
                isStartingToFollow = true
                Task {
                    do {
                        try await controller.follow(detail)
                    } catch {
                        followProblem = .failed(error.localizedDescription)
                    }
                    isStartingToFollow = false
                }
            }
        }
        .buttonStyle(.pillQuiet)
        .disabled(isStartingToFollow)
        .sensoryFeedback(.selection, trigger: isFollowing)
        .accessibilityHint(isFollowing ? "Takes the score off your Lock Screen" : "Puts the score on your Lock Screen")
    }

    @ViewBuilder
    private func watchButton(isMain: Bool) -> some View {
        let button = Button(detail.status == .completed && !detail.vods.isEmpty ? "Watch VODs" : "Watch") {
            isWatching = true
        }
        .accessibilityHint("Lists streams and videos of the match")
        if isMain {
            button.buttonStyle(.pill)
        } else {
            button.buttonStyle(.pillQuiet)
        }
    }
}

// MARK: - Watch

private enum StreamProvider: String, CaseIterable, Identifiable {
    case twitch
    case youtube
    case other

    var id: Self { self }

    var title: LocalizedStringKey {
        switch self {
        case .twitch: "Twitch"
        case .youtube: "YouTube"
        case .other: "Other streams"
        }
    }

    var assetName: String? {
        switch self {
        case .twitch: "twitchLogo"
        case .youtube: "youtubeLogo"
        case .other: nil
        }
    }

    func contains(_ platform: String?) -> Bool {
        let platform = platform?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() ?? ""
        switch self {
        case .twitch:
            return platform.contains("twitch")
        case .youtube:
            return platform.contains("youtube") || platform == "yt"
        case .other:
            return !StreamProvider.twitch.contains(platform)
                && !StreamProvider.youtube.contains(platform)
        }
    }
}

/// Videos and streams. A big event has dozens of streams, so past a handful they sit
/// behind one row per site.
private struct WatchTray: View {
    private struct Provider: TrayStep {
        let provider: StreamProvider
        var trayTitle: LocalizedStringKey { provider.title }
    }

    let streams: [V3Stream]
    let vods: [V3Vod]
    /// Videos of later maps are left out, as they would say how long the series went.
    let mayHideVods: Bool

    @State private var path: [Provider] = []
    @Environment(\.trayNavigator) private var navigator

    private var groups: [(provider: StreamProvider, streams: [V3Stream])] {
        StreamProvider.allCases.compactMap { provider in
            let matching = streams.filter { provider.contains($0.platform) }
            return matching.isEmpty ? nil : (provider, matching)
        }
    }

    var body: some View {
        TrayStack(path: $path) {
            VStack(alignment: .leading, spacing: 0) {
                if !vods.isEmpty {
                    if !streams.isEmpty { heading("Videos") }
                    ForEach(Array(vods.enumerated()), id: \.offset) { _, vod in
                        link(to: vod.url, title: vod.name, subtitle: subtitle(vod), platform: vod.platform)
                    }
                }
                if mayHideVods {
                    Notice("Later maps are listed once you show the result.", systemImage: "eye.slash")
                        .padding(.vertical, 10)
                }
                if !streams.isEmpty, !vods.isEmpty || mayHideVods {
                    heading("Streams").padding(.top, 12)
                }
                if streams.count <= 6 || groups.count == 1 {
                    ForEach(Array(groups.flatMap(\.streams).enumerated()), id: \.offset) { _, stream in
                        row(stream)
                    }
                } else {
                    ForEach(groups, id: \.provider) { group in
                        Button {
                            path.append(Provider(provider: group.provider))
                        } label: {
                            ListRowLayout {
                                ProviderIcon(provider: group.provider)
                            } text: {
                                Text(group.provider.title)
                                    .font(ListRowMetrics.titleFont)
                                    .foregroundStyle(Color.ink)
                            } trailing: {
                                Text(group.streams.count, format: .number)
                                    .foregroundStyle(Color.inkSoft)
                            }
                        }
                        .buttonStyle(PressableStyle(.row))
                        .accessibilityValue("\(group.streams.count) streams")
                    }
                }
            }
        } step: { step in
            VStack(spacing: 0) {
                ForEach(Array(streams.filter { step.provider.contains($0.platform) }.enumerated()), id: \.offset) { _, stream in
                    row(stream)
                }
            }
        }
    }

    private func heading(_ title: LocalizedStringKey) -> some View {
        Text(title)
            .font(.subheadline.weight(.medium))
            .foregroundStyle(Color.inkSoft)
            .padding(.vertical, 4)
            .accessibilityAddTraits(.isHeader)
    }

    private func row(_ stream: V3Stream) -> some View {
        link(to: stream.url, title: stream.name, subtitle: subtitle(stream), platform: stream.platform)
    }

    @ViewBuilder
    private func link(to url: String, title: String, subtitle: String?, platform: String?) -> some View {
        if let destination = VLRAPI.pageURL(from: url) {
            Link(destination: destination) {
                ListRow(title: title, subtitle: subtitle) {
                    ProviderIcon(provider: StreamProvider.allCases.first { $0.contains(platform) } ?? .other)
                }
            }
            .buttonStyle(PressableStyle(.row))
            .accessibilityHint("Opens outside Flank")
        }
    }

    private func subtitle(_ vod: V3Vod) -> String? {
        [vod.platform?.capitalized, vod.mapNumber.map { String(localized: "Map \($0)") }]
            .compactMap { $0 }
            .joined(separator: " · ")
            .nilIfBlank?
            .replacingOccurrences(of: "Youtube", with: "YouTube")
    }

    /// The site is only spelled out when its logo isn't there to say it.
    private func subtitle(_ stream: V3Stream) -> String? {
        let platform = stream.platform.nilIfBlank.flatMap { platform in
            StreamProvider.other.contains(platform) && platform.lowercased() != "other" ? platform.capitalized : nil
        }
        return [country(stream.countryCode), platform].compactMap { $0 }.joined(separator: " · ").nilIfBlank
    }

    /// The language is what people pick a stream by; the country is the closest we have.
    private func country(_ code: String?) -> String? {
        guard let code = code.nilIfBlank, code.lowercased() != "un" else { return nil }
        let name = Locale.current.localizedString(forRegionCode: code) ?? code.uppercased()
        return [countryFlag(code), name].compactMap { $0 }.joined(separator: " ")
    }
}

private struct ProviderIcon: View {
    let provider: StreamProvider

    var body: some View {
        Group {
            if let assetName = provider.assetName {
                Image(assetName)
                    .resizable()
                    .scaledToFit()
                    .frame(width: 24, height: 24)
            } else {
                Image(systemName: "play.fill")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(Color.inkSoft)
            }
        }
        .frame(width: 44, height: 44)
        .background(Color.raisedSurface, in: .circle)
        .accessibilityHidden(true)
    }
}

// MARK: - Calendar

private enum MatchCalendar {
    /// Saves the match and returns what to tell the user about it.
    static func add(_ detail: V3MatchDetail, startsAt: Date) async -> String {
        switch EKEventStore.authorizationStatus(for: .event) {
        case .fullAccess, .writeOnly:
            break
        case .notDetermined:
            do {
                // Asks on a throwaway store; access is per app, so the store below can save.
                guard try await EKEventStore().requestWriteOnlyAccessToEvents() else {
                    return String(localized: "Flank can’t add to your calendar without access. You can allow it in Settings.")
                }
            } catch {
                return error.localizedDescription
            }
        case .restricted, .denied:
            return String(localized: "Flank can’t add to your calendar without access. You can allow it in Settings.")
        @unknown default:
            return String(localized: "Your calendar isn’t available.")
        }

        let eventStore = EKEventStore()
        let event = EKEvent(eventStore: eventStore)
        let teamNames = detail.teams.map(\.name)
        event.title = teamNames.count == 2
            ? "\(teamNames[0]) vs \(teamNames[1])"
            : detail.event.name
        event.startDate = startsAt
        event.endDate = startsAt.addingTimeInterval(2 * 60 * 60)
        event.calendar = eventStore.defaultCalendarForNewEvents
        event.url = VLRAPI.pageURL(from: detail.url)

        do {
            try eventStore.save(event, span: .thisEvent)
            return String(localized: "The match is in your calendar.")
        } catch {
            return String(localized: "Couldn’t save the match: \(error.localizedDescription)")
        }
    }
}
