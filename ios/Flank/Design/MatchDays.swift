//
//  MatchDays.swift
//  Flank
//

import SwiftUI
import Synchronization

/// Matches of one local day, in the order they were given.
struct MatchDay: Identifiable, Equatable, Sendable {
    /// Midnight at the start of the day, or `nil` when the matches have no date yet.
    let date: Date?
    let matches: [V3Match]

    var id: Date? { date }

    /// Splits a list into days, in order of first appearance. Matches without a date
    /// come last, together.
    static func grouping(_ matches: [V3Match], calendar: Calendar = .current) -> [MatchDay] {
        var days: [Date] = []
        var matchesByDay: [Date: [V3Match]] = [:]
        var undated: [V3Match] = []
        for match in matches {
            guard let date = match.scheduledAt else {
                undated.append(match)
                continue
            }
            let day = calendar.startOfDay(for: date)
            if matchesByDay[day] == nil { days.append(day) }
            matchesByDay[day, default: []].append(match)
        }
        var result = days.map { MatchDay(date: $0, matches: matchesByDay[$0] ?? []) }
        if !undated.isEmpty { result.append(MatchDay(date: nil, matches: undated)) }
        return result
    }

    /// "Today", "Tomorrow", "Sunday 27 December". The year only joins in when the day is
    /// far enough away for it to be in doubt.
    static func title(for date: Date?, now: Date = .now, calendar: Calendar = .current) -> String {
        guard let date else { return String(localized: "Date to be decided") }
        let days = calendar.dateComponents(
            [.day],
            from: calendar.startOfDay(for: now),
            to: calendar.startOfDay(for: date)
        ).day ?? 0
        switch days {
        case 0: return String(localized: "Today")
        case 1: return String(localized: "Tomorrow")
        case -1: return String(localized: "Yesterday")
        default:
            var style = Date.FormatStyle(calendar: calendar, timeZone: calendar.timeZone)
                .weekday(.wide).day().month(.wide)
            if abs(days) > 180 { style = style.year() }
            return date.formatted(style)
        }
    }
}

extension V3Match {
    /// When the match starts or started. The results list has no `startsAt`, only the day
    /// and time VLR.GG prints, which are US Eastern; reading them as such puts a late
    /// American match on the right day for everyone else.
    ///
    /// An event's own match list prints them too, and there they win: its `startsAt` can
    /// be weeks or months off, while the printed time agrees with the event's bracket.
    var scheduledAt: Date? { schedule?.date }

    /// False when only the day is known. The clock time in `scheduledAt` is then made up
    /// and must not be shown.
    var hasStartTime: Bool { schedule?.hasTime ?? false }

    private var schedule: PrintedSchedule? {
        let exact = startsAt.map { PrintedSchedule(date: $0, hasTime: true) }
        if source != .event, let exact { return exact }
        return printedSchedule ?? exact
    }

    private var printedSchedule: PrintedSchedule? {
        guard let day = display.date.nilIfBlank else { return nil }
        let printed = "\(day) \(display.time ?? "")"
        if let known = Self.printedDates.withLock({ $0[printed] }) { return known }
        let schedule = if let date = Self.printedDateFormat.date(from: printed) {
            PrintedSchedule(date: date, hasTime: true)
        } else {
            // Noon where the reader is, so that it stays on the printed day.
            Self.printedDayFormat.date(from: "\(day) 12:00 PM").map { PrintedSchedule(date: $0, hasTime: false) }
        }
        if let schedule { Self.printedDates.withLock { $0[printed] = schedule } }
        return schedule
    }

    /// Dates read before. Lists are grouped by day each time they are drawn, and reading a
    /// few hundred dates takes longer than a frame. A date is a few bytes, and a session
    /// only ever sees so many.
    private static let printedDates = Mutex<[String: PrintedSchedule]>([:])

    /// Reads "Mon, December 21, 2026 11:30 AM". Shared, as every row of a list needs it.
    private static let printedDateFormat = printedFormat(in: TimeZone(identifier: "America/New_York") ?? .gmt)
    private static let printedDayFormat = printedFormat(in: .current)

    private static func printedFormat(in timeZone: TimeZone) -> DateFormatter {
        let formatter = DateFormatter()
        formatter.calendar = .apiGregorian(timeZone: timeZone)
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = timeZone
        formatter.dateFormat = "EEE, MMMM d, yyyy h:mm a"
        return formatter
    }
}

private struct PrintedSchedule {
    let date: Date
    let hasTime: Bool
}

/// The heading above a day of matches.
struct MatchDayHeader: View {
    let date: Date?

    var body: some View {
        // Turns "Tomorrow" into "Today" if the app stays open past midnight.
        TimelineView(.everyMinute) { context in
            Text(MatchDay.title(for: date, now: context.date))
                .font(.title3.weight(.bold))
                .foregroundStyle(Color.ink)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .accessibilityAddTraits(.isHeader)
    }
}
