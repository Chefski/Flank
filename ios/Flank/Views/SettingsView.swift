//
//  SettingsView.swift
//  Flank
//
//  Created by Patryk Radziszewski on 22/04/2024.
//

import SwiftUI

/// Everything someone can set, in a sheet of its own: teams first, as they shape the rest.
struct SettingsView: View {
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScreenScaffold("Settings", glow: .none) {
                VStack(alignment: .leading, spacing: Space.section) {
                    FavoriteTeamsSection()
                    VStack(alignment: .leading, spacing: 0) {
                        SectionTitle("Preferences")
                            .padding(.bottom, 4)
                        MatchReminderSettings()
                        SpoilerSettings()
                        DefaultSettings()
                    }
                    AppLinks()
                }
                .padding(.horizontal, Space.gutter)
                .padding(.top, 8)
            } trailing: {
                CircleIconButton(systemImage: "xmark", label: "Close") { dismiss() }
            }
            // A sheet has no status bar to keep the title off its edge.
            .safeAreaPadding(.top, 14)
        }
        .presentationBackground(Color.canvas)
    }
}

// MARK: - Reminders

/// Local reminders before favourite teams' matches.
private struct MatchReminderSettings: View {
    @AppStorage(MatchReminderScheduler.enabledKey) private var isEnabled = false
    @AppStorage(MatchReminderScheduler.leadTimeKey) private var leadMinutes = MatchReminderLeadTime.default.rawValue
    @State private var isChoosingLeadTime = false
    /// What is under the switch. Set in `withAnimation`, unlike the values it follows, so
    /// that the settings further down move along with it instead of jumping.
    @State private var detail: Detail?
    @Environment(\.openURL) private var openURL
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private enum Detail {
        case leadTime
        case denied
    }

    private var scheduler: MatchReminderScheduler { .shared }

    private var currentDetail: Detail? {
        guard isEnabled else { return nil }
        return scheduler.authorizationStatus == .denied ? .denied : .leadTime
    }

    private var leadTime: MatchReminderLeadTime {
        MatchReminderLeadTime(rawValue: leadMinutes) ?? .default
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Toggle(isOn: enabledBinding) {
                ListRow(
                    title: String(localized: "Match reminders"),
                    subtitle: String(localized: "Before your favourite teams play")
                )
            }
            .toggleStyle(.flank)

            switch detail {
            case .denied:
                deniedNotice
                    .padding(.top, 8)
                    .transition(.makingWay(reduceMotion: reduceMotion))
            case .leadTime:
                SettingRow(title: String(localized: "Remind me"), value: leadTime.title) {
                    isChoosingLeadTime = true
                }
                .transition(.makingWay(reduceMotion: reduceMotion))
            case nil:
                EmptyView()
            }
        }
        .onAppear { detail = currentDetail }
        .onChange(of: currentDetail) { _, currentDetail in
            withAnimation(Motion.unless(reduceMotion, Motion.move)) { detail = currentDetail }
        }
        .flankTray(isPresented: $isChoosingLeadTime, title: "Remind me") {
            Choices(options: MatchReminderLeadTime.allCases, selection: leadTime, title: \.title) { choice in
                leadMinutes = choice.rawValue
                Task { await scheduler.reconcile() }
            }
        }
        .task {
            await scheduler.refreshAuthorizationStatus()
        }
        .onChange(of: scenePhase) { _, phase in
            // Back from the system Settings app with notifications possibly allowed.
            guard phase == .active else { return }
            Task { await scheduler.refreshAuthorizationStatus() }
        }
    }

    private var deniedNotice: some View {
        SurfaceCard {
            Text("Notifications are off for Flank")
                .font(.headline)
                .foregroundStyle(Color.ink)
            Text("Allow them in Settings to get match reminders.")
                .font(.subheadline)
                .foregroundStyle(Color.inkSoft)
                .padding(.top, 2)
            Button("Open Settings") {
                if let url = URL(string: UIApplication.openNotificationSettingsURLString) {
                    openURL(url)
                }
            }
            .buttonStyle(.pillSmall)
            .padding(.top, 10)
        }
    }

    private var enabledBinding: Binding<Bool> {
        Binding {
            isEnabled
        } set: { newValue in
            isEnabled = newValue
            Task {
                if newValue {
                    await scheduler.requestAuthorization()
                }
                await scheduler.reconcile()
            }
        }
    }
}

// MARK: - Spoilers

/// Hides results until they are asked for, in the app and its widgets.
private struct SpoilerSettings: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var spoilers: SpoilerGuard { .shared }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Toggle(isOn: isOn) {
                ListRow(
                    title: String(localized: "Spoiler-free"),
                    subtitle: String(localized: "Hide results until you ask for them")
                )
            }
            .toggleStyle(.flank)

            if spoilers.isOn {
                Notice(
                    "News, rankings, stats and who plays next can still give results away.",
                    systemImage: "info.circle"
                )
                .padding(.bottom, 8)
                .transition(.makingWay(reduceMotion: reduceMotion))
            }
        }
    }

    private var isOn: Binding<Bool> {
        Binding {
            spoilers.isOn
        } set: { newValue in
            // Moves the settings further down along with the note.
            withAnimation(Motion.unless(reduceMotion, Motion.move)) { spoilers.setOn(newValue) }
        }
    }
}

// MARK: - Defaults

/// Where the app starts out.
private struct DefaultSettings: View {
    @AppStorage("defaultTab") private var defaultTab = "Upcoming"
    @AppStorage("defaultRegion") private var defaultRegion = "na"
    @State private var isChoosingTab = false
    @State private var isChoosingRegion = false

    private static let tabs = ["Upcoming", "Results"]

    private static let regionNames = [
        "na": "North America",
        "eu": "Europe",
        "br": "Brazil",
        "ap": "Asia-Pacific",
        "la-s": "LA South",
        "kr": "Korea",
        "cn": "China",
        "gc": "Game Changers",
        "la-n": "LA North",
        "mn": "MENA"
    ]

    /// Region keys ordered by their display name.
    private static let regions = regionNames.keys.sorted {
        regionName($0).localizedCaseInsensitiveCompare(regionName($1)) == .orderedAscending
    }

    private static func regionName(_ key: String) -> String {
        regionNames[key] ?? key
    }

    private static func tabName(_ tab: String) -> String {
        tab == "Results" ? String(localized: "Results") : String(localized: "Upcoming")
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            SettingRow(title: String(localized: "Open Matches on"), value: Self.tabName(defaultTab)) {
                isChoosingTab = true
            }
            SettingRow(
                title: String(localized: "Default region"),
                subtitle: String(localized: "Shown first in Rankings"),
                value: Self.regionName(defaultRegion)
            ) {
                isChoosingRegion = true
            }
        }
        .flankTray(isPresented: $isChoosingTab, title: "Open Matches on") {
            Choices(options: Self.tabs, selection: defaultTab, title: Self.tabName) { defaultTab = $0 }
        }
        .flankTray(isPresented: $isChoosingRegion, title: "Default region") {
            Choices(options: Self.regions, selection: defaultRegion, title: Self.regionName) { defaultRegion = $0 }
        }
    }
}

// MARK: - The app

private struct AppLinks: View {
    private static let email = "patryk@chef.ski"
    private static let reviewURL = URL(string: "https://apps.apple.com/app/id6499212658?action=write-review")!

    @State private var isShowingAbout = false
    @State private var page: WebPage?
    @State private var mailProblem: String?
    @Environment(\.openURL) private var openURL

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            row("About Flank") { isShowingAbout = true }
            row("Rate Flank") { openURL(Self.reviewURL) }
            row("Contact", action: openMail)
            row("Terms of Service") { page = .terms }
            row("Privacy Policy") { page = .privacy }
        }
        .flankTray(isPresented: $isShowingAbout, title: "About") { AboutView() }
        .webPage($page)
        .alert(
            "Couldn’t write an email",
            isPresented: Binding(get: { mailProblem != nil }, set: { if !$0 { mailProblem = nil } }),
            presenting: mailProblem
        ) { _ in
            Button("OK") {}
        } message: { problem in
            Text("\(problem) You can write to \(Self.email).")
        }
    }

    private func row(_ title: LocalizedStringResource, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            ListRow(title: String(localized: title))
        }
        .buttonStyle(PressableStyle(.row))
    }

    private func openMail() {
        let subject = "Contact from Flank app"
        let appVersion = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "Unknown"
        let buildNumber = Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "Unknown"
        let body = "\n\n\n\n------------------\nApp Version: \(appVersion)\nBuild Number: \(buildNumber)"

        let urlString = "mailto:\(Self.email)?subject=\(subject.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? "")&body=\(body.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? "")"

        guard let url = URL(string: urlString) else {
            mailProblem = String(localized: "Could not create the email.")
            return
        }
        guard UIApplication.shared.canOpenURL(url) else {
            mailProblem = String(localized: "No mail app available.")
            return
        }
        UIApplication.shared.open(url, options: [:]) { success in
            if !success {
                mailProblem = String(localized: "Could not open the mail app.")
            }
        }
    }
}

// MARK: - Pieces

/// A setting and what it is set to. Pressing it opens the tray to change it.
private struct SettingRow: View {
    let title: String
    var subtitle: String?
    let value: String
    let action: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        Button(action: action) {
            ListRow(title: title, subtitle: subtitle, trailing: {
                Text(value)
                    .foregroundStyle(Color.inkSoft)
                    .contentTransition(reduceMotion ? .opacity : .numericText())
                    .animation(Motion.unless(reduceMotion, Motion.move), value: value)
            })
        }
        .buttonStyle(PressableStyle(.row))
    }
}

/// A tray's list of options. Picking one closes the tray.
private struct Choices<Option: Hashable>: View {
    let options: [Option]
    let selection: Option
    let title: (Option) -> String
    let onPick: (Option) -> Void

    @Environment(\.trayNavigator) private var tray

    var body: some View {
        VStack(spacing: 0) {
            ForEach(options, id: \.self) { option in
                OptionRow(title: title(option), isSelected: option == selection) {
                    onPick(option)
                    tray?.dismiss()
                }
            }
        }
    }
}

#Preview {
    SettingsView()
}
