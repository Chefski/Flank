// Turns a match from the API into the `ContentState` the app reads: a port of
// `MatchActivityPlanner.state` and the parts of `MatchBoard` it uses. Keep them the same.
// Fields may be added but never renamed or removed: released apps read this.

const LEAD_TIME = 60 * 60;

const text = (value) => (typeof value === "string" && value.trim() ? value.trim() : null);
const seconds = (iso) => {
  const time = Date.parse(iso ?? "");
  return Number.isNaN(time) ? null : Math.floor(time / 1000);
};
const hasPlay = (game) =>
  (game.rounds ?? []).length > 0 || (game.score?.team1 ?? 0) + (game.score?.team2 ?? 0) > 0;

/** From an hour before the start until the end, as the app offers it. */
export function canFollow(match, now) {
  if ((match.teams ?? []).length !== 2) return false;
  if (match.status === "live") return true;
  const start = seconds(match.starts_at);
  return match.status === "scheduled" && start !== null && start - now <= LEAD_TIME;
}

function maps(match) {
  const games = match.games ?? [];
  const live =
    match.status === "live"
      ? (games.find((g) => g.status === "in_progress") ?? games.find((g) => g.status !== "completed" && hasPlay(g)))
      : undefined;
  const next = match.status === "live" && !live ? games.find((g) => g.status !== "completed") : undefined;

  const listed = [];
  for (const game of games) {
    const name = text(game.map_name)?.toUpperCase() === "TBD" ? null : text(game.map_name);
    const isPlayed = game !== live && (["completed", "in_progress"].includes(game.status) || hasPlay(game));
    // Before the veto every map is "TBD", which is not worth a tile.
    if (!name && !isPlayed && game !== live && game !== next) continue;

    const status = game === live ? "live" : isPlayed ? "played" : match.status === "completed" ? "skipped" : "next";
    const map = { name: name ?? `Map ${game.number}`, status };
    const { team1, team2 } = game.score ?? {};
    if ((status === "live" || status === "played") && Number.isInteger(team1) && Number.isInteger(team2)) {
      map.score = [team1, team2];
    }
    listed.push(map);
  }
  return listed.length ? listed : null;
}

/** `previous` fills in what `match` doesn't say. */
export function contentState(match, previous, now) {
  const start = seconds(match.starts_at) ?? previous?.startsAt ?? null;
  const phase =
    { live: "live", completed: "ended", scheduled: start !== null && start <= now ? "delayed" : "scheduled" }[
      match.status
    ] ?? "unknown";
  const scores = (match.teams ?? []).slice(0, 2).map((team) => team.score);
  // The last score known isn't the final one.
  const known = phase === "ended" ? null : previous;
  const series = scores.length === 2 && scores.every(Number.isInteger) ? scores : known?.series;
  const state = { phase, series, maps: maps(match) ?? known?.maps, startsAt: start, updatedAt: now };
  // The app takes a missing field, and so does JSON: nothing is sent as null.
  return Object.fromEntries(Object.entries(state).filter(([, value]) => value !== null && value !== undefined));
}

/** Whether there is something new to tell, apart from the time. */
export function isSameNews(a, b) {
  const news = (state) => JSON.stringify([state?.phase, state?.series, state?.maps, state?.startsAt]);
  return news(a) === news(b);
}
