//
//  BackSwipe.swift
//  Flank
//
//  UIKit turns off swiping back on a screen without the system's back button. Ours has a
//  button of its own, so this turns the swipe on again.
//

import ObjectiveC
import SwiftUI
import UIKit

extension View {
    /// Keeps swiping back working under a custom back button. Part of
    /// `detailScreen(title:)`.
    func keepsBackSwipe() -> some View {
        background {
            BackSwipeReader()
                .frame(width: 0, height: 0)
                .accessibilityHidden(true)
        }
    }
}

private struct BackSwipeReader: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> Controller { Controller() }
    func updateUIViewController(_ controller: Controller, context: Context) {}

    final class Controller: UIViewController {
        override func viewWillAppear(_ animated: Bool) {
            super.viewWillAppear(animated)
            navigationController.map(BackSwipeDelegate.install)
        }

        override func viewDidAppear(_ animated: Bool) {
            super.viewDidAppear(animated)
            // Not in the stack yet when a screen appears without a transition.
            navigationController.map(BackSwipeDelegate.install)
        }
    }
}

/// Stands in front of the delegate UIKit put on its swipe back recognizers and passes
/// everything on to it, so scroll views and the swipe's direction work as in any app.
///
/// All it leaves out is a question of UIKit's own, starting with an underscore, that is
/// where the swipe gets refused without a system back button.
private final class BackSwipeDelegate: NSObject, UIGestureRecognizerDelegate {
    private static var key: UInt8 = 0

    private weak var stack: UINavigationController?
    /// Read by the Objective-C runtime hooks below, which UIKit only calls on the main thread.
    private nonisolated(unsafe) weak var original: (any UIGestureRecognizerDelegate)?

    private init(stack: UINavigationController, original: (any UIGestureRecognizerDelegate)?) {
        self.stack = stack
        self.original = original
    }

    static func install(on stack: UINavigationController) {
        guard objc_getAssociatedObject(stack, &key) == nil else { return }
        let delegates = [stack.interactivePopGestureRecognizer, stack.interactiveContentPopGestureRecognizer]
            .compactMap { $0 }
            .map { recognizer in
                let delegate = BackSwipeDelegate(stack: stack, original: recognizer.delegate)
                recognizer.delegate = delegate
                return delegate
            }
        // Recognizers don't retain their delegate. It has to outlive the pushed screen:
        // without one, a swipe on the root screen freezes the stack.
        objc_setAssociatedObject(stack, &key, delegates, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
    }

    func gestureRecognizerShouldBegin(_ recognizer: UIGestureRecognizer) -> Bool {
        // Swiping on the root screen, or during another transition, would freeze the stack.
        guard let stack, stack.viewControllers.count > 1, stack.transitionCoordinator == nil else { return false }
        return original?.gestureRecognizerShouldBegin?(recognizer) ?? true
    }

    nonisolated override func responds(to selector: Selector!) -> Bool {
        super.responds(to: selector)
            || (!NSStringFromSelector(selector).hasPrefix("_") && original?.responds(to: selector) == true)
    }

    nonisolated override func forwardingTarget(for selector: Selector!) -> Any? {
        original
    }
}
