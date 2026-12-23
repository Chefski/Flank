//
//  HiddenBar.swift
//  Flank
//
//  Opening and closing iPhone Duo moves pages from one navigation stack to another, and
//  UIKit then shows a bar that SwiftUI was told to hide. This hides it again.
//

import SwiftUI
import UIKit

extension View {
    /// Goes with `toolbarVisibility(.hidden, for: .navigationBar)`, which on its own doesn't
    /// survive folding the phone. Does nothing while `isHidden` is false.
    func keepsBarHidden(_ isHidden: Bool) -> some View {
        background {
            HiddenBarKeeper(isHidden: isHidden)
                // As large as the page, so that it notices the room a bar takes.
                .ignoresSafeArea()
                .allowsHitTesting(false)
                .accessibilityHidden(true)
        }
    }
}

private struct HiddenBarKeeper: UIViewControllerRepresentable {
    let isHidden: Bool

    func makeUIViewController(context: Context) -> Controller { Controller() }

    func updateUIViewController(_ controller: Controller, context: Context) {
        controller.isHidden = isHidden
        controller.hideBar()
    }

    final class Controller: UIViewController {
        var isHidden = false

        override func loadView() {
            view = UIView()
            view.isUserInteractionEnabled = false
        }

        override func viewDidAppear(_ animated: Bool) {
            super.viewDidAppear(animated)
            hideBar()
        }

        override func viewSafeAreaInsetsDidChange() {
            super.viewSafeAreaInsetsDidChange()
            hideBar()
        }

        override func viewDidLayoutSubviews() {
            super.viewDidLayoutSubviews()
            hideBar()
        }

        func hideBar() {
            guard isHidden else { return }
            // After the change that called this, which may still be moving pages.
            DispatchQueue.main.async { [weak self] in
                guard let self, isHidden, let stack = navigationController,
                      !stack.isNavigationBarHidden, isOnTop(of: stack) else { return }
                stack.setNavigationBarHidden(true, animated: false)
            }
        }

        /// The bar belongs to the page on top.
        private func isOnTop(of stack: UINavigationController) -> Bool {
            var screen: UIViewController = self
            while let parent = screen.parent, parent !== stack { screen = parent }
            return stack.topViewController === screen
        }
    }
}
