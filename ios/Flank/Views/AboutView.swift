//
//  AboutView.swift
//  Flank
//
//  Created by Patryk Radziszewski on 26/04/2024.
//

import SwiftUI

/// Who made the app and where its data comes from. The content of a tray.
struct AboutView: View {
    @State private var page: WebPage?

    var body: some View {
        VStack(spacing: 0) {
            BouncyLogo()
                .padding(.bottom, 16)
            Text("Flank")
                .font(.title.weight(.bold))
                .foregroundStyle(Color.ink)
            Text("Version \(Self.info("CFBundleShortVersionString")) (\(Self.info("CFBundleVersion")))")
                .font(.subheadline)
                .foregroundStyle(Color.inkSoft)
                .padding(.top, 2)
            Text("Made with 🍀 by\nPatryk Radziszewski in 🇮🇪")
                .font(.callout.weight(.medium))
                .foregroundStyle(Color.ink)
                .padding(.vertical, 24)
            Button {
                page = .dataSource
            } label: {
                HStack(spacing: 10) {
                    Image("vlrggLogo")
                        .resizable()
                        .scaledToFit()
                        .padding(3)
                        .frame(width: 28, height: 28)
                        .background(.white, in: .circle)
                        .accessibilityHidden(true)
                    Text("Data provided by VLR.GG")
                }
            }
            .buttonStyle(.pillQuiet)
            .accessibilityHint("Opens VLR.GG")
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .webPage($page)
    }

    private static func info(_ key: String) -> String {
        Bundle.main.infoDictionary?[key] as? String ?? String(localized: "Unknown")
    }
}

/// The app icon. It lands with a small bounce, and wobbles when poked.
private struct BouncyLogo: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var hasLanded = false
    @State private var pokes = 0

    var body: some View {
        Image(decorative: "logo")
            .resizable()
            .scaledToFit()
            .frame(width: 112, height: 112)
            .clipShape(.rect(cornerRadius: 30, style: .continuous))
            .keyframeAnimator(initialValue: 0.0, trigger: pokes) { logo, angle in
                logo.rotationEffect(.degrees(angle))
            } keyframes: { _ in
                CubicKeyframe(-7, duration: 0.09)
                CubicKeyframe(6, duration: 0.12)
                SpringKeyframe(0, duration: 0.6, spring: Spring(duration: 0.5, bounce: 0.6))
            }
            .scaleEffect(hasLanded || reduceMotion ? 1 : 0.7)
            .animation(Motion.unless(reduceMotion, Motion.pop), value: hasLanded)
            .onAppear { hasLanded = true }
            .onTapGesture {
                if !reduceMotion { pokes += 1 }
            }
            .sensoryFeedback(.impact(weight: .light), trigger: pokes)
    }
}
