//
//  HomeLead.swift
//  Flank
//

import SwiftUI

/// The one bold thing on the Matches tab: the live matches, or the next one to look
/// forward to when nothing is on.
struct HomeLead: View {
    enum Content: Equatable {
        case live([V3Match])
        case next(V3Match)
        case loading
        case nothing
    }

    let content: Content
    /// The live scores on screen are saved ones, because refreshing them failed.
    let savedNotice: RefreshFailure?
    /// Why live scores can't be shown at all.
    let unavailableMessage: String?
    let retry: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    /// What the space is used for, so a new score doesn't count as a new card.
    private var stage: String {
        switch content {
        case .live(let matches): matches.count > 1 ? "deck" : "live"
        case .next(let match): "next \(match.id)"
        case .loading: "loading"
        case .nothing: "nothing"
        }
    }

    private var isEmpty: Bool {
        content == .nothing && unavailableMessage == nil
    }

    var body: some View {
        VStack(spacing: 14) {
            card
                .transition(.opacity)
            if let savedNotice {
                SavedMatchesNotice(failure: savedNotice)
            }
            if let unavailableMessage {
                LiveUnavailableRow(message: unavailableMessage, retry: retry)
            }
        }
        .padding(.horizontal, Space.gutter)
        .padding(.top, isEmpty ? 0 : 6)
        .padding(.bottom, isEmpty ? 0 : 18)
        .animation(Motion.unless(reduceMotion, Motion.move), value: stage)
        .animation(Motion.unless(reduceMotion, Motion.move), value: unavailableMessage)
    }

    @ViewBuilder
    private var card: some View {
        switch content {
        case .live(let matches):
            MatchCardDeck(matches: matches)
        case .next(let match):
            MatchCardLink(match: match)
                .id(match.id)
        case .loading:
            MatchCardSkeleton()
        case .nothing:
            EmptyView()
        }
    }
}

/// One quiet line where the live card would be, with a way to try again.
private struct LiveUnavailableRow: View {
    let message: String
    let retry: () -> Void

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 12) {
                notice
                button
            }
            VStack(alignment: .leading, spacing: 4) {
                notice
                button
            }
        }
    }

    private var notice: some View {
        Notice("Live scores unavailable", systemImage: "wifi.exclamationmark")
            .accessibilityHint(message)
    }

    private var button: some View {
        Button("Try again", action: retry)
            .buttonStyle(.pillSmallQuiet)
    }
}

struct SavedMatchesNotice: View {
    let failure: RefreshFailure

    var body: some View {
        SavedDataNotice(
            offlineText: "Offline — showing saved matches",
            failedText: "Couldn’t refresh — showing saved matches",
            message: failure.message,
            isOffline: failure.isOffline
        )
    }
}
