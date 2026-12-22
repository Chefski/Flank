"""How many requests reach vlr.gg, and how old shared or long-lived data may get.

A fake HTTP client sits below every scraper, so these tests count what would
really be sent, and one clock drives every in-process cache.
"""
import asyncio
import copy
import json
from functools import partial

import httpx
import pytest
from cachetools import TTLCache
from fastapi import HTTPException

from api import team_logo_enrichment
from api.scrapers.events import vlr_events
from api.scrapers.match_detail import vlr_match_detail
from api.scrapers.match_logs import vlr_match_logs
from api.scrapers.matches import vlr_live_score, vlr_upcoming_matches
from api.scrapers.teams import vlr_team, vlr_team_roster, vlr_team_schedule
from utils import http_client
from utils.cache_headers import _edge_hints
from utils.cache_manager import cache_manager
from utils.constants import CACHE_TTL_MATCH_DETAIL, CACHE_TTL_MATCH_DETAIL_LIVE
from utils.html_parsers import parse_html
from utils.settled_store import settled_store
from utils.shared_pages import shared_pages
from utils.team_logos import TeamLogoStore

# conftest replaces this with an offline stub for every test.
_real_fetch_match_logos = team_logo_enrichment.fetch_match_logos

BASE = "https://www.vlr.gg"
HOUR = 3600
LIGHT = ("61da5f0488060", "632be7626d6d9")
DARK = ("61da5f0a88060", "632be7646d6d9")


class Clock:
    def __init__(self):
        self.now = 1000.0

    def __call__(self):
        return self.now


class Upstream:
    """Stands in for the shared httpx client and records every request."""

    is_closed = False

    def __init__(self):
        self.pages: dict[str, object] = {}
        self.sent: list[str] = []

    async def get(self, url, timeout=None, headers=None):
        self.sent.append(url)
        await asyncio.sleep(0)
        page = self.pages[url]
        dark = "dark_mode%22%3A1" in (headers or {}).get("Cookie", "")
        if callable(page):
            page = page()
        if isinstance(page, Exception):
            raise page
        if isinstance(page, int):
            return httpx.Response(page, text="x" * 200)
        if dark:
            for light_id, dark_id in zip(LIGHT, DARK, strict=True):
                page = page.replace(light_id, dark_id)
        return httpx.Response(200, text=page)

    def take(self) -> list[str]:
        """The requests sent since the last call."""
        sent, self.sent = self.sent, []
        return sent


@pytest.fixture
def clock(monkeypatch):
    clock = Clock()
    cache_manager.clear_all()
    cache_manager._caches.clear()
    monkeypatch.setattr("utils.cache_manager.TTLCache", partial(TTLCache, timer=clock))
    shared_pages.__init__(timer=clock)
    settled_store.__init__(timer=clock)
    yield clock
    shared_pages.__init__()
    settled_store.__init__()
    cache_manager._caches.clear()
    cache_manager.clear_all()


@pytest.fixture
def upstream(monkeypatch, clock):
    upstream = Upstream()
    monkeypatch.setattr(http_client, "_client", upstream)
    http_client.circuit_breaker.reset()
    yield upstream
    http_client.circuit_breaker.reset()


async def _with_hints(coroutine):
    hints: dict = {}
    token = _edge_hints.set(hints)
    try:
        return await coroutine, hints
    finally:
        _edge_hints.reset(token)


# --- fixtures ----------------------------------------------------------------


def _header(status, logos=LIGHT, names=("Alpha", "Bravo")):
    def link(slot):
        name, logo = names[slot - 1], logos[slot - 1]
        img = f'<img src="//owcdn.net/img/{logo}.png">' if logo else ""
        return (
            f'<a class="match-header-link mod-{slot}" href="/team/{slot}00/x">'
            f'<div class="match-header-link-name mod-{slot}"><div>{name}</div></div>{img}</a>'
        )

    return (
        f'<div class="match-header-vs">{link(1)}'
        f'<div class="match-header-vs-note">{status}</div>{link(2)}</div>'
    )


TEAM_A = [f"p{n}" for n in range(5)]
TEAM_B = [f"v{n}" for n in range(5)]


def _scoreboard(players):
    # Every player has three kills on each of five opponents.
    rows = "".join(
        f'<tr><td class="mod-player"><div class="text-of">{name}</div></td><td></td><td>1.0</td>'
        "<td>200</td><td>15</td><td>15</td></tr>"
        for name in players
    )
    return f'<table class="wf-table-inset mod-overview"><tbody>{rows}</tbody></table>'


def match_page(status="final", maps=5, scores=(13, 7), extra="", **header):
    nav = "".join(
        f'<div class="vm-stats-gamesnav-item" data-game-id="{n}"></div>' for n in range(1, maps + 1)
    )
    games = "".join(
        f'<div class="vm-stats-game" data-game-id="{n}"><div class="vm-stats-game-header">'
        f'<div class="map">Ascent</div>'
        f'<div class="team"><div class="score">{scores[0]}</div></div>'
        f'<div class="team"><div class="score">{scores[1]}</div></div></div>'
        f"{_scoreboard(TEAM_A)}{_scoreboard(TEAM_B)}</div>"
        for n in range(1, maps + 1)
    )
    return f"<html>{_header(status, **header)}{nav}{games}{extra}</html>"


def performance_tab(game, status="final", active=None, kills="3", econ="50"):
    heads = "".join(f"<th>{name}</th>" for name in TEAM_B)
    cell = f'<td><div class="stats-sq">{kills}</div><div class="stats-sq">3</div></td>'
    matrix = "".join(f"<tr><td>{name}</td>{cell * 5}</tr>" for name in TEAM_A)
    stats = "".join(
        f"<tr><td>{name}</td><td></td><td>{econ}</td><td>0</td><td>1</td></tr>"
        for name in TEAM_A + TEAM_B
    )
    return (
        f'<html>{_header(status)}<div class="vm-stats-game mod-active" data-game-id="{active or game}">'
        f'<table class="wf-table-inset mod-matrix mod-normal"><thead><tr><th></th>{heads}</tr></thead>'
        f"<tbody>{matrix}</tbody></table>"
        '<table class="wf-table-inset mod-adv-stats"><thead><tr><th></th><th>2K</th><th>ECON</th>'
        f"<th>PL</th><th>DE</th></tr></thead><tbody>{stats}</tbody></table></div></html>"
    )


def economy_tab(game, status="final", bonus="0/1", buys="7/14"):
    # 20 rounds: two pistols, a conversion and a bonus for each team, 14 buys.
    def cell(value):
        return f'<td><div class="ecm-score">{value}</div></td>' if value else "<td></td>"

    first = "".join(
        f'<tr><th class="ecm-team-th">{team}</th>{cell("1/2")}{cell("1/1")}{cell(bonus)}</tr>'
        for team in ("Alpha", "Bravo")
    )
    return (
        f'<html>{_header(status)}<div class="vm-stats-game mod-active" data-game-id="{game}">'
        "<table class=\"ecm\"><tr><th></th><th>Pistol</th><th>Conv.</th><th>Bonus</th></tr>"
        f'{first}</table><table class="ecm"><tr><th class="ecm-gt">On Full buy</th></tr>'
        f"<tr>{cell(buys)}</tr><tr>{cell(buys)}</tr>"
        '<tr><th class="ecm-foot">vs. Full</th></tr></table></div></html>'
    )


def logs_tab(
    game, status="final", score=(13, 7), map_name="abyss", reason="Elimination",
    broken_round=0, players=5, weapon="Vandal", kills=5, placed=10, actor=None, ghost=False,
    boom=None, feed_rows=None,
):
    """A replay in which every round ends with the losing team eliminated.

    The arguments after ``broken_round`` apply to that round only (0: every round).
    """
    won = [0, 0]
    strip, rounds = [], []
    roster = {str(n): [1, "sage", TEAM_A[n]] for n in range(5)}
    roster |= {str(n + 5): [2, "jett", TEAM_B[n]] for n in range(5)}
    for number in range(1, sum(score) + 1):
        side = 1 if won[1] < score[1] else 0
        won[side] += 1
        broken = broken_round in (0, number)
        losers = range(5, 10) if side == 0 else range(5)
        winner = 0 if side == 0 else 5
        events, alive = [], list(range(10))
        detonated = broken and boom is not None
        if detonated:
            events.append({
                "t": "0:05", "type": "plant", "by": str(winner),
                "locs": [[n, 1.0, 2.0, 90] for n in alive],
            })
        for victim in list(losers)[: kills if broken else 5]:
            alive.remove(victim)
            shown = alive[: placed if broken else 10]
            if broken and ghost:
                shown[-1] = victim  # the dead player in place of a living one
            by = actor if broken and actor is not None else str(winner)
            events.append({
                "t": "0:07", "type": "kill", "by": by, "vid": str(victim),
                "locs": [[n, 1.0, 2.0, 90] for n in shown],
            })
        buys = "".join(
            '<div class="lg-mir-team">'
            + "".join(
                f'<div class="lg-mir-row"><span class="lg-mir-name">{team[n % (players if broken else 5)]}</span>'
                '<img class="lg-agent" title="p (Sage)"><span class="lg-mir-left">50</span>'
                '<img class="lg-kit-shield" title="heavy armor">'
                f'<img class="lg-kit-gun" title="{weapon if broken else "Vandal"}"></div>'
                for n in range(5)
            )
            + "</div>"
            for team in (TEAM_A, TEAM_B)
        )
        band = "".join(
            f'<span class="lg-band-team mod-t{slot}"><span class="lg-band-name">T{slot}</span>'
            f'<span class="lg-band-score">{won[slot - 1]}</span></span>'
            for slot in (1, 2)
        )
        strip.append(
            f'<div class="js-lg-round" data-round="{number}" title="Round {number}: 1-0, '
            f'{"Spike detonated" if detonated else reason}"></div>'
        )
        replay = json.dumps({"players": roster, "events": events, "boom": boom if detonated else None})
        shown_rows = feed_rows if broken and feed_rows is not None else range(len(events))
        feed = "".join(f'<div class="lg-row" data-ev="{n}"></div>' for n in shown_rows)
        rounds.append(
            f'<div class="lg-round" data-round="{number}"><div class="lg-band mod-win-{side + 1}">'
            f"{band}</div>{buys}<div class='lg-map' data-map='{replay}'></div>{feed}</div>"
        )
    art = f'<svg><image class="lg-map-art" href="/minimap/{map_name}.png"></image></svg>' if map_name else ""
    return (
        f'<html>{_header(status)}<div class="vm-stats-game mod-active" data-game-id="{game}">'
        f"{''.join(strip)}{art}{''.join(rounds)}</div></html>"
    )


def home_page(*match_ids, score="1"):
    live = "".join(
        f'<a class="wf-module-item" href="/{match_id}/x"><div class="h-match-eta mod-live">LIVE</div>'
        f'<div class="h-match-team"><div class="h-match-team-name">Alpha</div>'
        f'<div class="h-match-team-score">{score}</div></div>'
        f'<div class="h-match-team"><div class="h-match-team-name">Bravo</div></div></a>'
        for match_id in match_ids
    )
    return (
        f'<html><div class="js-home-matches-upcoming">{live}</div>'
        '<div class="js-home-events"><h1 class="wf-label mod-sidebar">upcoming events</h1></div></html>'
    )


def serve_match(upstream, match_id, status="final", maps=5, **page):
    upstream.pages[f"{BASE}/{match_id}"] = match_page(status, maps, **page)
    upstream.pages[f"{BASE}/{match_id}/"] = upstream.pages[f"{BASE}/{match_id}"]
    upstream.pages[f"{BASE}/{match_id}/x"] = upstream.pages[f"{BASE}/{match_id}"]
    for game in range(1, maps + 1):
        url = f"{BASE}/{match_id}/?game={game}&tab="
        upstream.pages[url + "performance"] = performance_tab(game, status)
        upstream.pages[url + "economy"] = economy_tab(game, status)
        upstream.pages[url + "logs"] = logs_tab(game, status)


# --- the four audited journeys -------------------------------------------------


@pytest.mark.anyio
async def test_light_then_full_detail_requests_the_match_page_once(upstream, clock):
    serve_match(upstream, 1)

    await vlr_match_detail("1", light=True)
    clock.now += 5
    await vlr_match_detail("1")

    # Light and dark page, then ten tabs.
    assert len(upstream.take()) == 12


@pytest.mark.anyio
async def test_match_opened_from_the_live_list_reuses_its_page(upstream, clock):
    serve_match(upstream, 1, "LIVE", maps=1, scores=(5, 3))
    upstream.pages[BASE] = home_page(1)

    await vlr_live_score()
    clock.now += 5
    await vlr_match_detail("1")

    # Homepage, light and dark match page, then two tabs.
    assert len(upstream.take()) == 5


@pytest.mark.anyio
async def test_finished_bo5_reopened_after_an_hour_requests_only_the_match_page(upstream, clock):
    serve_match(upstream, 1)
    first = await vlr_match_detail("1")
    assert len(upstream.take()) == 12

    clock.now += HOUR + 1
    vod = '<div class="match-vods"><a href="https://youtu.be/abc">Map 1</a></div>'
    upstream.pages[f"{BASE}/1"] = match_page(extra=vod)
    again = await vlr_match_detail("1")

    assert upstream.take() == [f"{BASE}/1"]
    before, after = first["data"]["segments"][0], again["data"]["segments"][0]
    assert before["vods"] == [] and after["vods"][0]["url"] == "https://youtu.be/abc"
    assert after["maps"] == before["maps"]
    assert after["performance"] == before["performance"]
    assert after["economy_by_map"] == before["economy_by_map"]


def _logo_list(*match_ids):
    return {
        "segments": [
            {"match": {"match_id": str(n), "teams": [{"name": f"A{n}"}, {"name": f"B{n}"}]}}
            for n in match_ids
        ]
    }


@pytest.mark.anyio
async def test_teams_without_a_logo_do_not_block_later_matches(upstream, monkeypatch):
    monkeypatch.setattr(team_logo_enrichment, "fetch_match_logos", _real_fetch_match_logos)
    for n in range(1, 11):
        names = (f"A{n}", f"B{n}")
        upstream.pages[f"{BASE}/{n}"] = match_page("2d 1h", 0, logos=(LIGHT[0], None), names=names)
    upstream.pages[f"{BASE}/11"] = match_page("2d 1h", 0, names=("A11", "B11"))
    store = TeamLogoStore()
    payload = _logo_list(*range(1, 12))

    _, complete = await team_logo_enrichment.enrich_match_list_logos(payload, store=store)
    assert complete is False
    enriched, complete = await team_logo_enrichment.enrich_match_list_logos(payload, store=store)

    assert complete is True
    assert all(team["logo"] for team in enriched["segments"][10]["match"]["teams"])
    # The team that has a logo keeps it; its opponent is not given the same one.
    first = enriched["segments"][0]["match"]["teams"]
    assert first[0]["logo"].endswith(f"{LIGHT[0]}.png") and not first[1].get("logo")
    upstream.take()
    await team_logo_enrichment.enrich_match_list_logos(payload, store=store)
    assert upstream.take() == []


# --- logos: absent, unresolved, failed -----------------------------------------


@pytest.mark.anyio
@pytest.mark.parametrize(
    "page,settled",
    [
        (match_page("2d 1h", 0, logos=(LIGHT[0], None)), True),
        (match_page("2d 1h", 0, logos=(LIGHT[0], None), names=("Alpha", "TBD")), False),
        ("<html>not a match page</html>" + "x" * 100, False),
        (503, False),
        (httpx.ConnectError("down"), False),
    ],
)
async def test_only_a_page_naming_the_team_proves_it_has_no_logo(upstream, page, settled):
    upstream.pages[f"{BASE}/1"] = page
    store = TeamLogoStore()

    assert await _real_fetch_match_logos("1", store) is settled
    assert store.is_settled_team("1", 1) is settled
    # Anything unresolved waits for its retry instead of being asked again at once.
    assert store.is_known_miss("1") is not settled


def test_a_team_without_a_logo_is_not_given_its_namesakes():
    store = TeamLogoStore()
    other = {"id": "2", "name": "Bravo", "logo": "https://cdn/b.png"}
    store.record_team({"id": "9", "name": "Alpha", "logo": "https://cdn/other.png"})
    store.record_match("1", [{"id": "1", "name": "Alpha", "logo": ""}, other])
    assert store.lookup("1", 0, "Alpha") is None
    assert store.lookup("2", 0, "Alpha")["id"] == "9"


def test_an_unrecognised_page_does_not_erase_known_logos():
    store = TeamLogoStore()
    team = {"id": "1", "name": "Alpha", "logo": "https://cdn/a.png"}
    other = {"id": "2", "name": "Bravo", "logo": "https://cdn/b.png"}
    store.record_match("1", [team, other])
    store.record_match("1", [{"id": "", "name": "", "logo": ""}] * 2)
    assert store.is_settled("1") and store.lookup("1", 0, "")["id"] == "1"

    # A different team in the slot must not inherit the old logo.
    store.record_match("1", [{"id": "3", "name": "Charlie", "logo": ""}, other])
    assert store.lookup("1", 0, "Charlie") is None


# --- finished data is kept only when verified ------------------------------------


@pytest.mark.anyio
@pytest.mark.parametrize(
    "tab,page",
    [
        ("performance", performance_tab(1, kills="")),
        ("performance", performance_tab(1, kills="2")),  # behind the scoreboard
        ("performance", performance_tab(1, econ="")),
        ("performance", performance_tab(1, status="LIVE")),
        ("performance", performance_tab(1, active=2)),
        ("economy", economy_tab(1, bonus="")),
        ("economy", economy_tab(1, buys="5/9")),  # rounds missing
        ("economy", economy_tab(1, status="LIVE")),
    ],
)
async def test_unverified_tab_is_fetched_again_after_an_hour(upstream, clock, tab, page):
    serve_match(upstream, 1, maps=1)
    url = f"{BASE}/1/?game=1&tab={tab}"
    upstream.pages[url] = page
    await vlr_match_detail("1")
    upstream.take()

    clock.now += HOUR + 1
    await vlr_match_detail("1")
    assert upstream.take() == [f"{BASE}/1", url]


def test_a_kill_matrix_missing_only_an_empty_matchup_is_incomplete():
    from api.scrapers.match_detail.crawler import _parse_tab, _performance_is_complete

    parsed = _parse_tab("performance", parse_html(performance_tab(1)))
    kills = dict.fromkeys(TEAM_A + TEAM_B, 15) | {TEAM_A[4]: 12, TEAM_B[4]: 12}
    scoreboard = {
        "players": {
            side: [{"name": name, "kills": str(kills[name])} for name in names]
            for side, names in (("team1", TEAM_A), ("team2", TEAM_B))
        }
    }
    last = parsed["kill_matrix"][4]["matchups"][4]
    last.update(kills="0", deaths="0")
    assert _performance_is_complete(parsed, scoreboard)
    # The totals still add up without it.
    parsed["kill_matrix"][4]["matchups"].remove(last)
    assert not _performance_is_complete(parsed, scoreboard)


@pytest.mark.anyio
async def test_verified_replay_lasts_a_day_here_and_at_the_edge(upstream, clock):
    serve_match(upstream, 1)
    first, hints = await _with_hints(vlr_match_logs("1", "1"))
    assert hints == {} and len(upstream.take()) == 1

    clock.now += 23 * HOUR
    again, hints = await _with_hints(vlr_match_logs("1", "1"))
    assert again == first and again is not first
    assert hints == {} and upstream.take() == []

    clock.now += 2 * HOUR
    await vlr_match_logs("1", "1")
    assert len(upstream.take()) == 1


@pytest.mark.anyio
@pytest.mark.parametrize(
    "page,ttl",
    [
        (logs_tab(1, "LIVE"), CACHE_TTL_MATCH_DETAIL),
        (logs_tab(2), CACHE_TTL_MATCH_DETAIL),
        (logs_tab(1, score=(12, 7)), CACHE_TTL_MATCH_DETAIL),
        (logs_tab(1, "LIVE", score=(9, 7)), CACHE_TTL_MATCH_DETAIL_LIVE),
        (logs_tab(1, reason="Spike defused"), CACHE_TTL_MATCH_DETAIL),
        # One incomplete round among twenty is enough.
        (logs_tab(1, broken_round=4, kills=0), CACHE_TTL_MATCH_DETAIL),
        (logs_tab(1, broken_round=4, kills=4), CACHE_TTL_MATCH_DETAIL),
        (logs_tab(1, broken_round=4, placed=1), CACHE_TTL_MATCH_DETAIL),
        (logs_tab(1, broken_round=4, ghost=True), CACHE_TTL_MATCH_DETAIL),
        (logs_tab(1, broken_round=4, actor="99"), CACHE_TTL_MATCH_DETAIL),
        (logs_tab(1, broken_round=4, feed_rows=range(6)), CACHE_TTL_MATCH_DETAIL),
        (logs_tab(1, broken_round=4, feed_rows=[0, 1, 2, 3, 3]), CACHE_TTL_MATCH_DETAIL),
        # The spike went off after six events, but only four are there.
        (logs_tab(1, broken_round=4, kills=3, boom=6), CACHE_TTL_MATCH_DETAIL),
        (logs_tab(1, broken_round=4, players=4), CACHE_TTL_MATCH_DETAIL),
        (logs_tab(1, broken_round=4, weapon=""), CACHE_TTL_MATCH_DETAIL),
        (logs_tab(1, players=1), CACHE_TTL_MATCH_DETAIL),
        (logs_tab(1, map_name=""), CACHE_TTL_MATCH_DETAIL),
    ],
)
async def test_unverified_replay_keeps_its_short_life(upstream, clock, page, ttl):
    upstream.pages[f"{BASE}/1/?game=1&tab=logs"] = page
    _, hints = await _with_hints(vlr_match_logs("1", "1"))
    assert hints == {"cap": ttl}
    clock.now += ttl + 1
    await vlr_match_logs("1", "1")
    assert len(upstream.take()) == 2


@pytest.mark.anyio
async def test_a_spike_round_with_all_its_events_is_complete(upstream):
    upstream.pages[f"{BASE}/1/?game=1&tab=logs"] = logs_tab(1, broken_round=4, kills=3, boom=4)
    _, hints = await _with_hints(vlr_match_logs("1", "1"))
    assert hints == {}


@pytest.mark.anyio
async def test_replay_without_a_game_id_uses_the_entry_of_its_game(upstream, clock):
    serve_match(upstream, 1)
    by_id = await vlr_match_logs("1", "1")
    upstream.take()

    assert await vlr_match_logs("1") == by_id
    assert upstream.take() == [f"{BASE}/1/"]  # only to learn which game is first
    clock.now += HOUR
    assert await vlr_match_logs("1") == by_id
    assert upstream.take() == []


@pytest.mark.anyio
async def test_replay_without_a_game_id_reads_the_page_a_detail_fetched(upstream):
    serve_match(upstream, 1)
    await vlr_match_detail("1", light=True)
    upstream.take()
    await vlr_match_logs("1")
    assert upstream.take() == [f"{BASE}/1/?game=1&tab=logs"]


# --- sharing: freshness, isolation, failures ---------------------------------------


@pytest.mark.anyio
async def test_light_detail_comes_from_a_cached_full_one(upstream, clock):
    serve_match(upstream, 1)
    own = await vlr_match_detail("1", light=True)
    cache_manager.clear_all()
    full = await vlr_match_detail("1")
    untouched = copy.deepcopy(full)
    clock.now += 1000
    upstream.take()

    derived = await vlr_match_detail("1", light=True)

    assert upstream.take() == []
    assert json.dumps(derived) == json.dumps(own)
    derived["data"]["segments"][0]["maps"][0]["players"].clear()
    derived["data"]["segments"][0]["teams"].clear()
    assert full == untouched


@pytest.mark.anyio
async def test_light_detail_falls_back_to_the_last_good_full_one(upstream, clock):
    serve_match(upstream, 1)
    await vlr_match_detail("1")
    clock.now += HOUR + 1
    upstream.pages[f"{BASE}/1"] = 429

    stale, hints = await _with_hints(vlr_match_detail("1", light=True))
    assert hints["stale"] is True
    assert stale["data"]["segments"][0]["maps"][0]["economy"] == []


@pytest.mark.anyio
async def test_light_detail_does_not_reuse_a_scheduled_full_one(upstream, clock):
    serve_match(upstream, 1, "1m", maps=0)
    await vlr_match_detail("1")
    clock.now += 290
    serve_match(upstream, 1, "LIVE", maps=0)
    light = await vlr_match_detail("1", light=True)
    assert light["data"]["segments"][0]["status"] == "LIVE"


@pytest.mark.anyio
@pytest.mark.parametrize("asked_after", [1, 40])  # while the live detail is cached, and after
async def test_a_live_full_detail_replaces_a_scheduled_light_one(upstream, clock, asked_after):
    serve_match(upstream, 1, "1m", maps=0)
    await vlr_match_detail("1", light=True)
    clock.now += 60
    serve_match(upstream, 1, "LIVE", maps=0)
    await vlr_match_detail("1")
    clock.now += asked_after
    light = await vlr_match_detail("1", light=True)
    assert light["data"]["segments"][0]["status"] == "LIVE"


@pytest.mark.anyio
async def test_slow_tabs_count_towards_the_age_of_a_live_detail(upstream, clock):
    serve_match(upstream, 1, "LIVE", maps=1, scores=(5, 3))

    def slow_tab():
        clock.now += 4
        return economy_tab(1, "LIVE")

    upstream.pages[f"{BASE}/1/?game=1&tab=economy"] = slow_tab
    _, hints = await _with_hints(vlr_match_detail("1"))
    assert hints == {"cap": 26}


@pytest.mark.anyio
async def test_light_detail_falls_back_to_whichever_good_one_is_newer(upstream, clock):
    serve_match(upstream, 1, "1m", maps=0)
    await vlr_match_detail("1", light=True)
    clock.now += 60
    serve_match(upstream, 1, "LIVE", maps=0)
    await vlr_match_detail("1")
    clock.now += 301
    upstream.pages[f"{BASE}/1"] = 429
    stale = await vlr_match_detail("1", light=True)
    assert stale["data"]["segments"][0]["status"] == "LIVE"


@pytest.mark.anyio
async def test_replay_of_a_match_without_games_keeps_its_cache_and_fallback(upstream, clock):
    serve_match(upstream, 1, "12m", maps=0)
    empty = await vlr_match_logs("1")
    assert empty["data"]["segments"] == [] and len(upstream.take()) == 1
    clock.now += 29
    assert await vlr_match_logs("1") == empty and upstream.take() == []
    clock.now += 2
    upstream.pages[f"{BASE}/1/"] = 429
    stale, hints = await _with_hints(vlr_match_logs("1"))
    assert stale == empty and hints["stale"] is True


@pytest.mark.anyio
@pytest.mark.parametrize("opened_after,expires_after", [(0, 30), (5, 25), (15, 15)])
async def test_live_detail_is_never_older_than_thirty_seconds(
    upstream, clock, opened_after, expires_after
):
    serve_match(upstream, 1, "LIVE", maps=0)
    upstream.pages[BASE] = home_page(1)
    await vlr_live_score()
    clock.now += opened_after
    _, hints = await _with_hints(vlr_match_detail("1"))
    assert hints == {"cap": expires_after}
    upstream.take()

    # A later hit, here through the light view, only gets what is left.
    clock.now += expires_after - 1
    _, hints = await _with_hints(vlr_match_detail("1", light=True))
    assert hints == {"cap": 1} and upstream.take() == []

    clock.now += 1.1
    await vlr_match_detail("1")
    assert upstream.take() == [f"{BASE}/1"]


@pytest.mark.anyio
async def test_live_scores_never_come_from_a_stored_homepage(upstream, clock):
    serve_match(upstream, 1, "LIVE", maps=0)
    upstream.pages[BASE] = home_page(1, score="1")
    await vlr_upcoming_matches()
    clock.now += 1
    upstream.pages[BASE] = home_page(1, score="2")

    live = await vlr_live_score()
    assert live["data"]["segments"][0]["score1"] == "2"


@pytest.mark.anyio
@pytest.mark.parametrize("status,reused", [("2d 3h", True), ("completed", True), ("12m", False), ("", False)])
async def test_a_match_about_to_start_is_not_kept(upstream, clock, status, reused):
    fetches = []

    async def fetch():
        fetches.append(1)
        page = httpx.Response(200, text=match_page(status, 0))
        return page, page

    from api.scrapers.match_detail.page import get_match_page

    for _ in range(2):
        await get_match_page("1", fetch, themed=False)
        clock.now += 1
    assert len(fetches) == (1 if reused else 2)


@pytest.mark.anyio
async def test_homepage_is_shared_by_live_upcoming_and_events(upstream, clock):
    upstream.pages[BASE] = home_page()
    await asyncio.gather(
        vlr_upcoming_matches(), vlr_live_score(), vlr_events(upcoming=False, completed=False, live=True)
    )
    assert upstream.take() == [BASE]


@pytest.mark.anyio
async def test_team_page_is_shared_by_profile_roster_and_schedule(upstream, clock):
    page = (
        f'<html><div class="team-header"><img src="//owcdn.net/img/{LIGHT[0]}.png">'
        '<h1 class="team-header-name">Alpha</h1></div><a class="wf-nav-item">Transactions</a></html>'
    )
    upstream.pages[f"{BASE}/team/1"] = page
    upstream.pages[f"{BASE}/team/transactions/1/"] = page
    await asyncio.gather(vlr_team("1"), vlr_team_roster("1"), vlr_team_schedule("1"))
    # Light and dark for the profile, plus the roster's transactions.
    assert sorted(upstream.take()) == [
        f"{BASE}/team/1", f"{BASE}/team/1", f"{BASE}/team/transactions/1/",
    ]


@pytest.mark.anyio
@pytest.mark.parametrize("scraper,url", [(vlr_upcoming_matches, BASE), (partial(vlr_team_schedule, "1"), f"{BASE}/team/1")])
async def test_an_unrecognised_page_is_not_shared(upstream, scraper, url):
    upstream.pages[url] = "<html>Just a moment</html>" + "x" * 100
    for _ in range(2):
        with pytest.raises(HTTPException):
            await scraper()
    assert upstream.take() == [url, url]


def _responses(*outcomes):
    queue = list(outcomes)

    async def fetch():
        await asyncio.sleep(0)
        outcome = queue.pop(0)
        if isinstance(outcome, Exception):
            raise outcome
        return httpx.Response(outcome, text="page"), None

    return fetch


@pytest.mark.anyio
@pytest.mark.parametrize("failure", [503, httpx.ReadTimeout("slow")])
async def test_joining_a_less_persistent_fetch_does_not_inherit_its_failure(failure):
    weak = shared_pages.get("k", _responses(failure), lifetime=0, retries=1)
    strong = shared_pages.get("k", _responses(200), lifetime=0, retries=3)
    _, page = await asyncio.gather(weak, strong, return_exceptions=True)
    assert page.status_code == 200


@pytest.mark.anyio
@pytest.mark.parametrize("own_attempt_works", [True, False])
async def test_joining_a_less_persistent_fetch_does_not_inherit_its_missing_dark_page(own_attempt_works):
    light = httpx.Response(200, text=f'<img src="//owcdn.net/img/{LIGHT[0]}.png">')
    dark = httpx.Response(200, text=f'<img src="//owcdn.net/img/{DARK[0]}.png">')

    async def weak_fetch():
        await asyncio.sleep(0)
        return light, light  # the dark request failed

    async def strong_fetch():
        await asyncio.sleep(0)
        if not own_attempt_works:
            raise httpx.ConnectError("down")
        return light, dark

    weak = shared_pages.get("k", weak_fetch, lifetime=60, themed=True, retries=1)
    strong = [
        shared_pages.get("k", strong_fetch, lifetime=60, themed=True, retries=3) for _ in range(2)
    ]
    _, *pages = await asyncio.gather(weak, *strong)
    # Without a better page of their own, the light one is still an answer.
    for page in pages:
        assert (DARK[0] if own_attempt_works else LIGHT[0]) in page.dark


@pytest.mark.anyio
async def test_cancelling_one_replay_request_leaves_the_other_running(upstream):
    serve_match(upstream, 1)
    await vlr_match_logs("1", "2")
    await vlr_match_detail("1", light=True)  # so the first game resolves at once
    without_id = asyncio.create_task(vlr_match_logs("1"))
    with_id = asyncio.create_task(vlr_match_logs("1", "1"))
    await asyncio.sleep(0)
    without_id.cancel()
    assert (await with_id)["data"]["segments"][0]["game_id"] == "1"


@pytest.mark.anyio
async def test_a_caller_that_leaves_does_not_cancel_the_shared_fetch():
    first = asyncio.create_task(shared_pages.get("k", _responses(200), lifetime=0))
    second = asyncio.create_task(shared_pages.get("k", _responses(), lifetime=0))
    await asyncio.sleep(0)
    first.cancel()
    assert (await second).status_code == 200


@pytest.mark.anyio
async def test_error_pages_are_not_kept():
    assert (await shared_pages.get("k", _responses(404), lifetime=60)).status_code == 404
    assert (await shared_pages.get("k", _responses(200), lifetime=60)).status_code == 200


@pytest.mark.anyio
async def test_a_failed_dark_fetch_is_not_shared_as_the_dark_page():
    light = httpx.Response(200, text=f'<img src="//owcdn.net/img/{LIGHT[0]}.png">')
    calls = []

    async def fetch():
        calls.append(1)
        return light, light  # what fetch_theme_variants returns when dark fails

    for _ in range(2):
        await shared_pages.get("k", fetch, lifetime=60, themed=True)
    await shared_pages.get("k", fetch, lifetime=60)
    assert len(calls) == 2


@pytest.mark.anyio
async def test_a_page_ages_from_the_start_of_its_fetch(clock):
    async def slow_fetch():
        clock.now += 15  # the dark request dragged on after the light page arrived
        return httpx.Response(200, text="page"), None

    page = await shared_pages.get("k", slow_fetch, lifetime=20)
    assert shared_pages.age(page) == 15


@pytest.mark.anyio
async def test_a_light_only_page_does_not_replace_one_with_both_themes():
    light = httpx.Response(200, text="light")

    async def both():
        await asyncio.sleep(0)
        return light, httpx.Response(200, text="dark")

    async def light_only():
        for _ in range(5):
            await asyncio.sleep(0)
        return light, None

    first = asyncio.create_task(shared_pages.get("k", light_only, lifetime=60))
    await asyncio.sleep(0)
    await shared_pages.get("k", both, lifetime=60, themed=True)
    await first
    page = await shared_pages.get("k", _responses(), lifetime=60, themed=True)
    assert page.dark == "dark"


# --- memory ------------------------------------------------------------------------


@pytest.mark.anyio
async def test_stores_are_bounded_by_bytes():
    from utils.settled_store import SettledStore
    from utils.shared_pages import SharedPages

    pages = SharedPages(max_bytes=10)
    for key in ("a", "b", "c"):  # four bytes each
        await pages.get(key, _responses(200), lifetime=60)
    assert pages._pages.currsize == 8

    store = SettledStore(max_bytes=30)
    assert store.set("x" * 10, "a") and store.set("y" * 10, "b") and store.set("z" * 10, "c")
    assert store._entries.currsize <= 30 and ("a",) not in store
    assert store.set(list(range(100)), "big") is False
