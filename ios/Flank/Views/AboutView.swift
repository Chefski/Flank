//
//  AboutView.swift
//  Flank
//
//  Created by Patryk Radziszewski on 26/04/2024.
//

import SwiftUI
import LookingGlassUI
import BetterSafariView

struct AboutView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var vlrggSite = false

    var body: some View {
        NavigationStack {
            GeometryReader { geometry in
                ScrollView {
                    // Fills the sheet, and scrolls once larger text no longer fits.
                    content
                        .padding()
                        .frame(maxWidth: .infinity, minHeight: geometry.size.height)
                }
                .scrollBounceBehavior(.basedOnSize)
            }
            .safariView(isPresented: $vlrggSite) {
                SafariView(
                    url: URL(string: "https://www.vlr.gg/")!,
                    configuration: SafariView.Configuration(
                        entersReaderIfAvailable: false,
                        barCollapsingEnabled: true
                    )
                )
                .preferredBarAccentColor(.clear)
                .preferredControlAccentColor(.accentColor)
                .dismissButtonStyle(.done)
            }
            .navigationTitle("About")
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(role: .close) {
                        dismiss()
                    }
                }
            }
            .motionManager(updateInterval: 0.1, disabled: reduceMotion)
        }
    }

    private var content: some View {
        VStack {
            Image(decorative: "logo")
                .resizable()
                .scaledToFit()
                .frame(width: 200, height: 200)
                .clipShape(RoundedRectangle(cornerRadius: 31))
                .overlay(
                    RoundedRectangle(cornerRadius: 31)
                        .inset(by: 0.5)
                        .stroke(.white, lineWidth: 1)
                        .opacity(0.15)
                )
                .shimmer(isOn: !reduceMotion, color: .white.opacity(0.4))
            Text("Flank")
                .font(.largeTitle.bold())
            Text("V\(Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "Unknown") (\(Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "Unknown"))")
                .font(.footnote.weight(.semibold))
                .opacity(0.70)
            Spacer()
                .frame(height: 40)
            Text("Made with 🍀 by \nPatryk Radziszewski in 🇮🇪")
                .multilineTextAlignment(.center)
                .font(.subheadline)
            Spacer()
            Text("Data provided by")
                .fontWeight(.semibold)
                .opacity(0.75)
            Button {
                vlrggSite = true
            } label: {
                Image("vlrggLogo")
                    .resizable()
                    .scaledToFit()
                    .frame(width: 70, height: 70)
            }
            .accessibilityLabel("VLR.GG")
            .accessibilityHint("Opens VLR.GG")
        }
    }
}

#Preview {
    AboutView()
}
