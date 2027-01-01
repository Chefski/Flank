//
//  HomeDays.swift
//  Flank
//

import SwiftUI

/// The matches to come, put together from the two lists the API has of them.
enum MatchSchedule {
    /// The short list has exact start times but stops after a few days, in the middle of
    /// one. The long one goes on for weeks and only has the times VLR.GG prints.
    ///
    /// - Parameters:
    ///   - soon: The short list. What it says about a match wins.
    ///   - later: The long list, as far as it has been loaded.
    static func merging(
        soon: [V3Match],
        later: [V3Match],
        now: Date = .now,
        calendar: Calendar = .current
    ) -> [V3Match] {
        let known = Set(soon.map(\.id))
        let today = calendar.startOfDay(for: now)
        let others = later.filter { match in
            guard !known.contains(match.id), match.status == .scheduled || match.status == .unknown else { return false }
            // Pages loaded earlier, or saved days ago, still have matches that have begun.
            return match.scheduledAt.map { $0 >= (match.hasStartTime ? now : today) } ?? true
        }
        guard !others.isEmpty else { return soon }
        return (soon + others)
            .enumerated()
            .map { index, match in (match: match, place: Place(match, index: index, calendar: calendar)) }
            .sorted { $0.place < $1.place }
            .map(\.match)
    }

    /// By day, then by time. Matches without a time end their day, and those without a date
    /// the list.
    private struct Place: Comparable {
        let day: Date
        let time: Date
        let index: Int

        init(_ match: V3Match, index: Int, calendar: Calendar) {
            let date = match.scheduledAt
            day = date.map { calendar.startOfDay(for: $0) } ?? .distantFuture
            time = match.hasStartTime ? date ?? .distantFuture : .distantFuture
            self.index = index
        }

        static func < (one: Place, two: Place) -> Bool {
            (one.day, one.time, one.index) < (two.day, two.time, two.index)
        }
    }
}

/// What the Matches tab shows below its card: one of the two lists, whole or for one day.
struct HomePage: Hashable {
    let list: HomeMatchList
    /// Midnight at the start of the day. Nil is every day.
    var day: Date?
}

/// A chip of the day picker.
struct HomeDay: Identifiable, Equatable {
    /// Midnight at the start of the day. Nil is every day.
    let id: Date?

    static let all = HomeDay(id: nil)

    /// "Today", "Tomorrow" or "Yesterday". Other days are a weekday and a number.
    fileprivate var name: String? {
        guard let id else { return String(localized: "All") }
        let calendar = Calendar.current
        let isNear = calendar.isDateInToday(id) || calendar.isDateInTomorrow(id) || calendar.isDateInYesterday(id)
        return isNear ? MatchDay.title(for: id) : nil
    }
}

/// Picks a day out of a list of matches. Only days with matches are in it: between events
/// there can be none for a week.
struct HomeDayPicker: View {
    /// In the order of the list.
    let days: [Date]
    @Binding var selection: Date?
    /// Called when someone gets to the last of the days loaded so far.
    let onReachEnd: () -> Void

    var body: some View {
        ChipPicker(
            "Day",
            options: [.all] + days.map { HomeDay(id: $0) },
            selection: $selection,
            onReachEnd: onReachEnd
        ) { day in
            if let name = day.name {
                Text(name)
            } else if let date = day.id {
                HStack(spacing: 5) {
                    Text(date, format: .dateTime.weekday(.abbreviated))
                        .foregroundStyle(.secondary)
                    Text(date, format: .dateTime.day())
                        .monospacedDigit()
                }
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(MatchDay.title(for: date))
            }
        }
    }
}

/// The day picker's place while the first matches are on their way.
struct HomeDayPickerSkeleton: View {
    private static let widths: [CGFloat] = [50, 86, 76, 80, 74]

    var body: some View {
        HStack(spacing: 8) {
            ForEach(Self.widths, id: \.self) { width in
                Text(verbatim: "0")
                    .font(.subheadline.weight(.semibold))
                    .hidden()
                    .frame(width: width)
                    .frame(minHeight: 36)
                    .background(Color.surfaceStrong, in: .capsule)
                    .frame(minHeight: 44)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .skeletonGroup()
    }
}
