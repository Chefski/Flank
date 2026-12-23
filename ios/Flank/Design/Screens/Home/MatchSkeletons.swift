//
//  MatchSkeletons.swift
//  Flank
//
//  Matches that haven't loaded, with the exact geometry of `MatchRow` and `MatchCard`, so
//  nothing moves when the real ones take their place.
//

import SwiftUI

/// A day heading and match rows, fading out towards the bottom.
struct MatchListSkeleton: View {
    var count = 6

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            SkeletonBar(width: 84)
                .font(.title3.weight(.bold))
                .padding(.top, 8)
                .padding(.bottom, 4)
            ForEach(0..<count, id: \.self) { index in
                MatchRowSkeleton(index: index)
                    .opacity(1 - 0.75 * Double(index) / Double(count))
            }
        }
        .skeletonGroup()
    }
}

private struct MatchRowSkeleton: View {
    let index: Int

    private static let firstWidths: [CGFloat] = [118, 92, 134, 104]
    private static let secondWidths: [CGFloat] = [86, 122, 98, 78]
    private static let eventWidths: [CGFloat] = [142, 108, 126, 156]

    @ScaledMetric(relativeTo: .body) private var pairSize: CGFloat = 56

    var body: some View {
        let size = min(pairSize, 72)
        let mark = size * 0.66
        HStack(spacing: ListRowMetrics.gap) {
            ZStack {
                Circle()
                    .fill(Color.surfaceStrong)
                    .frame(width: mark, height: mark)
                    .frame(width: size, height: size, alignment: .topLeading)
                Circle()
                    .fill(Color.surfaceStrong)
                    .stroke(Color.canvas, lineWidth: 5)
                    .frame(width: mark, height: mark)
                    .frame(width: size, height: size, alignment: .bottomTrailing)
            }
            VStack(alignment: .leading, spacing: 1) {
                SkeletonBar(width: Self.firstWidths[index % 4])
                    .font(ListRowMetrics.titleFont)
                SkeletonBar(width: Self.secondWidths[index % 4])
                    .font(ListRowMetrics.titleFont)
                SkeletonBar(width: Self.eventWidths[index % 4])
                    .font(ListRowMetrics.subtitleFont)
                    .padding(.top, 3)
            }
            Spacer(minLength: 8)
            SkeletonBar(width: 48)
                .font(.body.weight(.semibold))
        }
        .padding(.vertical, Space.row)
    }
}

/// The match card's shape while it is on its way.
struct MatchCardSkeleton: View {
    var body: some View {
        // The card's own lines, unseen, so it is as tall as the card at any text size.
        VStack(spacing: 18) {
            Text(verbatim: "0").font(.footnote.weight(.semibold))
            VStack(spacing: 10) {
                Color.clear.frame(height: 60)
                Text(verbatim: "0").font(.subheadline.weight(.semibold))
            }
            Text(verbatim: "0").font(.subheadline.weight(.semibold))
        }
        .hidden()
        .padding(.vertical, 22)
        .frame(maxWidth: .infinity)
        .background(Color.surfaceStrong, in: .rect(cornerRadius: Radius.large, style: .continuous))
        .skeletonGroup()
    }
}

/// A bar as tall as a line of text in the font around it.
struct SkeletonBar: View {
    let width: CGFloat

    var body: some View {
        Text(verbatim: "0")
            .hidden()
            .frame(maxWidth: width, alignment: .leading)
            .overlay {
                Capsule()
                    .fill(Color.surfaceStrong)
                    .padding(.vertical, 3)
            }
    }
}
