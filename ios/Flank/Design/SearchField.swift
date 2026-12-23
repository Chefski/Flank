//
//  SearchField.swift
//  Flank
//

import SwiftUI

/// A round search field. While it is focused a Cancel button comes in beside it, which
/// clears the text and puts the keyboard away.
struct SearchField: View {
    @Binding private var text: String
    private let prompt: LocalizedStringKey
    private let isFocused: FocusState<Bool>.Binding
    private let showsCancel: Bool
    private let opensFocused: Bool
    private let onCancel: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.controlFill) private var controlFill
    @State private var hasBeenFocused = false

    /// - Parameter opensFocused: Whether the field takes focus as soon as it appears. It
    ///   then has its Cancel button from the first frame, instead of making room for it
    ///   while it is still coming in itself.
    init(
        text: Binding<String>,
        prompt: LocalizedStringKey,
        isFocused: FocusState<Bool>.Binding,
        showsCancel: Bool = true,
        opensFocused: Bool = false,
        onCancel: @escaping () -> Void = {}
    ) {
        _text = text
        self.prompt = prompt
        self.isFocused = isFocused
        self.showsCancel = showsCancel
        self.opensFocused = opensFocused
        self.onCancel = onCancel
    }

    var body: some View {
        HStack(spacing: 14) {
            field
            if showsCancel, isFocused.wrappedValue || (opensFocused && !hasBeenFocused) {
                Button("Cancel") {
                    text = ""
                    isFocused.wrappedValue = false
                    onCancel()
                }
                .font(.body.weight(.semibold))
                .foregroundStyle(Color.ink)
                .fixedSize()
                .frame(minHeight: 44)
                .buttonStyle(PressableStyle())
                // Waits for the field to have made room, or it would be drawn over its end.
                .transition(.makingWay(delay: 0.24, reduceMotion: reduceMotion))
            }
        }
        .animation(Motion.unless(reduceMotion, Motion.move), value: isFocused.wrappedValue)
        .onChange(of: isFocused.wrappedValue, initial: true) { _, isFocused in
            if isFocused { hasBeenFocused = true }
        }
    }

    private var field: some View {
        HStack(spacing: 10) {
            Image(systemName: "magnifyingglass")
                .font(.system(size: 16, weight: .bold))
                .foregroundStyle(isFocused.wrappedValue ? Color.ink : Color.inkSoft)
                .accessibilityHidden(true)
            TextField(text: $text, prompt: Text(prompt).foregroundStyle(Color.inkSoft)) {
                Text(prompt)
            }
            .focused(isFocused)
            .font(.body.weight(.medium))
            .foregroundStyle(Color.ink)
            .tint(Color.ink)
            .submitLabel(.search)
            .autocorrectionDisabled()
            .textInputAutocapitalization(.never)
            .accessibilityAddTraits(.isSearchField)
            .padding(.vertical, 12)
            if !text.isEmpty {
                clearButton
            }
        }
        .padding(.leading, 16)
        .padding(.trailing, text.isEmpty ? 16 : 4)
        .frame(minHeight: 48)
        .background(controlFill, in: Capsule(style: .circular))
        .contentShape(.capsule)
        // The capsule is the target, not just the line of text in it.
        .onTapGesture { isFocused.wrappedValue = true }
        .animation(Motion.unless(reduceMotion, Motion.pop), value: text.isEmpty)
    }

    private var clearButton: some View {
        Button {
            text = ""
        } label: {
            Image(systemName: "xmark")
                .font(.system(size: 9, weight: .black))
                .foregroundStyle(controlFill)
                .frame(width: 20, height: 20)
                .background(Color.inkSoft, in: .circle)
                .frame(width: 44, height: 44)
        }
        .buttonStyle(PressableStyle())
        .accessibilityLabel(Text("Clear text"))
        .transition(reduceMotion ? .opacity : .scale(scale: 0.4).combined(with: .opacity))
    }
}
