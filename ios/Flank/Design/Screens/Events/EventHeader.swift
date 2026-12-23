//
//  EventHeader.swift
//  Flank
//

import SwiftUI

/// The top of an event's page: logo, name, when and where, and what is at stake.
struct EventHeader: View {
    let detail: V3EventDetail?
    let isLoading: Bool
    let fallbackName: String
    let fallbackLogo: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 20) {
            RoundThumb(.event, image: detail?.image ?? .emptyValue, fallbackURL: fallbackLogo, size: 72)

            VStack(alignment: .leading, spacing: 6) {
                Text(detail?.name ?? fallbackName)
                    .font(.title.weight(.bold))
                    .foregroundStyle(Color.ink)
                    .accessibilityAddTraits(.isHeader)
                    .detailHeading()
                if let line = whenAndWhere {
                    Text(line)
                        .font(.callout)
                        .foregroundStyle(Color.inkSoft)
                }
            }
            .fixedSize(horizontal: false, vertical: true)

            if let detail {
                if let prize = detail.prize.displayText, !detail.teams.isEmpty {
                    StatGrid {
                        StatTile(value: EventPrizePool.short(prize), label: "Prize pool")
                        StatTile(value: String(detail.teams.count), label: teamsLabel(detail))
                    }
                }
            } else if isLoading {
                SkeletonTiles(count: 2)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, Space.gutter)
        .padding(.top, 8)
        .padding(.bottom, 8)
    }

    /// VLR.GG lists the teams of one stage, which is not everybody once some are out.
    private func teamsLabel(_ detail: V3EventDetail) -> LocalizedStringKey {
        guard detail.stages.count > 1, let stage = detail.activeStage?.name.nilIfBlank else { return "Teams" }
        return "Teams in \(stage)"
    }

    private var whenAndWhere: String? {
        guard let detail else { return nil }
        var parts = [detail.dateText.nilIfBlank]
        if let location = detail.location.nilIfBlank {
            parts.append([location, eventRegionFlag(detail.regionCode)].compactMap { $0 }.joined(separator: " "))
        }
        // One lone tile would shout; a single fact fits in the sentence.
        switch (detail.prize.displayText, detail.teams.count) {
        case (let prize?, 0): parts.append(EventPrizePool.short(prize))
        case (nil, 1...): parts.append(String(localized: "\(detail.teams.count) teams"))
        default: break
        }
        return parts.compactMap { $0 }.joined(separator: " · ").nilIfBlank
    }
}

/// Prize pools in other currencies come with a conversion, "300,000 TRY ~ $5,920".
enum EventPrizePool {
    /// The dollars, which every event has in common and the events list shows too.
    static func short(_ text: String) -> String {
        text.split(separator: "~").last.flatMap { String($0).nilIfBlank } ?? text
    }

    static func hasConversion(_ text: String) -> Bool { text.contains("~") }
}
