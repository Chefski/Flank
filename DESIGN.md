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

1. **Lift.** The pill grows 13% of its height, and a soft shadow
   appears. Spring, 0.2 s.
2. **Travel.** 0.05 s later it moves to the new chip, above the others. Labels change
   colour exactly at its edge. They never grow with the pill: that would shift them off the
   labels underneath and cut letters in two. Spring, 0.42 s, bounce 0.1.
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

## Toolbar buttons

**Every button in a screen's top bar is a round icon button of ours, back and close
included.** Don't use the system's: it puts glass around anything in a `.toolbar`, and the
bar then looks different from one screen to the next.

The components are in [`ios/Flank/Design/Controls.swift`](ios/Flank/Design/Controls.swift),
and the bars that hold them in [`ios/Flank/Design/Screen.swift`](ios/Flank/Design/Screen.swift).

```swift
// The root of a tab, or of a sheet
ScreenScaffold("Matches") { … } trailing: {
    CircleIconButton(systemImage: "gearshape.fill", label: "Settings") { … }
}

// A pushed screen
ScrollView { … }
    .detailScreen(title: event.name) {
        CircleIconLink(systemImage: "arrow.up.right", label: "View on VLR.GG", destination: url)
    }
```

### Which one to use

| The button | Use |
|---|---|
| Does something in the app | `CircleIconButton` |
| Turns something on or off, such as a favourite | `CircleIconButton` with `isOn`, and a filled symbol while on |
| Opens a page outside the app | `CircleIconLink` with `arrow.up.right` |
| Has to be a control of its own, such as `ShareLink` | That control with a `CircleIcon` label and `.buttonStyle(PressableStyle(.card))` |
| Goes back | Nothing to add; `detailScreen` brings it |
| Closes a sheet | `CircleIconButton` with `xmark`, in `trailing` |

### Rules

- Buttons go in the `trailing` slot of `ScreenScaffold` or `detailScreen`. Screens don't add
  a `.toolbar`, `ToolbarItem` or `navigationBarBackButtonHidden` themselves.
- Two buttons at most, with the one that leaves the app last.
- Icons only. `label` says what the button does, for VoiceOver.
- A button that can't work yet, such as a link without its URL, is left out, not disabled.

### How they look

- A 40 pt circle with a 44 pt tap area, 8 pt between tap areas.
- The circle is the `controlFill` from the environment: no glass, border or shadow.
- The icon is a bold 16 pt SF Symbol in `Color.ink`. It grows with Dynamic Type up to 22 pt.
- Only a button that is on may have a tint, such as `Color.brand` for a favourite.
- A press shrinks the button to 96.5%. With Reduce Motion on, it dims instead.

### Swiping back

UIKit turns off swiping back on screens without the system's back button.
[`BackSwipe.swift`](ios/Flank/Design/BackSwipe.swift) turns it on again, as part of
`detailScreen`. After changing the bar, or with a new major iOS version, check that a pushed
screen still goes back with a swipe from the edge and from the middle of the page, and that a
row of chips still scrolls.

## iPhone Duo

The closed phone is short and wide, and the open one fits a list and a page. Screens get
both from `TabNavigation`, `ScreenScaffold` and `detailScreen`; they don't check for the
device, its orientation or `UIScreen`.

| | Closed | Open, sideways | Open, upright | Half-open, sideways |
|---|---|---|---|---|
| Pages open | On top of the list | Next to the list | On top of the list | Across the fold from the list |
| Dock and round buttons | In the rail | In the rail | Bottom and top | In the rail |

The **rail** is the strip next to the camera, on the left when Flank is the left app in
Split View. It lives in [`Rail.swift`](ios/Flank/Design/Rail.swift).

- The root of a tab goes in a `TabNavigation`, never in a `NavigationStack` of its own.
- `trailing` buttons go to the rail by themselves. In the list next to an open page they stay
  in the list's bar, because they belong to the list.
- A page next to the list has no back button until another is opened from it.
- A row that leads to a page takes `.marksOpenPage(_:)`, and the page passes the same
  `FlankPage` to `detailScreen(title:page:)`. The row is then marked while the page is open.
- Left and right safe areas differ. Don't use one for the other.
- A tab's sheets go on its `TabNavigation`, not on the list inside it: folding moves the list,
  which would start the sheet over.
- UIKit brings hidden bars back when the phone folds. `TabNavigation` and `detailScreen` hide
  them again with `keepsBarHidden(_:)`; a screen that uses neither has to do so itself.
- Use trays for choices: `Tray.swift` keeps them off the rail and to one side of the fold.
- What has to be seen together, such as the replay's map and its timeline, has to fit in the
  635 pt of the open display.
- Check changes closed, open both ways and half-open, and fold with a page open: it has to
  stay where it was.

## Coming and going

Nothing is cut off, or drawn over something else, while it moves. SwiftUI drops a leaving
view from layout at once, so its neighbours are already on their way into its place while it
fades. The pieces for this live in
[`ios/Flank/Design/Transitions.swift`](ios/Flank/Design/Transitions.swift).

| What happens | Use |
|---|---|
| Rows or lines come and go inside a stack | `.transition(.makingWay(reduceMotion:))`, never a plain `.opacity` |
| A list shows more or fewer rows | The same, changed in `withAnimation(Motion.resize(isExpanding:))` |
| Something big at the top of a page goes away | `.transition(.foldingUp(reduceMotion:))` |
| A search field takes the place of a button | `StretchTransition`, with `opensFocused: true` on the field |
| A card grows into a page that repeats it | `.zoomSource(id:in:inset:margin:)`, not `matchedTransitionSource` |
| Tabs or steps replace each other | `DirectionalSwitcher` or `TrayStack`, which do it by themselves |

- Animate the change with `withAnimation`, not with `.animation(_:value:)` on the part that
  changes: that doesn't reach the views below it, which jump.
- Old content leaves with `Motion.leave`, before the new content is readable.
- Don't clip a view to make it grow or shrink. Change its layout or its scale.
- After changing the height of the top bar, update `DetailPage` in `Transitions.swift`: the zoom
  lines the card up with its copy by it.

## Results and spoilers

Spoiler-free mode hides results until someone asks for them. **Anything new that shows how a
match went must respect it.**

- Take match data through `SpoilerGuard.shared.facts(_:)`. `MatchCard` and `MatchRowLabel`
  already do. It removes the result, so colours, winner styling and VoiceOver can't leak it.
- For other results, ask `SpoilerGuard.shared.hidesResult(matchID:status:)`.
- Show `HiddenResultMark` in place of a score, and `HiddenResults` in place of a section.
- Widgets read `SpoilerSetting.isOnForWidgets`.
- Watch for indirect spoilers: the number of maps or videos, "Map 3", or prize money.
