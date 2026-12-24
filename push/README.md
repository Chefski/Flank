# Live updates

Sends the score of a followed match to the Lock Screen and the Dynamic Island while Flank is
closed. A Cloudflare Worker at `https://flank-live.chef.ski`, on the free plan.

1. Someone taps **Follow live**. The app asks `POST /v1/{production|sandbox}/matches/{id}/channel`,
   and starts its Live Activity on the channel it gets.
2. The first time a match is asked for, the worker opens an Apple
   [broadcast channel](https://developer.apple.com/documentation/usernotifications/setting-up-broadcast-push-notifications)
   for it. Everyone after that gets the same one.
3. While the match is on, the worker asks our API how it stands every 30 seconds and broadcasts
   what changed. Every 5 minutes it repeats itself, as an activity says that its updates have
   paused after 10 minutes without news.
4. The final score ends the activity, and the channel is deleted 8 hours later.

It keeps matches and channels, never who follows them: there are no device tokens or accounts.

`src/state.js` must say the same as `MatchActivityPlanner` in the app, and may only ever add
fields, as released versions of the app read it.

```sh
npm install
npm test
npx wrangler deploy   # by hand; nothing deploys this by itself
npx wrangler tail     # what it is doing
```

## Keys

Two push keys in the Apple developer portal, each only for Flank and one environment: "Flank
Live Production" and "Flank Live Sandbox" (Debug builds). Their IDs are in `wrangler.jsonc`. The
keys are secrets of the worker, and Apple lets each be downloaded only once:

```sh
npx wrangler secret put APNS_KEY_PRODUCTION < AuthKey_XXXXXXXXXX.p8
npx wrangler secret put APNS_KEY_SANDBOX < AuthKey_XXXXXXXXXX.p8
```

## Trying it without a real match

Launch a Debug build with `-gallery activity -FLANKActivityChannel <channel>` for a made-up match
on a sandbox channel, and broadcast to that channel from Apple's Push Notifications Console.
Add `-FLANKActivityMatch <id>` for the teams of a real match.
