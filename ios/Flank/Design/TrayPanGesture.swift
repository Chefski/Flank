//
//  TrayPanGesture.swift
//  Flank
//

import SwiftUI
import UIKit

/// The drag that moves a tray.
///
/// UIKit's recogniser rather than `DragGesture`: it cancels the button the finger
/// started on, and can tell the tray's own scroll view to wait, so one downward swipe
/// scrolls a long list back to its top and the next one pulls the tray away.
struct TrayPanGesture: UIGestureRecognizerRepresentable {
    enum Phase {
        case began
        case moved(CGFloat)
        case ended(translation: CGFloat, velocity: CGFloat)
    }

    let isEnabled: Bool
    let onChange: (Phase) -> Void

    func makeCoordinator(converter: CoordinateSpaceConverter) -> Coordinator {
        Coordinator()
    }

    func makeUIGestureRecognizer(context: Context) -> UIPanGestureRecognizer {
        let pan = UIPanGestureRecognizer()
        pan.maximumNumberOfTouches = 1
        pan.delegate = context.coordinator
        return pan
    }

    func updateUIGestureRecognizer(_ pan: UIPanGestureRecognizer, context: Context) {
        pan.isEnabled = isEnabled
    }

    func handleUIGestureRecognizerAction(_ pan: UIPanGestureRecognizer, context: Context) {
        // In the window, because the tray itself moves with the finger.
        let translation = pan.translation(in: pan.view?.window).y
        switch pan.state {
        case .began:
            onChange(.began)
            onChange(.moved(translation))
        case .changed:
            onChange(.moved(translation))
        case .ended:
            onChange(.ended(translation: translation, velocity: pan.velocity(in: pan.view?.window).y))
        case .cancelled, .failed:
            onChange(.ended(translation: 0, velocity: 0))
        default:
            break
        }
    }

    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        private weak var scrollView: UIScrollView?

        func gestureRecognizer(_ recognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
            var view = touch.view
            scrollView = nil
            while let current = view {
                if let scroll = current as? UIScrollView, scroll.scrollsVertically {
                    scrollView = scroll
                    break
                }
                view = current.superview
            }
            return true
        }

        func gestureRecognizerShouldBegin(_ recognizer: UIGestureRecognizer) -> Bool {
            guard let pan = recognizer as? UIPanGestureRecognizer else { return true }
            let velocity = pan.velocity(in: pan.view?.window)
            guard abs(velocity.y) > abs(velocity.x) else { return false }
            guard let scrollView else { return true }
            let isAtTop = scrollView.contentOffset.y <= -scrollView.adjustedContentInset.top + 0.5
            return isAtTop && velocity.y > 0
        }

        func gestureRecognizer(
            _ recognizer: UIGestureRecognizer,
            shouldBeRequiredToFailBy other: UIGestureRecognizer
        ) -> Bool {
            other is UIPanGestureRecognizer && other.view is UIScrollView
        }
    }
}

private extension UIScrollView {
    var scrollsVertically: Bool {
        contentSize.height + adjustedContentInset.top + adjustedContentInset.bottom > bounds.height + 1
    }
}
