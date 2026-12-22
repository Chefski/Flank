"""
Main match detail scraper orchestrator.

Fetches the base match page, extracts game IDs, and concurrently
fetches performance and economy tabs for enriched per-map data.
"""
import asyncio
import copy
import logging
import math

from utils.cache_headers import cap_edge_ttl
from utils.cache_manager import cache_manager
from utils.constants import (
    CACHE_TTL_MATCH_DETAIL,
    CACHE_TTL_MATCH_DETAIL_FINAL,
    CACHE_TTL_MATCH_DETAIL_LIVE,
    MATCH_DETAIL_TAB_FETCH_CONCURRENCY,
    MATCH_DETAIL_TAB_FETCH_TIMEOUT,
    STALE_FALLBACK_TTL,
    VLR_BASE_URL,
)
from utils.error_handling import handle_scraper_errors, upstream_error_payload
from utils.html_parsers import HTMLParser, add_image_variants, parse_html
from utils.http_client import fetch_theme_variants, fetch_with_retries, get_http_client
from utils.page_checks import FORUM_THREAD, MATCH_HEADER, NEWS_ARTICLE, has_any, require_anchor
from utils.settled_store import settled_store
from utils.shared_pages import shared_pages
from utils.structured_log import log_event
from utils.team_logos import team_logo_store

from .page import get_match_page, is_final
from .parsers import (
    _is_live,
    _parse_advanced_stats,
    _parse_economy,
    _parse_event_info,
    _parse_head_to_head,
    _parse_kill_matrix,
    _parse_maps,
    _parse_match_header,
    _parse_streams_vods,
    _parse_teams,
)

logger = logging.getLogger(__name__)

# Every TTL a match detail may be cached under, checked shortest first.
_MATCH_DETAIL_TTLS = (
    CACHE_TTL_MATCH_DETAIL_LIVE,
    CACHE_TTL_MATCH_DETAIL,
    CACHE_TTL_MATCH_DETAIL_FINAL,
)


# Tabs of a map that has finished while its match has not, or that could not be
# verified complete, are reused for this long, so a live match only re-fetches
# the tabs of the map still being played. Verified ones go to ``settled_store``.
CACHE_TTL_FINISHED_MAP_TAB = CACHE_TTL_MATCH_DETAIL_FINAL


def _deadline_key(detail_key: tuple) -> tuple:
    """Where the time a cached detail stops being fresh is kept."""
    return ("fresh_until", *detail_key)


def _good_since_key(detail_key: tuple) -> tuple:
    """Where the time a last good detail was scraped is kept."""
    return ("good_since", *detail_key)


def _tab_cache_key(match_id: str, game_id: str, tab: str) -> tuple:
    return ("match_detail_tab", match_id, game_id, tab)


def _parse_tab(tab: str, tab_html: HTMLParser):
    if tab == "performance":
        return {
            "kill_matrix": _parse_kill_matrix(tab_html),
            "advanced_stats": _parse_advanced_stats(tab_html),
        }
    return _parse_economy(tab_html)


def _tab_has_data(tab: str, parsed) -> bool:
    if tab == "performance":
        return bool(parsed["kill_matrix"] or parsed["advanced_stats"])
    return bool(parsed)


def _performance_is_complete(parsed: dict, map_data: dict) -> bool:
    """True when the kill matrix adds up to the scoreboard for all ten players."""
    scoreboard = {name: player.get("kills") for name, player in _player_lookup(map_data).items()}
    totals: dict[str, int] = {}
    pairs = {
        (row["player"].casefold(), matchup["opponent"].casefold())
        for row in parsed["kill_matrix"]
        for matchup in row["matchups"]
    }
    # Five players, each against the same five opponents.
    if len(pairs) != 25 or len({a for a, _ in pairs}) != 5 or len({b for _, b in pairs}) != 5:
        return False
    for row in parsed["kill_matrix"]:
        for matchup in row["matchups"]:
            # A row holds one team's kills; the deaths are the other team's kills.
            for name, value in (
                (row["player"], matchup["kills"]),
                (matchup["opponent"], matchup["deaths"]),
            ):
                if not value.isdigit():
                    return False
                totals[name.casefold()] = totals.get(name.casefold(), 0) + int(value)
    rated = {
        row["player"].casefold()
        for row in parsed["advanced_stats"]
        if all(str(row.get(label, "")).isdigit() for label in ("ECON", "PL", "DE"))
    }
    return (
        len(scoreboard) == 10
        and {name: str(total) for name, total in totals.items()} == scoreboard
        and rated == set(scoreboard)
    )


def _economy_is_complete(rows: list[dict], map_data: dict) -> bool:
    """True when the buy table accounts for every round of the map.

    Each round is one of the two pistols, a conversion, a bonus or a buy against
    a buy. The first three are listed for the team that earned the attempt, the
    buys for both teams.
    """
    if len(rows) != 2:
        return False

    def tally(value: str) -> tuple[int, int]:
        won, _, played = value.partition("/")
        return (int(won), int(played)) if won.isdigit() and played.isdigit() else (0, 0)

    try:
        rounds = sum(int(value) for value in map_data["score"].values())
    except (TypeError, ValueError):
        return False
    pistols = [tally(row.get("Pistol", "")) for row in rows]
    if [played for _, played in pistols] != [2, 2] or sum(won for won, _ in pistols) != 2:
        return False
    earned = sum(tally(row.get(label, ""))[1] for row in rows for label in ("Conv.", "Bonus"))
    return all(
        2 + earned + sum(tally(value)[1] for key, value in row.items() if ": vs. " in key) == rounds
        for row in rows
    )


def _tab_is_settled(tab: str, tab_html: HTMLParser, parsed, map_data: dict) -> bool:
    """True when a finished map's tab is complete and its match is over.

    The tab page must show the requested game under a final header, and its
    figures must agree with the map's scoreboard on the match page.
    """
    active = tab_html.css_first(".vm-stats-game.mod-active")
    if active is None or active.attributes.get("data-game-id") != map_data["game_id"]:
        return False
    if not is_final(tab_html):
        return False
    check = _performance_is_complete if tab == "performance" else _economy_is_complete
    return check(parsed, map_data)


def _reusable_tab(match_id: str, game_id: str, tab: str):
    """An own copy of a finished map's parsed tab, or None if it must be fetched."""
    key = _tab_cache_key(match_id, game_id, tab)
    settled = settled_store.get(*key)
    if settled is not None:
        return settled
    # Enrichment mutates rows; keep the cached copy clean.
    return copy.deepcopy(cache_manager.get(CACHE_TTL_FINISHED_MAP_TAB, *key))


def _keep_tab(match_id: str, map_data: dict, tab: str, tab_html: HTMLParser, parsed) -> None:
    """Remember a finished map's parsed tab for as long as it can be trusted."""
    key = _tab_cache_key(match_id, map_data["game_id"], tab)
    if _tab_is_settled(tab, tab_html, parsed, map_data) and settled_store.set(parsed, *key):
        return
    if _tab_has_data(tab, parsed):
        cache_manager.set(CACHE_TTL_FINISHED_MAP_TAB, copy.deepcopy(parsed), *key)


def _without_tabs(detail: dict) -> dict:
    """The light payload contained in a full one, as an independent copy."""
    segment = detail["data"]["segments"][0]
    game_ids = [entry["game_id"] for entry in segment["economy_by_map"]]
    light = {
        **segment,
        "maps": [
            {**game, "performance": {"kill_matrix": [], "advanced_stats": []}, "economy": []}
            for game in segment["maps"]
        ],
        "performance": {
            "kill_matrix": [],
            "advanced_stats": [],
            "by_map": [
                {"game_id": game_id, "kill_matrix": [], "advanced_stats": []}
                for game_id in game_ids
            ],
        },
        "economy": [],
        "economy_by_map": [{"game_id": game_id, "rows": []} for game_id in game_ids],
    }
    return copy.deepcopy({"data": {**detail["data"], "segments": [light]}})


def _extract_game_ids(html: HTMLParser) -> list[str]:
    """Return playable data-game-id values from the stats nav."""
    game_ids: list[str] = []
    for item in html.css(".vm-stats-gamesnav-item"):
        gid = item.attributes.get("data-game-id", "")
        if (
            gid
            and gid != "all"
            and item.attributes.get("data-disabled", "0") != "1"
        ):
            game_ids.append(gid)
    return game_ids


def _player_lookup(map_data: dict) -> dict[str, dict]:
    players = [
        player
        for side in ("team1", "team2")
        for player in map_data.get("players", {}).get(side, [])
    ]
    return {
        player.get("name", "").casefold(): player
        for player in players
        if player.get("name")
    }


def _enrich_performance_identities(performance: dict, map_data: dict) -> None:
    lookup = _player_lookup(map_data)
    for row in performance.get("kill_matrix", []):
        player = lookup.get(row.get("player", "").casefold(), {})
        row["player_id"] = player.get("player_id", "")
        row["player_url"] = player.get("player_url", "")
        for matchup in row.get("matchups", []):
            opponent = lookup.get(matchup.get("opponent", "").casefold(), {})
            matchup["opponent_id"] = opponent.get("player_id", "")
            matchup["opponent_url"] = opponent.get("player_url", "")

    for row in performance.get("advanced_stats", []):
        player = lookup.get(row.get("player", "").casefold(), {})
        row["player_id"] = player.get("player_id", "")
        row["player_url"] = player.get("player_url", "")


def _enrich_economy_identities(
    rows: list[dict],
    teams: list[dict],
    map_data: dict,
) -> None:
    lookup = {
        value.casefold(): team
        for team in teams
        for value in (team.get("name", ""), team.get("tag", ""))
        if value
    }
    for index, side in enumerate(("team1", "team2")):
        players = map_data.get("players", {}).get(side, [])
        if index < len(teams) and players:
            team_tag = players[0].get("team_tag", "")
            if team_tag:
                lookup[team_tag.casefold()] = teams[index]
    for row in rows:
        team = lookup.get(row.get("Team", "").casefold(), {})
        row["team_id"] = team.get("id", "")


async def _fetch_game_tab_html(
    client,
    base_url: str,
    game_id: str,
    tab: str,
    timeout: int = MATCH_DETAIL_TAB_FETCH_TIMEOUT,
) -> tuple[str, str, "HTMLParser | None"]:
    """Fetch one game-tab page and return parsed HTML when available."""
    url = f"{base_url}/?game={game_id}&tab={tab}"
    try:
        resp = await fetch_with_retries(url, client=client, timeout=timeout)
        if resp.status_code >= 400:
            logger.warning(
                "Failed to fetch a %s tab: upstream status %d", tab, resp.status_code
            )
            return game_id, tab, None
        tab_html = parse_html(resp.text)
        if not has_any(tab_html, MATCH_HEADER):
            log_event("missing_anchor", page=f"match_detail_{tab}", anchor=MATCH_HEADER)
            return game_id, tab, None
        return game_id, tab, tab_html
    except Exception as exc:
        logger.warning("Failed to fetch a %s tab: %s", tab, type(exc).__name__)
        return game_id, tab, None


@handle_scraper_errors
async def vlr_match_detail(match_id: str, light: bool = False) -> dict:
    """
    Scrape a single VLR.GG match page and return structured match data.

    Reads the base page (shared with live scores and logo enrichment), then
    concurrently fetches the performance and economy tabs for every started
    game. Tabs of a finished map are reused: for a day once the match is over and
    they are verified complete, for up to an hour otherwise. Cache TTL is 30 s
    for live matches (less when the page was reused), 1 h for final ones, so VODs
    still appear, and 300 s otherwise. A payload missing any tab (fetch failed,
    host cooling down) is cached for 30 s at most, at the edge too, and never
    replaces a complete last-good payload. With ``light`` the per-map tabs are
    skipped (upcoming matches have no stats yet), leaving header, teams, maps
    and head-to-head at roughly one request instead of one per game per tab;
    a cached full detail of a live or final match answers it without any.
    """
    base_url = f"{VLR_BASE_URL}/{match_id}"
    cache_key = ("match_detail", match_id, bool(light))

    full_key = ("match_detail", match_id, False)

    def remaining(key, ttl) -> float:
        """Seconds the detail in the ``ttl`` cache is still fresh for."""
        deadline = cache_manager.get(ttl, *_deadline_key(key))
        return 0.0 if deadline is None else deadline - shared_pages.now()

    def cached_detail(key=cache_key, ttls=_MATCH_DETAIL_TTLS):
        for ttl in ttls:
            cached = cache_manager.get(ttl, *key)
            if cached is None:
                continue
            if ttl == CACHE_TTL_MATCH_DETAIL_LIVE and remaining(key, ttl) <= 0:
                continue
            return cached
        return None

    def respond(result):
        # The edge never keeps a payload longer than this process does (a
        # partial final match sits in the 30 s cache, not the 1 h one), and a
        # live one only for what is left of its 30 s.
        ttl = cache_manager.cached_ttl(result, _MATCH_DETAIL_TTLS, *cache_key)
        if ttl == CACHE_TTL_MATCH_DETAIL_LIVE:
            cap_edge_ttl(math.ceil(remaining(cache_key, ttl)))
        elif ttl is not None and ttl < CACHE_TTL_MATCH_DETAIL_FINAL:
            cap_edge_ttl(ttl)
        return result

    cached = cached_detail()
    if cached is not None:
        return respond(cached)
    if light:
        # Not from a scheduled one: it may have gone live since, and has no tabs
        # to save, so a light request reads the (shared) match page itself.
        for ttl in (CACHE_TTL_MATCH_DETAIL_LIVE, CACHE_TTL_MATCH_DETAIL_FINAL):
            full = cached_detail(full_key, (ttl,))
            if full is not None:
                cap_edge_ttl(math.ceil(remaining(full_key, ttl)))
                return _without_tabs(full)

    async def build():
        cached = cached_detail()
        if cached is not None:
            return cached

        client = get_http_client()

        async def fetch():
            return await fetch_theme_variants(base_url, client=client)

        page = await get_match_page(match_id, fetch)
        http_status = page.status_code
        if http_status >= 400:
            return upstream_error_payload(http_status, f"match detail {match_id}")

        base_html = parse_html(page.light)
        if has_any(base_html, FORUM_THREAD, NEWS_ARTICLE):
            return upstream_error_payload(404, f"match detail {match_id}")
        require_anchor(base_html, "match_detail", MATCH_HEADER)
        dark_html = parse_html(page.dark)

        event_info = _parse_event_info(base_html)
        add_image_variants(event_info, _parse_event_info(dark_html))
        header_info = _parse_match_header(base_html)
        teams = _parse_teams(base_html)
        dark_teams = _parse_teams(dark_html)
        dark_teams_by_id = {team["id"]: team for team in dark_teams if team["id"]}
        for index, team in enumerate(teams):
            dark_team = dark_teams_by_id.get(team["id"])
            if dark_team is None and index < len(dark_teams):
                dark_team = dark_teams[index]
            add_image_variants(team, dark_team)
        team_logo_store.record_match(match_id, teams)
        streams, vods = _parse_streams_vods(base_html)
        maps = _parse_maps(base_html, teams)
        h2h = _parse_head_to_head(base_html, teams)

        all_game_ids = _extract_game_ids(base_html)
        maps_by_id = {game["game_id"]: game for game in maps}
        map_statuses = {game_id: game["status"] for game_id, game in maps_by_id.items()}
        game_ids = [
            game_id
            for game_id in all_game_ids
            if map_statuses.get(game_id, "in_progress") != "scheduled"
        ]
        first_game_id = game_ids[0] if game_ids else None

        performance_by_game: dict[str, dict] = {}
        economy_by_game: dict[str, list[dict]] = {}
        failed_tabs: list[tuple[str, str]] = []

        if game_ids and not light:
            tab_fetch_semaphore = asyncio.Semaphore(MATCH_DETAIL_TAB_FETCH_CONCURRENCY)

            async def fetch_tab(game_id: str, tab: str):
                async with tab_fetch_semaphore:
                    return await _fetch_game_tab_html(
                        client,
                        base_url,
                        game_id,
                        tab,
                        timeout=MATCH_DETAIL_TAB_FETCH_TIMEOUT,
                    )

            parsed_tabs: dict[tuple[str, str], object] = {}
            to_fetch: list[tuple[str, str]] = []
            for game_id in game_ids:
                for tab in ("performance", "economy"):
                    reused = None
                    if map_statuses.get(game_id) == "completed":
                        reused = _reusable_tab(match_id, game_id, tab)
                    if reused is not None:
                        parsed_tabs[(game_id, tab)] = reused
                    else:
                        to_fetch.append((game_id, tab))

            tab_results = await asyncio.gather(
                *[fetch_tab(game_id, tab) for game_id, tab in to_fetch]
            )

            for game_id, tab, tab_html in tab_results:
                if tab_html is None:
                    failed_tabs.append((game_id, tab))
                    continue
                parsed = _parse_tab(tab, tab_html)
                parsed_tabs[(game_id, tab)] = parsed
                if map_statuses.get(game_id) == "completed":
                    _keep_tab(match_id, maps_by_id[game_id], tab, tab_html, parsed)

            for (game_id, tab), parsed in parsed_tabs.items():
                if tab == "performance":
                    performance_by_game[game_id] = parsed
                else:
                    economy_by_game[game_id] = parsed

        for map_data in maps:
            game_id = map_data["game_id"]
            map_data["game_url"] = (
                f"{base_url}/?game={game_id}&tab=overview" if game_id else ""
            )
            performance = performance_by_game.get(
                game_id, {"kill_matrix": [], "advanced_stats": []}
            )
            economy = economy_by_game.get(game_id, [])
            _enrich_performance_identities(performance, map_data)
            _enrich_economy_identities(economy, teams, map_data)
            map_data["performance"] = performance
            map_data["economy"] = economy

        first_game_performance = performance_by_game.get(
            first_game_id or "", {"kill_matrix": [], "advanced_stats": []}
        )
        first_game_economy = economy_by_game.get(first_game_id or "", [])

        stats = base_html.css_first(".vm-stats")
        segment = {
            "match_id": match_id,
            "url": base_url,
            "stats_match_id": stats.attributes.get("data-match-id", "") if stats else "",
            "event": event_info,
            "date": header_info["date"],
            "utc_timestamp": header_info["utc_timestamp"],
            "scheduled_at": header_info["scheduled_at"],
            "patch": header_info["patch"],
            "map_vetos": header_info["map_vetos"],
            "notes": header_info["notes"],
            "status": header_info["status"],
            "format": header_info["format"],
            "teams": teams,
            "streams": streams,
            "vods": vods,
            "maps": maps,
            "head_to_head": h2h,
            "performance": {
                "kill_matrix": first_game_performance["kill_matrix"],
                "advanced_stats": first_game_performance["advanced_stats"],
                "by_map": [
                    {
                        "game_id": game_id,
                        **performance_by_game.get(
                            game_id,
                            {"kill_matrix": [], "advanced_stats": []},
                        ),
                    }
                    for game_id in all_game_ids
                ],
            },
            "economy": first_game_economy,
            "economy_by_map": [
                {"game_id": game_id, "rows": economy_by_game.get(game_id, [])}
                for game_id in all_game_ids
            ],
        }

        data = {"data": {"status": http_status, "segments": [segment]}}

        if _is_live(base_html):
            ttl = CACHE_TTL_MATCH_DETAIL_LIVE
        elif is_final(base_html):
            ttl = CACHE_TTL_MATCH_DETAIL_FINAL
        else:
            ttl = CACHE_TTL_MATCH_DETAIL
        if failed_tabs:
            ttl = min(ttl, CACHE_TTL_MATCH_DETAIL_LIVE)
        # Live data ages from when its page was fetched, whether that page was
        # reused or its tabs took a while.
        now = shared_pages.now()
        fresh_from = page.fetched_at if _is_live(base_html) else now
        cache_manager.set(ttl, fresh_from + ttl, *_deadline_key(cache_key))
        if _is_live(base_html) or is_final(base_html):
            # Neither view may go on saying the match is still scheduled.
            for key in (("match_detail", match_id, True), full_key):
                cache_manager.invalidate(CACHE_TTL_MATCH_DETAIL, *key)
        if failed_tabs:
            logger.warning(
                "A match detail is missing %d tab(s); caching it briefly", len(failed_tabs)
            )
            cache_manager.set_partial_if_cacheable(ttl, data, *cache_key)
        else:
            cache_manager.set_if_cacheable(ttl, data, *cache_key)
        if cache_manager.last_good(*cache_key) is data:
            cache_manager.set(STALE_FALLBACK_TTL, now, *_good_since_key(cache_key))

        return data

    # The last good full detail contains a light one, which may be the newer or
    # the only one there is.
    fallback_key = cache_key
    if light:
        fallback_key = max(
            (cache_key, full_key),
            key=lambda key: cache_manager.get(STALE_FALLBACK_TTL, *_good_since_key(key)) or 0,
        )
    result = await cache_manager.with_stale_fallback(
        lambda: cache_manager.coalesce_async(f"match_detail:{match_id}:{bool(light)}", build),
        *fallback_key,
    )
    if light and result is cache_manager.last_good(*full_key):
        return _without_tabs(result)
    return respond(result)
