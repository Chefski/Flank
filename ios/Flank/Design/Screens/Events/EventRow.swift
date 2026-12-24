//
//  EventRow.swift
//  Flank
//

import SwiftUI

/// An event in a list: its name, when it runs, and either that it is live or what there
/// is to win. Opens the event page, which has the full name and the rest.
struct EventRow: View {
    let event: V3EventSummary
    var isLive = false

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        NavigationLink {
            EventDetailView(eventID: event.id, name: event.name, logo: event.image.preferred(for: colorScheme))
        } label: {
            ListRowLayout {
                RoundThumb(.event, image: event.image)
            } text: {
                // A third line for the few names that need it: they end in what tells
                // them apart ("… Convergence EMEA - Türkiye").
                Text(EventNameFormatter.cardName(event.name))
                    .font(ListRowMetrics.titleFont)
                    .foregroundStyle(Color.ink)
                    .lineLimit(dynamicTypeSize.isAccessibilitySize ? nil : 3)
                if let subtitle {
                    Text(subtitle)
                        .font(ListRowMetrics.subtitleFont)
                        .foregroundStyle(Color.inkSoft)
                }
            } trailing: {
                if isLive {
                    EventLiveLabel()
                } else if let prize = event.prize.displayText {
                    Text(prize)
                }
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(accessibilityLabel)
        }
        .buttonStyle(PressableStyle(.row))
        .marksOpenPage(.event(event.id))
        .accessibilityHint("Opens the event")
    }

    /// The flag costs no room and says which scene a small tournament belongs to.
    private var subtitle: String? {
        [eventDates(event.dateText), eventRegionFlag(event.regionCode)]
            .compactMap { $0 }
            .joined(separator: "  ")
            .nilIfBlank
    }

    private var accessibilityLabel: String {
        var parts = [event.name]
        if isLive {
            parts.append(String(localized: "Live"))
        } else if event.status == .ongoing {
            parts.append(String(localized: "Ongoing"))
        }
        if let dates = event.dateText.nilIfBlank { parts.append(dates) }
        if let prize = event.prize.displayText {
            parts.append(String(localized: "Prize pool \(prize)"))
        }
        if let region = event.regionCode.nilIfBlank {
            parts.append(
                isInternationalRegion(region)
                    ? String(localized: "International")
                    : Locale.current.localizedString(forRegionCode: region) ?? region.uppercased()
            )
        }
        return parts.joined(separator: ", ")
    }
}
