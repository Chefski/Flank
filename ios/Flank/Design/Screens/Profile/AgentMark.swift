//
//  AgentMark.swift
//  Flank
//

import SwiftUI

/// An agent's face in a soft circle. Agents newer than the app's pictures get their initial.
struct AgentMark: View {
    let agent: String?
    var size: CGFloat = ListRowMetrics.visual

    @Environment(\.controlFill) private var fill

    var body: some View {
        content
            .frame(width: size, height: size)
            .background(fill)
            .clipShape(.circle)
            .accessibilityHidden(true)
    }

    @ViewBuilder
    private var content: some View {
        if let picture = Self.picture(for: agent) {
            Image(uiImage: picture)
                .resizable()
                .scaledToFit()
        } else {
            Text(verbatim: agent.nilIfBlank?.prefix(1).uppercased() ?? "?")
                .font(.allo(fixedSize: size * 0.42).weight(.bold))
                .foregroundStyle(Color.inkSoft)
        }
    }

    /// "KAY/O" and "kayo" both name the same picture.
    private static func picture(for agent: String?) -> UIImage? {
        guard let agent = agent.nilIfBlank else { return nil }
        return UIImage(named: agent.lowercased().filter(\.isLetter))
    }

    /// The API sends agents in lowercase.
    static func displayName(_ agent: String) -> String {
        agent.lowercased().filter(\.isLetter) == "kayo" ? "KAY/O" : agent.capitalized
    }
}
