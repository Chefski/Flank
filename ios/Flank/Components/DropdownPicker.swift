//
//  DropdownPicker.swift
//  Flank
//

import SwiftUI

/// A drop-down for picking one value. Stands in for `Menu` and menu-style pickers, whose
/// items UIKit draws in the system font with no way to change it.
struct DropdownPicker<Value: Hashable, Label: View>: View {
    let title: LocalizedStringKey
    @Binding var selection: Value
    let options: [Value]
    let name: (Value) -> Text
    @ViewBuilder let label: (Text) -> Label

    @State private var isPresented = false

    var body: some View {
        Button {
            isPresented = true
        } label: {
            label(name(selection))
                .popover(isPresented: $isPresented) { optionList }
        }
        .accessibilityLabel(Text(title))
        .accessibilityValue(name(selection))
        .accessibilityHint("Shows options")
    }

    private var optionList: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                ForEach(options, id: \.self) { option in
                    let isSelected = option == selection
                    Button {
                        if !isSelected { selection = option }
                        isPresented = false
                    } label: {
                        HStack(spacing: 10) {
                            Image(systemName: "checkmark")
                                .fontWeight(.medium)
                                .opacity(isSelected ? 1 : 0)
                                .accessibilityHidden(true)
                            name(option)
                                .frame(maxWidth: .infinity, alignment: .leading)
                        }
                        .padding(.horizontal, 20)
                        .padding(.vertical, 8)
                        .frame(minHeight: 44)
                        .contentShape(.rect)
                    }
                    .accessibilityAddTraits(isSelected ? .isSelected : [])
                }
            }
            .padding(.vertical, 8)
            .frame(minWidth: 220)
        }
        .scrollBounceBehavior(.basedOnSize)
        // The popover inherits these from the control that opens it.
        .buttonStyle(.plain)
        .font(.body)
        .fontWeight(.regular)
        .foregroundStyle(.primary)
        .presentationCompactAdaptation(.popover)
    }
}

/// The selected value with up and down chevrons, as in a menu-style picker.
struct DropdownValueLabel: View {
    let value: Text

    @Environment(\.isEnabled) private var isEnabled

    var body: some View {
        HStack(spacing: 5) {
            value
            Image(systemName: "chevron.up.chevron.down")
                .font(.footnote.weight(.medium))
                .accessibilityHidden(true)
        }
        .foregroundStyle(isEnabled ? AnyShapeStyle(.tint) : AnyShapeStyle(.tertiary))
    }
}

extension DropdownPicker where Label == LabeledContent<Text, DropdownValueLabel> {
    /// A list row with the title on the leading side and the value on the trailing one.
    init(
        _ title: LocalizedStringKey,
        selection: Binding<Value>,
        options: [Value],
        name: @escaping (Value) -> Text
    ) {
        self.init(title: title, selection: selection, options: options, name: name) { value in
            LabeledContent {
                DropdownValueLabel(value: value)
            } label: {
                Text(title)
            }
        }
    }
}
