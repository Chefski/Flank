//
//  LoadMoreFooter.swift
//  Flank
//

import SwiftUI

/// The bottom of a paged list: loading, a retry after a failure, or a button for the next
/// page. Shows nothing once the list has ended.
struct LoadMoreFooter: View {
    let paging: ListPaging
    let title: LocalizedStringKey
    let loadingTitle: LocalizedStringKey
    /// Turn off while the list is filtered: a page can add no visible rows, so the footer
    /// would stay on screen and load page after page.
    var loadsAutomatically = true
    /// Called with true when scrolling asked for the page, false for a tap.
    let loadMore: (_ automatic: Bool) -> Void

    var body: some View {
        if paging.isLoadingMore || (paging.isRefreshing && paging.canLoadMore) {
            // Also covers a refresh, so the button below appears (and loads) after it.
            ProgressView(loadingTitle)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 16)
        } else if let error = paging.error {
            VStack(spacing: 8) {
                Text(error)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                Button("Try Again") {
                    loadMore(false)
                }
                .buttonStyle(.bordered)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 16)
        } else if paging.canLoadMore {
            Button {
                loadMore(false)
            } label: {
                Text(title)
                    .frame(maxWidth: .infinity, minHeight: 44)
            }
            .buttonStyle(.bordered)
            .padding(.vertical, 8)
            .onAppear {
                if loadsAutomatically { loadMore(true) }
            }
            .onChange(of: loadsAutomatically) { _, isOn in
                if isOn { loadMore(true) }
            }
        }
    }
}
