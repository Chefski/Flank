# Flank design

Rules for the iOS app's interface. Read this before adding or changing UI in `ios/`, and
update it in the same change when a rule changes.

## Chip pickers

**Always use `ChipPicker` for a row of chips where one is selected.** Don't build another
chip row, and don't give one screen its own colours, shape or animation.

The component is [`ios/Flank/Components/ChipPicker.swift`](ios/Flank/Components/ChipPicker.swift).

```swift
ChipPicker("Event section", options: Section.allCases, selection: $section) { section in
    Text(section.title)
}
```

### When to use it

| The control | Use |
|---|---|
| Picks one of several sections of a page, in a row that may scroll | `ChipPicker` |
| Switches between two or three equal halves of a page | `TextTabs` |
| Picks from a longer list, such as a region, stage or time range | A `SelectButton` that opens a tray of `OptionRow`s |
| Turns something on or off, or allows several choices at once | Not `ChipPicker`; it always has exactly one selection |
| Shows a label or status that can't be tapped | Not `ChipPicker`; use a plain capsule |

It is used for match, event and team profile sections, and for the rounds of a bracket.

### How it looks

- Resting chips are capsules, 36 pt tall with a 44 pt tap area, 8 pt apart.
- Labels are `.subheadline`, semibold, with 16 pt side padding.
- The selected chip is a solid `Color.ink` pill with its label in the background colour:
  black with white text in light mode, white with black text in dark mode.
- The selection is never tinted. An icon in a chip keeps its own colours.
- Resting chips use the `controlFill` from the environment, which trays raise a step so that
  chips stay visible on them.
- The row takes the full width of the screen and scrolls to keep the selected chip in the
  middle.

### How it moves: the lift

There is one pill, and it moves between chips. It never fades out of one and into another.

1. **Lift.** The pill grows 13% of its height, its label grows 7%, and a soft shadow
   appears. Spring, 0.2 s.
2. **Travel.** 0.05 s later it moves to the new chip, above the others. Labels change
   colour exactly at its edge. Spring, 0.42 s, bounce 0.1.
3. **Settle.** It shrinks back into the row and the shadow goes. Spring, 0.38 s,
   bounce 0.2.

A selection haptic plays with each change. With Reduce Motion on, the pill changes place
without any animation.

These values live in `ChipPicker`. Change them there so that every picker stays the same.

### Building a label

- The label is drawn twice, once in each colour, so it must depend only on its option. No
  state, tasks or animations inside it.
- Leave the main text's colour unset so that it can invert. `.secondary` works for a second
  line of text.
