//
//  ControlsGallery.swift
//  Flank
//

#if DEBUG
import SwiftUI

/// Add `-reduce-motion` to the launch arguments to see the page as Reduce Motion shows it;
/// the simulator tools can't switch the real setting.
struct ControlsGallery: View {
    var body: some View {
        if ProcessInfo.processInfo.arguments.contains("-reduce-motion") {
            page.environment(\._accessibilityReduceMotion, true)
        } else {
            page
        }
    }

    private var page: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: Space.section) {
                TraysSample()
                ButtonsSample()
                TextTabsSample()
                ChipPickerSample()
                FieldsSample()
                RowsSample()
            }
            .padding(.horizontal, Space.gutter)
            .padding(.vertical, Space.section)
        }
        .scrollDismissesKeyboard(.immediately)
        .background(Color.canvas)
    }
}

private let sampleRegions = [
    "North America", "Europe", "Brazil", "Asia-Pacific", "Korea", "China", "Japan",
    "LA North", "LA South", "Oceania", "MENA", "Game Changers", "Collegiate", "Vietnam",
    "Thailand", "Indonesia", "Philippines"
]

// MARK: - Trays

private struct TraysSample: View {
    @State private var region = "North America"
    @State private var showsShort = false
    @State private var showsTall = false
    @State private var showsSteps = false
    @State private var showsKeyboard = false
    @State private var player: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            SelectButton(title: region, label: "Region") { showsTall = true }
            Button("Short tray") { showsShort = true }.buttonStyle(.pill)
            Button("Two-step tray") { showsSteps = true }.buttonStyle(.pillQuiet)
            HStack {
                Button("Keyboard tray") { showsKeyboard = true }.buttonStyle(.pillSmallQuiet)
                Button("Item tray") { player = "meowwwwwwwwww" }.buttonStyle(.pillSmallQuiet)
            }
        }
        .flankTray(isPresented: $showsShort, title: "Match reminders") { ShortTray() }
        .flankTray(isPresented: $showsTall, title: "Region") {
            RegionOptions(region: $region) { showsTall = false }
        }
        .flankTray(isPresented: $showsSteps, title: "Filters") { FilterSteps(region: $region) }
        .flankTray(isPresented: $showsKeyboard, title: "Find a team") { KeyboardTray() }
        .flankTray(item: $player, title: { "\($0)" }) { name in
            Text(verbatim: "Everything about \(name).").foregroundStyle(Color.inkSoft)
        }
    }
}

private struct ShortTray: View {
    @Environment(\.trayNavigator) private var tray
    @Environment(\.dismiss) private var dismiss
    @State private var isOn = true
    @State private var showsMore = false

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text("We’ll tell you shortly before your favourite teams play.")
                .foregroundStyle(Color.inkSoft)
            Toggle("Remind me", isOn: $isOn)
                .toggleStyle(.flank)
                .fontWeight(.semibold)
            if showsMore {
                Text("Reminders arrive ten minutes before the start. If a match is moved, the reminder moves with it.")
                    .foregroundStyle(Color.inkSoft)
            }
            Button(showsMore ? "Show less" : "Show more") { showsMore.toggle() }
                .buttonStyle(.pillSmallQuiet)
            HStack {
                Button("dismiss()") { dismiss() }.buttonStyle(.pillSmallQuiet)
                Button("Router in 1s") {
                    Task {
                        try? await Task.sleep(for: .seconds(1))
                        MatchRouter.dismissPresentedScreens()
                    }
                }
                .buttonStyle(.pillSmallQuiet)
            }
            Button("Done") { tray?.dismiss() }.buttonStyle(.pill)
        }
    }
}

private struct RegionOptions: View {
    @Binding var region: String
    let onPick: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            ForEach(sampleRegions, id: \.self) { name in
                OptionRow(title: name, isSelected: name == region) {
                    region = name
                    onPick()
                }
            }
        }
    }
}

private struct FilterSteps: View {
    enum Step: TrayStep {
        case region
        var trayTitle: LocalizedStringKey { "Region" }
    }

    @Binding var region: String
    @State private var path: [Step] = []
    @State private var livesOnly = false

    var body: some View {
        TrayStack(path: $path) {
            VStack(alignment: .leading, spacing: 16) {
                HStack {
                    Text("Region").fontWeight(.semibold)
                    Spacer()
                    SelectButton(title: region, label: "Region") { path.append(.region) }
                }
                Toggle("Live only", isOn: $livesOnly)
                    .toggleStyle(.flank)
                    .fontWeight(.semibold)
            }
        } step: { _ in
            RegionOptions(region: $region) { path.removeLast() }
        }
    }
}

private struct KeyboardTray: View {
    @State private var text = ""
    @FocusState private var isFocused: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            SearchField(text: $text, prompt: "Team name", isFocused: $isFocused)
            StandInKeyboardField().frame(height: 44)
            Button("Hide keyboard") {
                UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
            }
            .buttonStyle(.pill)
        }
    }
}

/// Raises a grey block the size of the keyboard. Simulators usually type through the
/// Mac's keyboard and never show their own, which hides how the tray moves with it.
private struct StandInKeyboardField: UIViewRepresentable {
    func makeUIView(context: Context) -> UITextField {
        let field = UITextField()
        field.placeholder = "Stand-in keyboard"
        let keyboard = UIView(frame: CGRect(x: 0, y: 0, width: 0, height: 336))
        keyboard.backgroundColor = .systemGray3
        field.inputView = keyboard
        return field
    }

    func updateUIView(_ field: UITextField, context: Context) {}
}

// MARK: - Buttons

private struct ButtonsSample: View {
    @State private var isFollowing = false
    @State private var isStarred = false
    @State private var isBell = false

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Button(isFollowing ? "Following" : "Follow") { isFollowing.toggle() }
                .buttonStyle(.pill)
            Button("Not available") {}.buttonStyle(.pill).disabled(true)
            HStack {
                Button("Watch") {}.buttonStyle(.pillSmall)
                Button(isFollowing ? "Following" : "Follow") { isFollowing.toggle() }
                    .buttonStyle(.pillSmallQuiet)
                CircleIconButton(
                    systemImage: isStarred ? "star.fill" : "star",
                    label: "Favourite",
                    isOn: isStarred,
                    tint: .brand
                ) { isStarred.toggle() }
                CircleIconButton(
                    systemImage: isBell ? "bell.fill" : "bell",
                    label: "Remind me",
                    isOn: isBell
                ) { isBell.toggle() }
            }
        }
    }
}

// MARK: - Tabs

private struct TextTabsSample: View {
    @State private var tab = 0

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            TextTabs(selection: $tab, items: [
                TabItem("Upcoming", value: 0), TabItem("Results", value: 1), TabItem("Live", value: 2)
            ])
            DirectionalSwitcher(selection: tab, order: [0, 1, 2]) { tab in
                VStack(alignment: .leading, spacing: 14) {
                    ForEach(0..<[3, 5, 1][tab], id: \.self) { index in
                        Text(verbatim: "\(["Upcoming", "Result", "Live"][tab]) match \(index + 1)")
                            .fontWeight(.semibold)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            Text("Whatever comes below").foregroundStyle(Color.inkSoft)
        }
    }
}

private struct ChipPickerSample: View {
    @State private var section = "Overview"
    private let sections = ["Overview", "Maps", "Players", "Economy", "Performance", "History"].map(Section.init)

    private struct Section: Identifiable {
        let id: String
    }

    var body: some View {
        ChipPicker("Section", options: sections, selection: $section) { Text(verbatim: $0.id) }
            .padding(.horizontal, -Space.gutter)
    }
}

// MARK: - Fields and rows

private struct FieldsSample: View {
    @State private var text = ""
    @State private var isOn = false
    @FocusState private var isFocused: Bool

    var body: some View {
        VStack(spacing: 16) {
            SearchField(text: $text, prompt: "Teams, players, events", isFocused: $isFocused)
            Toggle("Match reminders", isOn: $isOn).toggleStyle(.flank).fontWeight(.semibold)
            Toggle("Not available", isOn: .constant(true)).toggleStyle(.flank).disabled(true)
        }
    }
}

private struct RowsSample: View {
    @State private var choice = "a"

    var body: some View {
        VStack(spacing: 0) {
            OptionRow(
                title: "Kaizen Valorant Championship Season 1: Division 1",
                subtitle: "4 matches",
                isSelected: choice == "a",
                action: { choice = "a" }
            ) {
                Circle().fill(Color.sky).frame(width: 40, height: 40)
            }
            OptionRow(title: "Masters", subtitle: "2 matches", isSelected: choice == "b", action: { choice = "b" }) {
                Circle().fill(Color.live).frame(width: 40, height: 40)
            }
            Button {} label: {
                Text("A pressable row")
                    .frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
            }
            .buttonStyle(PressableStyle(.row))
            Button {} label: {
                Text("A pressable card")
                    .font(.headline)
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity, minHeight: 120)
                    .background(Color.sky, in: .rect(cornerRadius: Radius.large, style: .continuous))
            }
            .buttonStyle(PressableStyle(.card))
        }
    }
}
#endif
