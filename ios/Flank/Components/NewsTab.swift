//
//  NewsTab.swift
//  Flank
//
//  Created by Patryk Radziszewski on 22/04/2024.
//

import SwiftUI

/// A story in the news list: its headline and one grey line. Opens the article.
struct NewsTab: View {
    let news: V3NewsSummary

    var body: some View {
        NavigationLink {
            NewsArticleView(summary: news)
        } label: {
            VStack(alignment: .leading, spacing: 4) {
                Text(news.title)
                    .font(ListRowMetrics.titleFont)
                    .foregroundStyle(Color.ink)
                // The day is the section's heading.
                if let byline = news.byline() {
                    Text(byline)
                        .font(ListRowMetrics.subtitleFont)
                        .foregroundStyle(Color.inkSoft)
                }
            }
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            .padding(.vertical, Space.row)
            .accessibilityElement(children: .combine)
        }
        .buttonStyle(PressableStyle(.row))
        .marksOpenPage(.article(news.id))
        .accessibilityHint("Opens the article")
    }
}

/// The latest story, given the room to be the one thing people see first.
struct NewsLeadStory: View {
    let news: V3NewsSummary

    private static let padding: CGFloat = 24

    @Namespace private var namespace

    private var shape: RoundedRectangle {
        RoundedRectangle(cornerRadius: Radius.large, style: .continuous)
    }

    var body: some View {
        NavigationLink {
            NewsArticleView(summary: news)
                .navigationTransition(.zoom(sourceID: news.id, in: namespace))
        } label: {
            VStack(alignment: .leading, spacing: 10) {
                Text(news.title)
                    .font(.title.weight(.bold))
                    .foregroundStyle(Color.ink)
                if let description = news.description.nilIfBlank {
                    Text(description)
                        .font(.callout)
                        .foregroundStyle(Color.inkSoft)
                        .lineLimit(3)
                }
                if let byline = news.byline(day: NewsDaySection(day: news.publishedDay(), articles: []).title()) {
                    Text(byline)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Color.ink)
                        .padding(.top, 6)
                }
            }
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(Self.padding)
            .background(Color.surface, in: shape)
            .accessibilityElement(children: .combine)
        }
        .buttonStyle(PressableStyle(.card))
        .zoomSource(id: news.id, in: namespace, inset: Self.padding)
        .accessibilityHint("Opens the article")
    }
}

private extension V3NewsSummary {
    /// "Yesterday · raezeri · Brazil", with whatever of it is known.
    func byline(day: String? = nil) -> String? {
        [day, authorHandle, regionName].compactMap(\.nilIfBlank).joined(separator: " · ").nilIfBlank
    }
}

/// The news list before it has loaded.
struct NewsSkeleton: View {
    @ScaledMetric(relativeTo: .title) private var leadHeight: CGFloat = 250

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            SkeletonCard(height: leadHeight)
                .padding(.top, 6)
            SkeletonBar(width: 96)
                .font(.title3.weight(.bold))
                .padding(.top, 28)
                .padding(.bottom, 4)
            ForEach(0..<4, id: \.self) { index in
                VStack(alignment: .leading, spacing: 4) {
                    SkeletonBar(width: .infinity)
                        .font(ListRowMetrics.titleFont)
                    SkeletonBar(width: index.isMultiple(of: 2) ? 210 : 150)
                        .font(ListRowMetrics.titleFont)
                    SkeletonBar(width: 120)
                        .font(ListRowMetrics.subtitleFont)
                }
                .padding(.vertical, Space.row)
                .opacity(1 - 0.18 * Double(index))
            }
        }
        .skeletonGroup()
    }
}
