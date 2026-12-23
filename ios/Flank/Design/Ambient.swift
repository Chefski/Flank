//
//  Ambient.swift
//  Flank
//

import SwiftUI

extension View {
    /// Flips `flag` every `duration` seconds while the view is on screen, for slow
    /// back-and-forth motion.
    ///
    /// Use it instead of `repeatForever`: SwiftUI can keep an endless animation running
    /// after its view was replaced, such as a skeleton by its content, which holds the
    /// CPU awake with nothing moving. Here each animation ends, and the next one is only
    /// started by a task that is cancelled with the view.
    func alternating(_ flag: Binding<Bool>, every duration: TimeInterval, isActive: Bool = true) -> some View {
        task(id: isActive) {
            guard isActive else { return }
            while !Task.isCancelled {
                flag.wrappedValue.toggle()
                try? await Task.sleep(for: .seconds(duration))
            }
        }
    }
}
