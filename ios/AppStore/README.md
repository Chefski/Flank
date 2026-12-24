# App Store listing

## Text

`metadata.py` holds the name, subtitle, keywords, promotional text, description and release
notes in every language. Run it after an edit to check Apple's length limits and that no
search word is wasted by repeating it:

```sh
./metadata.py
```

The name, subtitle, keywords and description only change with a new app version. The
promotional text can change at any time, so keep it on the next big event.

## Screenshots

`screenshots/` holds the images on Flank's App Store page. They are rendered from
`index.html`, which frames the raw simulator captures in `captures/` and enlarges one
part of each. Headlines, captures and crop areas are all in the `S` array.

```sh
./render.sh
```

To refresh a capture, take a 1206×2622 screenshot (iPhone 18 Pro, dark mode, 9:41 status
bar), replace the file in `captures/`, and adjust the crop in `S` if the layout moved.
Upload the results to App Store Connect → Media Manager → "iPhone with Dynamic Island
(large display)"; the smaller sizes inherit from it.

## Events

`events/` holds the artwork for in-app events: `render.sh` draws the wide image for the event's
card and the tall one for its page from `kickoff.html`. The App Store puts the event's words
over the bottom of both, so keep that part empty.

The headline font is [Archivo](https://github.com/Omnibus-Type/Archivo), under the SIL Open Font License (`fonts/OFL.txt`).

## Live Activities and iPhone Duo

The ninth iPhone screenshot uses a Lock Screen capture with a Live Activity. The capture
already includes the Dynamic Island. For Duo, `duo.html` frames four unfolded landscape
captures (2853×2007) and the folded schedule (1398×2034). Upload `screenshots/duo/` to
the iPhone Duo section in Media Manager in match, replay, event, team, schedule order.
