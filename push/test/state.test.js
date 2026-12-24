import assert from "node:assert/strict";
import { test } from "node:test";

import { canFollow, contentState, isSameNews } from "../src/state.js";

const NOW = 1_800_000_000;
const iso = (offset) => new Date((NOW + offset) * 1000).toISOString();
const match = (status, { startsIn = 0, scores = [1, 1], games = [] } = {}) => ({
  id: 7, status, starts_at: iso(startsIn), games, teams: scores.map((score) => ({ score })),
});
const GAMES = [
  { number: 1, map_name: "Corrode", status: "completed", score: { team1: 10, team2: 13 } },
  { number: 2, map_name: "Abyss", status: "in_progress", score: { team1: 8, team2: 9 } },
  { number: 3, map_name: "Pearl", status: "scheduled" },
];

// The same cases as MatchActivityTests in the app.

test("the phase follows the match", () => {
  const phase = (...args) => contentState(match(...args), null, NOW).phase;
  assert.equal(phase("live"), "live");
  assert.equal(phase("completed"), "ended");
  assert.equal(phase("scheduled", { startsIn: 600 }), "scheduled");
  assert.equal(phase("scheduled", { startsIn: -600 }), "delayed");
  assert.equal(phase("postponed"), "unknown");
});

test("keeps the last score when news comes without one, but not as the final one", () => {
  const previous = { phase: "live", series: [1, 0], startsAt: 5, updatedAt: 1 };
  const live = contentState(match("live", { scores: [null, null] }), previous, NOW);
  assert.deepEqual([live.series, live.updatedAt], [[1, 0], NOW]);
  assert.ok(!("series" in contentState(match("completed", { scores: [null, null] }), previous, NOW)));
});

test("maps say what was played, what is on and what is next", () => {
  assert.deepEqual(contentState(match("live", { games: GAMES }), null, NOW).maps, [
    { name: "Corrode", status: "played", score: [10, 13] },
    { name: "Abyss", status: "live", score: [8, 9] },
    { name: "Pearl", status: "next" },
  ]);
  assert.equal(contentState(match("completed", { games: GAMES }), null, NOW).maps.at(-1).status, "skipped");
  const unpicked = [1, 2, 3].map((number) => ({ number, map_name: "TBD", status: "scheduled" }));
  assert.ok(!("maps" in contentState(match("scheduled", { startsIn: 60, games: unpicked }), null, NOW)));
});

test("a map with a score is live before the API says so", () => {
  const games = [{ number: 1, map_name: "Haven", status: "unknown", score: { team1: 1, team2: 0 } }];
  assert.equal(contentState(match("live", { games }), null, NOW).maps[0].status, "live");
});

test("can be followed from an hour before until the end", () => {
  assert.equal(canFollow(match("scheduled", { startsIn: 7200 }), NOW), false);
  assert.equal(canFollow(match("scheduled", { startsIn: 1800 }), NOW), true);
  assert.equal(canFollow(match("scheduled", { startsIn: -1800 }), NOW), true);
  assert.equal(canFollow(match("live"), NOW), true);
  assert.equal(canFollow(match("completed"), NOW), false);
  assert.equal(canFollow(match("live", { scores: [1] }), NOW), false);
});

test("the time alone is no news", () => {
  const a = contentState(match("live", { games: GAMES }), null, NOW);
  assert.ok(isSameNews(a, contentState(match("live", { games: GAMES }), a, NOW + 30)) );
  assert.ok(!isSameNews(a, contentState(match("live", { games: GAMES, scores: [1, 2] }), a, NOW)));
});
