"""
Scraper for the vlr.gg match "logs" tab — the 2D replay (``tab=logs``).

Every round of the selected game embeds its replay as JSON in
``div.lg-map[data-map]``: the attacking team, a player roster, and one entry per
kill / spike plant / spike defuse carrying each player's position and facing.
The surrounding DOM adds what the JSON omits: the round result, the per-player
buy (credits, weapon, armour) and the damage source of each kill.

Markup arrived in October 2026 and still carries a "New" badge on vlr.gg, so
every selector here is deliberately narrow and the whole parse degrades to an
empty ``rounds`` list instead of raising.
"""
import json
import logging
import re

from api.scrapers.match_detail.page import get_match_page, is_final
from utils.cache_headers import cap_edge_ttl
from utils.cache_manager import cache_manager
from utils.constants import (
    CACHE_TTL_MATCH_DETAIL,
    CACHE_TTL_MATCH_DETAIL_LIVE,
    MATCH_DETAIL_TAB_FETCH_TIMEOUT,
    VLR_BASE_URL,
)
from utils.error_handling import handle_scraper_errors, upstream_error_payload
from utils.html_parsers import HTMLParser, extract_text_content, parse_html
from utils.http_client import fetch_with_retries, get_http_client
from utils.page_checks import (
    FORUM_THREAD,
    MATCH_HEADER,
    NEWS_ARTICLE,
    has_any,
    reject_page,
    require_anchor,
)
from utils.settled_store import settled_store

logger = logging.getLogger(__name__)

_ARMOR = {
    "no armor": "none",
    "light armor": "light",
    "heavy armor": "heavy",
    "regen shield": "regen",
}

# Shortest first: a replay that may still grow (empty, or the map not over yet)
# is cached briefly; a finished map's replay for the usual match-detail TTL. Once
# verified complete it goes to ``settled_store`` for a day instead.
_LOGS_TTLS = (CACHE_TTL_MATCH_DETAIL_LIVE, CACHE_TTL_MATCH_DETAIL)

_SPIKE_SITE = re.compile(r"Spike (?:planted|defused)\s+([A-C])", re.IGNORECASE)


def _first_played_game_id(html: HTMLParser) -> str | None:
    """Return the first games-nav game ID that is not the aggregate or disabled."""
    for item in html.css(".vm-stats-gamesnav-item"):
        game_id = item.attributes.get("data-game-id") or ""
        if game_id and game_id != "all" and item.attributes.get("data-disabled") != "1":
            return game_id
    return None


def _round_strip(html: HTMLParser) -> dict[str, str]:
    """Map round number -> end reason from the replay round strip titles."""
    reasons: dict[str, str] = {}
    for column in html.css(".js-lg-round"):
        round_no = column.attributes.get("data-round")
        title = column.attributes.get("title") or ""
        if round_no and "," in title:
            reasons[round_no] = title.rsplit(",", 1)[-1].strip()
    return reasons


def _parse_band(html: HTMLParser) -> dict:
    """Read the score band: scores, which team attacks, and the round winner."""
    band = html.css_first(".lg-band")
    if band is None:
        return {"teams": {}, "score": {}, "winner": "", "attacking_side": ""}

    teams: dict[str, dict] = {}
    score: dict[str, int] = {}
    attacking_side = ""
    for side, index in ((".lg-band-team.mod-t1", 1), (".lg-band-team.mod-t2", 2)):
        team = band.css_first(side)
        if team is None:
            continue
        key = f"team{index}"
        name = team.css_first(".lg-band-name")
        tag = team.css_first(".lg-band-tag")
        score_el = team.css_first(".lg-band-score")
        teams[key] = {
            "name": (name.attributes.get("title") or extract_text_content(name)) if name else "",
            "tag": extract_text_content(tag) if tag else "",
        }
        score[key] = _to_int(extract_text_content(score_el) or 0, 0) if score_el else 0
        if "mod-atk" in (team.attributes.get("class") or ""):
            attacking_side = key

    winner = ""
    band_class = band.attributes.get("class") or ""
    if "mod-win-1" in band_class:
        winner = "team1"
    elif "mod-win-2" in band_class:
        winner = "team2"

    return {"teams": teams, "score": score, "winner": winner, "attacking_side": attacking_side}


def _parse_economy(round_el) -> list[dict]:
    """Read each player's buy for the round from the ``lg-mir`` table."""
    economy: list[dict] = []
    for index, team_block in enumerate(round_el.css(".lg-mir-team"), start=1):
        for row in team_block.css(".lg-mir-row"):
            name = row.css_first(".lg-mir-name")
            agent_img = row.css_first("img.lg-agent")
            weapon_img = row.css_first(".lg-kit-gun")
            left = row.css_first(".lg-mir-left")
            spent = row.css_first(".lg-kit-spent")
            shield = row.css_first(".lg-kit-shield")
            no_armor = row.css_first(".lg-noarmor")

            agent = ""
            if agent_img is not None:
                title = agent_img.attributes.get("title") or ""
                agent = title.rsplit("(", 1)[-1].rstrip(")").strip().lower()

            armor = "none"
            if shield is not None:
                armor = _ARMOR.get((shield.attributes.get("title") or "").lower(), "light")
            elif no_armor is None:
                armor = ""

            economy.append(
                {
                    "player": extract_text_content(name),
                    "team": index,
                    "agent": agent,
                    "credits": _as_int(left),
                    "spent": abs(_as_int(spent)),
                    "weapon": (weapon_img.attributes.get("title") or "") if weapon_img is not None else "",
                    "armor": armor,
                }
            )
    return economy


def _as_int(element) -> int:
    """Parse a cell like '50' or '−750' (U+2212 minus) into an int."""
    text = extract_text_content(element) if element is not None else ""
    digits = re.sub(r"[^\d]", "", text)
    return int(digits) if digits else 0


def _to_int(value, default: int | None = None) -> int | None:
    """Parse an int from a replay/JSON value, or return *default* when it is not one."""
    try:
        return int(value)
    except (TypeError, ValueError):
        return default


def _parse_feed(round_el) -> dict[int, dict]:
    """Map event index -> data the replay JSON lacks (damage source, spike site)."""
    feed: dict[int, dict] = {}
    for row in round_el.css(".lg-row"):
        index = row.attributes.get("data-ev")
        if index is None or not index.isdigit():
            continue
        entry: dict[str, str] = {}
        source = row.css_first(".lg-source")
        if source is not None and source.attributes.get("title"):
            entry["source"] = source.attributes["title"]
        site = _SPIKE_SITE.search(extract_text_content(row.css_first(".lg-spike-what")))
        if site:
            entry["site"] = site.group(1).upper()
        feed[int(index)] = entry
    return feed


def _parse_replay(round_el) -> tuple[dict, dict]:
    """Return the round's replay JSON and its player roster, keyed by integer ID."""
    holder = round_el.css_first("div.lg-map[data-map]")
    if holder is None:
        return {}, {}
    try:
        payload = json.loads(holder.attributes.get("data-map") or "{}")
    except json.JSONDecodeError:
        logger.warning("Unparseable lg-map replay payload; skipping round replay")
        return {}, {}
    roster: dict[int, dict] = {}
    for player_id, info in (payload.get("players") or {}).items():
        if not isinstance(info, list) or len(info) < 3:
            continue
        key = _to_int(player_id)
        if key is None:
            continue
        roster[key] = {"team": info[0], "agent": info[1], "name": info[2]}
    return payload, roster


def _xy(pair) -> dict | None:
    if not isinstance(pair, list) or len(pair) < 2:
        return None
    return {"x": pair[0], "y": pair[1]}


def _parse_events(payload: dict, roster: dict[int, dict], feed: dict[int, dict]) -> list[dict]:
    """Normalise the replay events, joining the roster and the DOM feed."""
    events: list[dict] = []
    for index, raw in enumerate(payload.get("events") or []):
        kind = raw.get("type") or ""
        event: dict = {"t": raw.get("t", ""), "type": kind}

        actor = roster.get(_to_int(raw["by"])) if raw.get("by") else None
        if actor:
            event["player"] = actor["name"]
            event["team"] = actor["team"]

        if kind == "kill":
            victim = roster.get(_to_int(raw["vid"])) if raw.get("vid") else None
            event["victim"] = victim["name"] if victim else raw.get("victim", "")
            event["victim_team"] = victim["team"] if victim else None

        for key in ("pos", "from"):
            point = _xy(raw.get(key))
            if point is not None:
                event[key] = point

        positions: list[dict] = []
        for entry in raw.get("locs") or []:
            if not isinstance(entry, list) or len(entry) < 4:
                continue
            player = roster.get(_to_int(entry[0]))
            positions.append(
                {
                    "player": player["name"] if player else str(entry[0]),
                    "team": player["team"] if player else None,
                    "x": entry[1],
                    "y": entry[2],
                    # The 4th value is the player's view direction in degrees
                    # (0-359), not health.
                    "facing": entry[3],
                    # Deprecated: misnamed alias of "facing", kept so existing
                    # clients keep decoding. Do not use; will be removed.
                    "hp": entry[3],
                }
            )
        if positions:
            event["positions"] = positions

        event.update(feed.get(index) or {})
        events.append(event)
    return events


def _parse_round(round_el, reasons: dict[str, str]) -> dict:
    """Assemble one round: result, buy, and replay events."""
    round_no = round_el.attributes.get("data-round") or ""
    band = _parse_band(round_el)
    payload, roster = _parse_replay(round_el)
    return {
        "round": int(round_no) if round_no.isdigit() else None,
        "score": band["score"],
        "winner": band["winner"],
        "attacking_side": band["attacking_side"],
        "end_reason": reasons.get(round_no, ""),
        "economy": _parse_economy(round_el),
        "events": _parse_events(payload, roster, _parse_feed(round_el)),
    }


def _replay_may_grow(html: HTMLParser, rounds: list[dict]) -> bool:
    """True while the game's replay can still change: no rounds yet, or map not over.

    The map is over once the last round's score is decisive (13+ with a
    two-round lead) or the match header reports the match as final.
    """
    if not rounds:
        return True
    scores = list((rounds[-1].get("score") or {}).values())
    if len(scores) == 2:
        high, low = max(scores), min(scores)
        if high >= 13 and high - low >= 2:
            return False
    note = html.css_first(".match-header-vs-note")
    if note is None:
        return True
    status = extract_text_content(note).strip().lower()
    return not any(word in status for word in ("final", "completed"))


def _round_is_complete(entry: dict, number: int, players: set[tuple]) -> bool:
    """True when a round has its result, all ten buys and events that explain it."""
    buys = entry["economy"]
    if (
        entry["round"] != number
        or sum(entry["score"].values()) != number
        or entry["winner"] not in ("team1", "team2")
        or len(buys) != 10
        or {(row["team"], row["player"]) for row in buys} != players
        or not all(row["agent"] and row["weapon"] and row["armor"] for row in buys)
        or not all(
            any(row["credits"] or row["spent"] for row in buys if row["team"] == team)
            for team in (1, 2)
        )
    ):
        return False

    killed = set()
    types = set()
    for event in entry["events"]:
        if not event["t"] or (event.get("team"), event.get("player")) not in players:
            return False
        if event["type"] == "kill":
            victim = (event["victim_team"], event["victim"])
            if victim not in players:
                return False
            killed.add(victim)
        types.add(event["type"])
        # Everyone still alive is placed; a revived player may be as well.
        shown = {(row["team"], row["player"]) for row in event.get("positions", [])}
        if not shown or not players - killed <= shown <= players:
            return False

    reason = entry["end_reason"].casefold()
    if reason == "elimination":
        losers = {row for row in players if row[0] == (2 if entry["winner"] == "team1" else 1)}
        return losers <= killed
    if reason == "spike defused":
        return {"plant", "defuse"} <= types
    if reason == "spike detonated":
        return "plant" in types
    return reason == "time expired" and bool(types)


def _events_are_all_there(round_el, entry: dict) -> bool:
    """True when nothing suggests the round's event list was cut short.

    The page renders every event a second time as a feed row numbered from 0, and
    ``boom`` says after how many events the spike went off.
    """
    count = len(entry["events"])
    numbers = [row.attributes.get("data-ev") for row in round_el.css(".lg-row")]
    if sorted(filter(None, numbers)) != sorted(str(number) for number in range(count)):
        return False
    if entry["end_reason"].casefold() != "spike detonated":
        return True
    boom = _parse_replay(round_el)[0].get("boom")
    return isinstance(boom, int) and boom <= count


def _replay_is_settled(html: HTMLParser, parsed: dict, game_id: str) -> bool:
    """True when the match is over and every round of the game is fully there.

    The page must show the requested game, its map and both teams, and the rounds
    must run from 1 without a gap to a decisive score, played by the same ten
    players throughout.
    """
    active = html.css_first(".vm-stats-game.mod-active")
    if active is None or active.attributes.get("data-game-id") != game_id:
        return False
    rounds = parsed["rounds"]
    if not rounds or not parsed["map"] or not is_final(html):
        return False
    if [bool(team["name"]) for team in parsed["teams"].values()] != [True, True]:
        return False
    scores = list(rounds[-1]["score"].values())
    if len(scores) != 2 or max(scores) < 13 or abs(scores[0] - scores[1]) < 2:
        return False
    players = {(row["team"], row["player"]) for row in rounds[0]["economy"] if row["player"]}
    if sorted(team for team, _ in players) != [1] * 5 + [2] * 5:
        return False
    return len(rounds) == sum(scores) and all(
        _round_is_complete(entry, number, players) and _events_are_all_there(round_el, entry)
        for number, (round_el, entry) in enumerate(
            zip(active.css(".lg-round"), rounds, strict=True), start=1
        )
    )


def parse_logs(html: HTMLParser) -> dict:
    """Parse one game's replay from the logs tab. Returns {"map", "teams", "rounds"}."""
    scope = html.css_first(".vm-stats-game.mod-active") or html
    art = scope.css_first(".lg-map-art")
    art_href = (art.attributes.get("href") or "") if art is not None else ""
    map_slug = ""
    if art_href:
        file_name = art_href.split("?")[0].rsplit("/", 1)[-1]
        map_slug = file_name.rsplit(".", 1)[0]

    reasons = _round_strip(scope)
    rounds = [_parse_round(round_el, reasons) for round_el in scope.css(".lg-round")]
    if not rounds:
        return {"map": map_slug, "teams": {}, "rounds": []}
    return {"map": map_slug, "teams": _parse_band(scope)["teams"], "rounds": rounds}


def _logs_key(match_id: str, game_id: str) -> tuple[str, str, str]:
    return ("match_logs", match_id, game_id)


def _first_game_key(match_id: str) -> tuple[str, str]:
    return ("match_logs_first_game", match_id)


async def _resolve_first_game(match_id: str) -> tuple[str | None, dict | None]:
    """Return ``(first played game ID, None)``, or ``(None, payload)`` without one."""
    key = _first_game_key(match_id)
    result = settled_store.get(*key)
    for ttl in reversed(_LOGS_TTLS):
        result = result or cache_manager.get(ttl, *key)

    async def fetch():
        url = f"{VLR_BASE_URL}/{match_id}/"
        return await fetch_with_retries(url, client=get_http_client()), None

    async def build():
        page = await get_match_page(match_id, fetch, themed=False)
        if page.status_code >= 400:
            return upstream_error_payload(page.status_code, f"match {match_id}")
        html = parse_html(page.light)
        if has_any(html, FORUM_THREAD, NEWS_ARTICLE):
            return upstream_error_payload(404, f"match {match_id}")
        require_anchor(html, "match_logs", MATCH_HEADER)
        found = _first_played_game_id(html)
        if found is None:
            found = {"data": {"status": page.status_code, "segments": []}}
        # Briefly for now; ``vlr_match_logs`` keeps an ID longer once there is a replay.
        cache_manager.set_if_cacheable(CACHE_TTL_MATCH_DETAIL_LIVE, found, *key)
        return found

    if result is None:
        result = await cache_manager.with_stale_fallback(build, *key)
    return (result, None) if isinstance(result, str) else (None, result)


async def _game_logs(match_id: str, game_id: str) -> dict:
    """The replay payload of one game, from the longest-lived cache that has it."""
    cache_key = _logs_key(match_id, game_id)

    def cached_logs():
        settled = settled_store.get(*cache_key)
        if settled is not None:
            return settled
        for ttl in _LOGS_TTLS:
            cached = cache_manager.get(ttl, *cache_key)
            if cached is not None:
                return cached
        return None

    cached = cached_logs()
    if cached is not None:
        return cached

    async def build():
        cached = cached_logs()
        if cached is not None:
            return cached

        tab_resp = await fetch_with_retries(
            f"{VLR_BASE_URL}/{match_id}/?game={game_id}&tab=logs",
            client=get_http_client(),
            timeout=MATCH_DETAIL_TAB_FETCH_TIMEOUT,
        )
        if tab_resp.status_code >= 400:
            return upstream_error_payload(tab_resp.status_code, f"match logs {match_id}")

        html = parse_html(tab_resp.text)
        if has_any(html, FORUM_THREAD, NEWS_ARTICLE):
            return upstream_error_payload(404, f"match logs {match_id}")
        require_anchor(html, "match_logs", MATCH_HEADER)
        # A map without a replay says so (.lg-empty) or loads it later. The other
        # maps' blocks are on the page too, so only the requested one counts.
        game = html.css_first(".vm-stats-game.mod-active")
        if game is None:
            # vlr.gg activates no block for a game of another match.
            listed = {
                item.attributes.get("data-game-id")
                for item in html.css(".vm-stats-gamesnav-item[data-game-id]")
            }
            if listed and game_id not in listed:
                return upstream_error_payload(404, f"match logs {match_id}")
            reject_page("match_logs", ".vm-stats-game.mod-active")
        if "js-lg-lazy" not in (game.attributes.get("class") or ""):
            require_anchor(game, "match_logs", ".lg-round", ".lg-empty")
        parsed = parse_logs(html)
        segment = {
            "match_id": match_id,
            "game_id": game_id,
            "map": parsed["map"],
            "teams": parsed["teams"],
            "rounds": parsed["rounds"],
        }
        data = {"data": {"status": tab_resp.status_code, "segments": [segment]}}
        if _replay_is_settled(html, parsed, game_id) and settled_store.set(
            data, *cache_key
        ):
            return data
        ttl = (
            CACHE_TTL_MATCH_DETAIL_LIVE
            if _replay_may_grow(html, parsed["rounds"])
            else CACHE_TTL_MATCH_DETAIL
        )
        cache_manager.set_if_cacheable(ttl, data, *cache_key)
        return data

    return await cache_manager.with_stale_fallback(
        lambda: cache_manager.coalesce_async(f"match_logs:{match_id}:{game_id}", build),
        *cache_key,
    )


@handle_scraper_errors
async def vlr_match_logs(match_id: str, game_id: str | None = None) -> dict:
    """
    Scrape the 2D replay ("logs" tab) of one game of a match.

    A replay verified complete is kept for a day, here and at the edge; one that
    may still change for 30 s, or 5 minutes once its map is over.

    Args:
        match_id: Numeric VLR.GG match ID.
        game_id: Optional numeric game ID. When omitted, the first played map of
            the match is used, and its cached replay if there is one.

    Returns:
        ``{"data": {"status": int, "segments": [segment]}}`` where the segment is
        ``{match_id, game_id, map, teams, rounds}`` and each round carries its
        result, per-player buy and replay events. A game without replay data (for
        example a map that was never played) returns an empty ``rounds`` list.
    """
    resolved = game_id
    if resolved is None:
        resolved, unavailable = await _resolve_first_game(match_id)
        if resolved is None:
            cap_edge_ttl(CACHE_TTL_MATCH_DETAIL_LIVE)
            return unavailable

    data = await _game_logs(match_id, resolved)
    settled = _logs_key(match_id, resolved) in settled_store
    if not settled:
        ttl = cache_manager.cached_ttl(data, _LOGS_TTLS, *_logs_key(match_id, resolved))
        cap_edge_ttl(ttl or CACHE_TTL_MATCH_DETAIL_LIVE)

    if game_id is None:
        # Once its first map has a replay, a match's first game stays the same.
        key = _first_game_key(match_id)
        if settled:
            if key not in settled_store:
                settled_store.set(resolved, *key)
        elif any(segment["rounds"] for segment in data["data"]["segments"]):
            if cache_manager.get(CACHE_TTL_MATCH_DETAIL, *key) is None:
                cache_manager.set(CACHE_TTL_MATCH_DETAIL, resolved, *key)
    return data
