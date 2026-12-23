//
//  MatchTint.swift
//  Flank
//

import SwiftUI

/// The two team colours of the match page and the round replay: teal for the first team,
/// orange for the second, whoever is playing. Real team colours can clash or match, and
/// these stay apart with every kind of colour blindness. Both pass 4.5:1 as text on the
/// canvas and under `Color.onInk`.
enum MatchTint {
    static let first = Color(light: 0x00798C, dark: 0x3CC8DA)
    static let second = Color(light: 0xBF4700, dark: 0xFF9A4D)

    static func color(_ position: Int?) -> Color {
        switch position {
        case 0: first
        case 1: second
        default: .inkSoft
        }
    }
}

/// The key to the two tints: a dot next to a team's name.
struct TintDot: View {
    let position: Int?
    var size: CGFloat = 10

    var body: some View {
        Circle()
            .fill(MatchTint.color(position))
            .frame(width: size, height: size)
            .accessibilityHidden(true)
    }
}

/// One number per team around what is being counted, over a bar that shows the split.
struct VersusRow: View {
    let label: String
    let first: Int?
    let second: Int?
    let firstName: String
    let secondName: String

    var body: some View {
        VStack(spacing: 8) {
            HStack(alignment: .firstTextBaseline, spacing: 12) {
                number(first)
                Text(label)
                    .font(.callout)
                    .foregroundStyle(Color.inkSoft)
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity)
                number(second)
            }
            SplitBar(
                left: Double(first ?? 0),
                right: Double(second ?? 0),
                leftTint: MatchTint.first,
                rightTint: MatchTint.second,
                height: 8
            )
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(label))
        .accessibilityValue(Text("\(firstName) \(spoken(first)), \(secondName) \(spoken(second))"))
    }

    private func number(_ value: Int?) -> some View {
        ScoreDigits(value: value)
            .font(.headline)
            .foregroundStyle(Color.ink)
    }

    private func spoken(_ value: Int?) -> String {
        value.map(String.init) ?? String(localized: "unavailable")
    }
}

/// An agent's portrait on a soft circle, or their initial when the app has no picture yet.
struct AgentIcon: View {
    let agent: String?
    var size: CGFloat = 44

    @Environment(\.controlFill) private var fill

    /// Asset name for an agent as vlr.gg writes them, e.g. "KAY/O" -> "kayo", if bundled.
    static func assetName(_ agent: String?) -> String? {
        guard let agent else { return nil }
        let name = agent.lowercased().filter(\.isLetter)
        guard !name.isEmpty, UIImage(named: name) != nil else { return nil }
        return name
    }

    var body: some View {
        Group {
            if let asset = Self.assetName(agent) {
                Image(asset)
                    .resizable()
                    .scaledToFill()
            } else if let initial = agent.nilIfBlank?.first {
                Text(verbatim: String(initial).uppercased())
                    .font(.allo(fixedSize: size * 0.42).weight(.bold))
                    .foregroundStyle(Color.inkSoft)
            } else {
                Image(systemName: "person.fill")
                    .font(.system(size: size * 0.38, weight: .semibold))
                    .foregroundStyle(Color.inkFaint)
            }
        }
        .frame(width: size, height: size)
        .background(fill)
        .clipShape(.circle)
        .accessibilityHidden(true)
    }
}
