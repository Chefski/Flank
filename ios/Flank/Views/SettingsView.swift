//
//  SettingsView.swift
//  Flank
//
//  Created by Patryk Radziszewski on 22/04/2024.
//

import SwiftUI
import BetterSafariView

struct SettingsView: View {
    @Environment(\.dismiss) private var dismiss

    @State private var showTermsOfService = false
    @State private var showPrivacyPolicy = false
    @State private var showAboutView = false
    
    @State private var showAlert = false
    @State private var alertMessage = ""
    
    @AppStorage("defaultTab") private var defaultTab = "Upcoming"
    @AppStorage("defaultRegion") private var defaultRegion = "na"
    
    private let regionNames = [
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
    private var sortedRegionKeys: [String] {
        regionNames.keys.sorted {
            (regionNames[$0] ?? $0).localizedCaseInsensitiveCompare(regionNames[$1] ?? $1) == .orderedAscending
        }
    }
    
    var body: some View {
        NavigationStack {
            List {
                FavoriteTeamsSection()

                MatchRemindersSection()

                Section(header: Text("Info")) {
                    Button(action: {
                        showAboutView = true
                    }) {
                        Label("About", systemImage: "info.circle")
                    }
                    .sheet(isPresented: $showAboutView, content: { AboutView() })
                    Button(action: {
                        showTermsOfService = true
                    }) {
                        Label("Terms of Service", systemImage: "doc.text")
                    }
                    .safariView(isPresented: $showTermsOfService) {
                        SafariView(
                            url: URL(string: "https://chef.ski/flank-terms-conditions")!,
                            configuration: SafariView.Configuration(
                                entersReaderIfAvailable: false,
                                barCollapsingEnabled: true
                            )
                        )
                        .preferredBarAccentColor(.clear)
                        .preferredControlAccentColor(.accentColor)
                        .dismissButtonStyle(.done)
                    }
                    Button(action: {
                        showPrivacyPolicy = true
                    }) {
                        Label("Privacy Policy", systemImage: "shield")
                    }
                    .safariView(isPresented: $showPrivacyPolicy) {
                        SafariView(
                            url: URL(string: "https://chef.ski/flank-privacy-policy")!,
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
                
                Section {
                    Picker("Default Tab", selection: $defaultTab) {
                        Text("Upcoming").tag("Upcoming")
                        Text("Results").tag("Results")
                    }
                    .pickerStyle(.menu)
                    .onChange(of: defaultTab) { _, value in
                        Analytics.track(
                            .preferenceChanged(preference: "default_tab", value: value.lowercased())
                        )
                    }
                    
                    Picker("Default Region", selection: $defaultRegion) {
                        ForEach(sortedRegionKeys, id: \.self) { key in
                            Text(regionNames[key] ?? key).tag(key)
                        }
                    }
                    .pickerStyle(.menu)
                    .onChange(of: defaultRegion) { _, value in
                        Analytics.track(
                            .preferenceChanged(preference: "default_region", value: value)
                        )
                    }
                } header: {
                    Text("Preferences")
                } footer: {
                    Text("Default Tab picks the list the Matches tab opens on. Default Region picks the first region shown in Rankings.")
                }
                
                Button(action: {
                    openMail()
                }) {
                    Label("Contact", systemImage: "envelope.fill")
                }
            }
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") {
                        dismiss()
                    }
                    .frame(minWidth: 44, minHeight: 44)
                }
            }
            .alert(isPresented: $showAlert) {
                Alert(title: Text("Error"), message: Text(alertMessage), dismissButton: .default(Text("OK")))
            }
        }
    }
    
    private func openMail() {
        let email = "patryk@chef.ski"
        let subject = "Contact from Flank app"
        let appVersion = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "Unknown"
        let buildNumber = Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "Unknown"
        let body = "\n\n\n\n------------------\nApp Version: \(appVersion)\nBuild Number: \(buildNumber)"
        
        let urlString = "mailto:\(email)?subject=\(subject.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? "")&body=\(body.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? "")"
        
        guard let url = URL(string: urlString) else {
            alertMessage = "Could not create email URL"
            showAlert = true
            return
        }
        
        if UIApplication.shared.canOpenURL(url) {
            UIApplication.shared.open(url, options: [:]) { success in
                if !success {
                    alertMessage = "Could not open mail app"
                    showAlert = true
                }
            }
        } else {
            alertMessage = "No mail app available"
            showAlert = true
        }
    }
}

/// Settings section for local reminders before favourite teams' matches.
private struct MatchRemindersSection: View {
    @AppStorage(MatchReminderScheduler.enabledKey) private var isEnabled = false
    @AppStorage(MatchReminderScheduler.leadTimeKey) private var leadMinutes = MatchReminderLeadTime.default.rawValue
    @Environment(\.openURL) private var openURL
    @Environment(\.scenePhase) private var scenePhase

    private var scheduler: MatchReminderScheduler { .shared }
    private var favorites: FavoriteTeamsStore { .shared }

    private var isDenied: Bool {
        isEnabled && scheduler.authorizationStatus == .denied
    }

    var body: some View {
        Section {
            Toggle(isOn: enabledBinding) {
                Label("Match reminders", systemImage: "bell.badge")
            }
            // The app's primary tint is white in dark mode, which hides the switch's white knob.
            .tint(.green)

            if isEnabled {
                Picker("Remind me", selection: $leadMinutes) {
                    ForEach(MatchReminderLeadTime.allCases) { leadTime in
                        Text(leadTime.title).tag(leadTime.rawValue)
                    }
                }
                .pickerStyle(.menu)
                .disabled(isDenied)
                .onChange(of: leadMinutes) { _, value in
                    Analytics.track(.preferenceChanged(preference: "match_reminder_lead_minutes", value: String(value)))
                    reconcile()
                }
            }

            if isDenied {
                VStack(alignment: .leading, spacing: 8) {
                    Label("Notifications are off for Flank", systemImage: "bell.slash")
                        .font(.subheadline.weight(.semibold))
                    Text("Allow notifications in Settings to get match reminders.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    Button("Open Settings") {
                        if let url = URL(string: UIApplication.openNotificationSettingsURLString) {
                            openURL(url)
                        }
                    }
                    .buttonStyle(.bordered)
                }
                .padding(.vertical, 4)
            }
        } header: {
            Text("Notifications")
        } footer: {
            Text(footer)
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

    private var footer: String {
        if favorites.teams.isEmpty {
            return "Get a notification before your favourite teams play. Follow a team with the star on its page first."
        }
        return "Get a notification before your favourite teams play."
    }

    private var enabledBinding: Binding<Bool> {
        Binding {
            isEnabled
        } set: { newValue in
            isEnabled = newValue
            Analytics.track(.preferenceChanged(preference: "match_reminders", value: newValue ? "on" : "off"))
            Task {
                if newValue {
                    await scheduler.requestAuthorization()
                }
                await scheduler.reconcile()
            }
        }
    }

    private func reconcile() {
        Task { await scheduler.reconcile() }
    }
}

#Preview {
    SettingsView()
}
