"""Tests for the match logs (2D replay) scraper — vlr.gg 'logs' tab."""
import asyncio
import json

import pytest

from api.scrapers.match_logs import parse_logs, vlr_match_logs
from utils.cache_manager import cache_manager
from utils.constants import (
    CACHE_TTL_MATCH_DETAIL,
    CACHE_TTL_MATCH_DETAIL_LIVE,
    CACHE_TTL_STALE_FALLBACK_EDGE,
)
from utils.html_parsers import parse_html

# Trimmed from https://www.vlr.gg/766311/?game=285688&tab=logs (2026-10).
# Each round embeds its replay as JSON in div.lg-map[data-map]; the DOM adds the
# round strip (end reason), the score band, the per-player economy rows and the
# kill/spike feed whose data-ev index lines up with the JSON event order.
ROUND_ONE = {
    "atk": 1,
    "players": {
        "101": [1, "chamber", "Tastyy"],
        "102": [1, "sage", "Ivy"],
        "103": [2, "brimstone", "mizzy"],
        "104": [2, "yoru", "bstrdd"],
    },
    "events": [
        {
            "t": "0:07", "type": "kill", "by": 101, "vid": 104, "victim": "bstrdd", "team": 2,
            "pos": [562.3, 584.8], "from": [530.7, 707.5],
            "locs": [[103, 967.4, 418.8, 112], [101, 530.7, 707.5, 285], [102, 170.7, 663.5, 255]],
        },
        {
            "t": "0:20", "type": "plant", "by": 102, "pos": [128.6, 341.4], "team": 1,
            "locs": [[102, 128.6, 341.4, 40], [103, 677.0, 338.4, 176]],
        },
        {
            "t": "0:42", "type": "kill", "by": 103, "vid": 102, "victim": "Ivy", "team": 1,
            "pos": [224.2, 339.1], "from": [172.1, 394.4],
            "locs": [[103, 172.1, 394.4, 313], [101, 153.4, 550.3, 263]],
        },
    ],
    "boom": None,
}

ROUND_TWO = {
    "atk": 2,
    "players": {"101": [1, "chamber", "Tastyy"], "104": [2, "yoru", "bstrdd"]},
    "events": [{"t": "1:35", "type": "defuse", "by": 104, "pos": [864.0, 468.8], "team": 2,
                "locs": [[104, 864.0, 468.8, 4]]}],
    "boom": None,
}


def _mir_row(name: str, tag: str, agent: str, left: int, spent: int, armor: str, gun: str) -> str:
    armor_html = (
        '<span class="lg-noarmor" title="No armor"></span>'
        if armor == "none"
        else f'<img class="lg-kit-shield" title="{armor} armor">'
    )
    return f"""
    <div class="lg-mir-row">
      <img class="lg-agent" src="/img/vlr/game/agents/{agent}.png" title="{name} ({agent.title()})">
      <span class="lg-mir-who"><span class="lg-mir-name">{name}</span><span class="lg-mir-tag">{tag}</span></span>
      <span class="lg-mir-creds"><img class="lg-kit-cred" src="/img/vlr/game/misc/creds.png">
        <span class="lg-mir-vals">
          <span class="lg-mir-left" title="Credits left after the buy phase">{left}</span>
          <span class="lg-kit-spent" title="Spent in the buy phase">&minus;{spent}</span>
        </span>
      </span>
      <span class="lg-kit-armor">{armor_html}</span>
      <span class="lg-mir-gun"><img class="lg-kit-gun" title="{gun}"></span>
    </div>"""


LOGS_TAB_HTML = f"""
<html><body>
<div class="match-header-vs"></div>
<div class="vm-stats mod-tab-logs"><div class="vm-stats-container">
  <div class="vm-stats-game mod-active" data-game-id="285688">
    <div class="lg">
      <div class="vlr-rounds-scroll lg-strip"><div class="vlr-rounds-row">
        <div class="vlr-rounds-row-col mod-teams"><div class="vlr-rounds-head"></div></div>
        <div class="vlr-rounds-row-col js-lg-round mod-active mod-won-atk" data-round="1"
             title="Round 1: AKV.GC 1 &ndash; 0 MIBR.GC, Elimination"></div>
        <div class="vlr-rounds-row-col js-lg-round mod-won-def" data-round="2"
             title="Round 2: AKV.GC 2 &ndash; 0 MIBR.GC, Spike defused"></div>
      </div></div>
      <div class="lg-rounds">
        <div class="lg-round mod-active" data-round="1">
          <div class="lg-bar"><div class="lg-band mod-atk mod-win-1">
            <span class="lg-band-team mod-t1 mod-atk"><span class="lg-band-score">1</span><span class="lg-band-name" title="Akave Esports GC">Akave Esports GC</span><span class="lg-band-tag">AKV.GC</span></span>
            <div class="lg-band-mid"><span class="lg-band-round">Round <span class="lg-band-num">1</span><span class="lg-band-of">/2</span></span></div>
            <span class="lg-band-team mod-t2 mod-def"><span class="lg-band-score">0</span><span class="lg-band-name" title="MIBR GC">MIBR GC</span><span class="lg-band-tag">MIBR.GC</span></span>
          </div></div>
          <div class="lg-body">
            <div class="lg-mir">
              <div class="lg-mir-team mod-atk">
                {_mir_row("Tastyy", "AKV.GC", "chamber", 50, 750, "none", "Ghost")}
                {_mir_row("Ivy", "AKV.GC", "sage", 100, 700, "heavy", "Classic")}
              </div>
              <div class="lg-mir-team mod-right mod-def">
                {_mir_row("mizzy", "MIBR.GC", "brimstone", 0, 800, "none", "Ghost")}
                {_mir_row("bstrdd", "MIBR.GC", "yoru", 200, 600, "light", "Sheriff")}
              </div>
            </div>
            <div class="lg-main mod-side">
              <div class="lg-map" data-at="0" data-map='{json.dumps(ROUND_ONE)}'>
                <div class="lg-map-view"><svg class="lg-map-svg" viewBox="0 0 1024 1024">
                  <image class="lg-map-art mod-dark" href="/img/vlr/game/minimap/dark/abyss.png?v=1">
                  <g class="js-lg-map-layer"></g>
                </svg></div>
              </div>
              <div class="lg-feed">
                <div class="lg-row mod-kill" data-ev="0">
                  <span class="lg-clock">0:07</span>
                  <div class="lg-side"><span class="lg-player mod-atk"><span class="lg-player-who"><span class="lg-player-name" title="Tastyy">Tastyy</span></span><img class="lg-agent" title="Chamber"></span></div>
                  <span class="lg-source" title="Headhunter"><img src="/img/vlr/game/weapons/trim/headhunter.png"></span>
                  <div class="lg-side mod-right"><span class="lg-player mod-def mod-victim"><img class="lg-agent" title="Yoru"><span class="lg-player-who"><span class="lg-player-name" title="bstrdd">bstrdd</span></span></span></div>
                </div>
                <div class="lg-row mod-spike" data-ev="1">
                  <span class="lg-clock">0:20</span>
                  <span class="lg-spike-what">Spike planted&nbsp;<span class="lg-site">B</span> by</span>
                  <div class="lg-side"><span class="lg-player mod-atk"><span class="lg-player-who"><span class="lg-player-name" title="Ivy">Ivy</span></span></span></div>
                </div>
                <div class="lg-row mod-kill" data-ev="2">
                  <span class="lg-clock">0:42</span>
                  <div class="lg-side"><span class="lg-player mod-def"><span class="lg-player-who"><span class="lg-player-name" title="mizzy">mizzy</span></span><img class="lg-agent" title="Brimstone"></span></div>
                  <span class="lg-source" title="Vandal"><img src="/img/vlr/game/weapons/trim/vandal.png"></span>
                  <div class="lg-side mod-right"><span class="lg-player mod-def mod-victim"><img class="lg-agent" title="Sage"><span class="lg-player-who"><span class="lg-player-name" title="Ivy">Ivy</span></span></span></div>
                </div>
              </div>
            </div>
          </div>
        </div>
        <div class="lg-round" data-round="2">
          <div class="lg-bar"><div class="lg-band mod-atk mod-win-1">
            <span class="lg-band-team mod-t1 mod-atk"><span class="lg-band-score">2</span><span class="lg-band-name" title="Akave Esports GC">Akave Esports GC</span><span class="lg-band-tag">AKV.GC</span></span>
            <div class="lg-band-mid"><span class="lg-band-round">Round <span class="lg-band-num">2</span><span class="lg-band-of">/2</span></span></div>
            <span class="lg-band-team mod-t2 mod-def"><span class="lg-band-score">0</span><span class="lg-band-name" title="MIBR GC">MIBR GC</span><span class="lg-band-tag">MIBR.GC</span></span>
          </div></div>
          <div class="lg-body">
            <div class="lg-mir"></div>
            <div class="lg-main mod-side">
              <div class="lg-map" data-at="0" data-map='{json.dumps(ROUND_TWO)}'>
                <div class="lg-map-view"><svg class="lg-map-svg" viewBox="0 0 1024 1024">
                  <image class="lg-map-art mod-dark" href="/img/vlr/game/minimap/dark/abyss.png?v=1">
                  <g class="js-lg-map-layer"></g>
                </svg></div>
              </div>
              <div class="lg-feed"></div>
            </div>
          </div>
        </div>
      </div>
    </div>
  </div>
</div></div>
</body></html>
"""

# No replay markup: a match whose logs tab has no data for the requested game.
LOGS_TAB_EMPTY_HTML = """
<html><body><div class="match-header-vs"></div><div class="vm-stats mod-tab-logs"><div class="vm-stats-container">
  <div class="vm-stats-game mod-active" data-game-id="285690"><div class="lg-empty">2D replay for this match is not available yet</div></div>
</div></div></body></html>
"""

BASE_PAGE_HTML = """
<html><body>
<div class="match-header-vs"></div>
<div class="vm-stats-gamesnav">
  <a class="vm-stats-gamesnav-item mod-active mod-all" data-game-id="all">All Maps</a>
  <a class="vm-stats-gamesnav-item" data-game-id="285688" data-disabled="0">1 Abyss</a>
  <a class="vm-stats-gamesnav-item" data-game-id="285689" data-disabled="0">2 Haven</a>
  <a class="vm-stats-gamesnav-item" data-game-id="285690" data-disabled="1">3 Ascent</a>
</div>
</body></html>
"""


class FakeResponse:
    def __init__(self, status_code: int, text: str):
        self.status_code = status_code
        self.text = text
        self.content = text.encode("utf-8")
        self.headers: dict = {}


def _patch_fetch(monkeypatch, responses: dict[str, FakeResponse]):
    calls: list[str] = []

    async def fake_fetch(url, *, client=None, timeout=None, **kwargs):
        calls.append(url)
        if url not in responses:
            raise AssertionError(f"unexpected fetch: {url}")
        return responses[url]

    monkeypatch.setattr("api.scrapers.match_logs.fetch_with_retries", fake_fetch)
    return calls


MALFORMED_REPLAY_HTML = """
<html>
<div class="vm-stats-game mod-active">
  <div class="lg-round" data-round="1">
    <div class="lg-band">
      <div class="lg-band-team mod-t1">
        <div class="lg-band-name">Alpha</div>
        <div class="lg-band-score">TBD</div>
      </div>
      <div class="lg-band-team mod-t2">
        <div class="lg-band-name">Bravo</div>
        <div class="lg-band-score">5</div>
      </div>
    </div>
    <div class="lg-map" data-map='{"players": {"1": [1, "jett", "TenZ"], "x": [1, "sova", "bad"]}, "events": [{"type": "kill", "by": "abc"}, {"type": "kill", "by": "1"}]}'></div>
  </div>
</div>
</html>
"""


def test_parse_logs_degrades_instead_of_raising_on_malformed_values():
    """The module docstring promises a tolerant parse, not an exception/HTTP 500."""
    logs = parse_logs(parse_html(MALFORMED_REPLAY_HTML))

    round_one = logs["rounds"][0]
    assert round_one["score"] == {"team1": 0, "team2": 5}

    events = round_one["events"]
    assert len(events) == 2
    assert "player" not in events[0]  # non-numeric actor is skipped, not fatal
    assert events[1]["player"] == "TenZ"


@pytest.mark.anyio
async def test_vlr_match_logs_parses_rounds(monkeypatch):
    cache_manager.clear_all()
    _patch_fetch(
        monkeypatch,
        {"https://www.vlr.gg/766311/?game=285688&tab=logs": FakeResponse(200, LOGS_TAB_HTML)},
    )

    data = await vlr_match_logs("766311", "285688")
    segment = data["data"]["segments"][0]

    assert data["data"]["status"] == 200
    assert segment["match_id"] == "766311"
    assert segment["game_id"] == "285688"
    assert segment["map"] == "abyss"
    assert segment["teams"] == {
        "team1": {"name": "Akave Esports GC", "tag": "AKV.GC"},
        "team2": {"name": "MIBR GC", "tag": "MIBR.GC"},
    }
    assert [r["round"] for r in segment["rounds"]] == [1, 2]

    first = segment["rounds"][0]
    assert first["score"] == {"team1": 1, "team2": 0}
    assert first["winner"] == "team1"
    assert first["attacking_side"] == "team1"
    assert first["end_reason"] == "Elimination"

    assert first["economy"][0] == {
        "player": "Tastyy", "team": 1, "agent": "chamber",
        "credits": 50, "spent": 750, "weapon": "Ghost", "armor": "none",
    }
    assert first["economy"][1]["armor"] == "heavy"
    assert first["economy"][3] == {
        "player": "bstrdd", "team": 2, "agent": "yoru",
        "credits": 200, "spent": 600, "weapon": "Sheriff", "armor": "light",
    }

    kill, plant, second_kill = first["events"]
    assert kill == {
        "t": "0:07", "type": "kill", "player": "Tastyy", "team": 1,
        "victim": "bstrdd", "victim_team": 2, "source": "Headhunter",
        "pos": {"x": 562.3, "y": 584.8}, "from": {"x": 530.7, "y": 707.5},
        "positions": [
            {"player": "mizzy", "team": 2, "x": 967.4, "y": 418.8, "facing": 112, "hp": 112},
            {"player": "Tastyy", "team": 1, "x": 530.7, "y": 707.5, "facing": 285, "hp": 285},
            {"player": "Ivy", "team": 1, "x": 170.7, "y": 663.5, "facing": 255, "hp": 255},
        ],
    }
    assert plant["type"] == "plant"
    assert plant["player"] == "Ivy"
    assert plant["team"] == 1
    assert plant["site"] == "B"
    assert "source" not in plant
    assert second_kill["source"] == "Vandal"
    assert second_kill["victim_team"] == 1

    second = segment["rounds"][1]
    assert second["end_reason"] == "Spike defused"
    assert second["attacking_side"] == "team1"
    assert second["economy"] == []
    assert second["events"][0]["type"] == "defuse"
    assert second["events"][0]["player"] == "bstrdd"
    cache_manager.clear_all()


@pytest.mark.anyio
async def test_vlr_match_logs_defaults_to_first_played_game(monkeypatch):
    cache_manager.clear_all()
    calls = _patch_fetch(
        monkeypatch,
        {
            "https://www.vlr.gg/766311/": FakeResponse(200, BASE_PAGE_HTML),
            "https://www.vlr.gg/766311/?game=285688&tab=logs": FakeResponse(200, LOGS_TAB_HTML),
        },
    )

    data = await vlr_match_logs("766311")

    assert data["data"]["segments"][0]["game_id"] == "285688"
    assert calls == [
        "https://www.vlr.gg/766311/",
        "https://www.vlr.gg/766311/?game=285688&tab=logs",
    ]
    cache_manager.clear_all()


@pytest.mark.anyio
async def test_vlr_match_logs_returns_no_rounds_when_game_has_no_replay(monkeypatch):
    cache_manager.clear_all()
    _patch_fetch(
        monkeypatch,
        {"https://www.vlr.gg/766311/?game=285690&tab=logs": FakeResponse(200, LOGS_TAB_EMPTY_HTML)},
    )

    data = await vlr_match_logs("766311", "285690")

    segment = data["data"]["segments"][0]
    assert segment["rounds"] == []
    assert segment["game_id"] == "285690"
    cache_manager.clear_all()


# --- caching: TTL follows whether the replay can still grow ------------------

LOGS_TAB_FINAL_HTML = LOGS_TAB_HTML.replace(
    "<html><body>", '<html><body><div class="match-header-vs-note">final</div>', 1
)
LOGS_URL = "https://www.vlr.gg/766311/?game=285688&tab=logs"
LOGS_KEY = ("match_logs", "766311", "285688")


async def _logs_with_hints(*args):
    from utils.cache_headers import _edge_hints

    hints: dict = {}
    token = _edge_hints.set(hints)
    try:
        return await vlr_match_logs(*args), hints
    finally:
        _edge_hints.reset(token)


@pytest.mark.anyio
async def test_replay_of_a_map_in_progress_is_cached_briefly(monkeypatch):
    cache_manager.clear_all()
    _patch_fetch(monkeypatch, {LOGS_URL: FakeResponse(200, LOGS_TAB_HTML)})  # 2-0, not over

    data, hints = await _logs_with_hints("766311", "285688")

    assert cache_manager.get(CACHE_TTL_MATCH_DETAIL_LIVE, *LOGS_KEY) is data
    assert cache_manager.get(CACHE_TTL_MATCH_DETAIL, *LOGS_KEY) is None
    assert hints == {"cap": CACHE_TTL_MATCH_DETAIL_LIVE}
    cache_manager.clear_all()


@pytest.mark.anyio
async def test_empty_replay_is_cached_briefly(monkeypatch):
    cache_manager.clear_all()
    _patch_fetch(
        monkeypatch,
        {"https://www.vlr.gg/766311/?game=285690&tab=logs": FakeResponse(200, LOGS_TAB_EMPTY_HTML)},
    )

    data, hints = await _logs_with_hints("766311", "285690")

    assert cache_manager.get(CACHE_TTL_MATCH_DETAIL_LIVE, "match_logs", "766311", "285690") is data
    assert hints == {"cap": CACHE_TTL_MATCH_DETAIL_LIVE}
    cache_manager.clear_all()


@pytest.mark.anyio
async def test_unverified_replay_of_a_finished_match_is_kept_for_minutes_only(monkeypatch):
    cache_manager.clear_all()
    calls = _patch_fetch(monkeypatch, {LOGS_URL: FakeResponse(200, LOGS_TAB_FINAL_HTML)})

    data, hints = await _logs_with_hints("766311", "285688")
    again, again_hints = await _logs_with_hints("766311", "285688")

    assert again is data
    assert calls == [LOGS_URL]
    assert cache_manager.get(CACHE_TTL_MATCH_DETAIL, *LOGS_KEY) is data
    # Two rounds of a final match cannot be the whole replay, so no day-long edge copy.
    assert hints == again_hints == {"cap": CACHE_TTL_MATCH_DETAIL}
    cache_manager.clear_all()


@pytest.mark.anyio
async def test_logs_serve_the_last_good_replay_on_pushback(monkeypatch):
    cache_manager.clear_all()
    responses = {LOGS_URL: FakeResponse(200, LOGS_TAB_FINAL_HTML)}
    _patch_fetch(monkeypatch, responses)
    good = await vlr_match_logs("766311", "285688")

    cache_manager._caches.clear()
    responses[LOGS_URL] = FakeResponse(429, "")
    stale, hints = await _logs_with_hints("766311", "285688")

    assert stale is good
    assert hints == {"cap": CACHE_TTL_STALE_FALLBACK_EDGE, "stale": True}
    cache_manager.clear_all()


@pytest.mark.anyio
async def test_concurrent_logs_requests_share_one_fetch(monkeypatch):
    cache_manager.clear_all()
    calls: list[str] = []

    async def slow_fetch(url, *, client=None, timeout=None, **kwargs):
        calls.append(url)
        await asyncio.sleep(0)
        return FakeResponse(200, LOGS_TAB_FINAL_HTML)

    monkeypatch.setattr("api.scrapers.match_logs.fetch_with_retries", slow_fetch)

    first, second = await asyncio.gather(
        vlr_match_logs("766311", "285688"), vlr_match_logs("766311", "285688")
    )

    assert first is second
    assert calls == [LOGS_URL]
    cache_manager.clear_all()


@pytest.mark.parametrize(
    "last_score,may_grow",
    [
        ({"team1": 13, "team2": 11}, False),
        ({"team1": 9, "team2": 13}, False),
        ({"team1": 13, "team2": 12}, True),  # overtime: not over yet
        ({"team1": 2, "team2": 0}, True),
    ],
)
def test_map_is_over_once_the_last_round_score_is_decisive(last_score, may_grow):
    from api.scrapers.match_logs import _replay_may_grow

    rounds = [{"score": {"team1": 0, "team2": 1}}, {"score": last_score}]
    assert _replay_may_grow(parse_html("<html></html>"), rounds) is may_grow


@pytest.mark.parametrize("note", ["final", "Completed", "FINAL"])
def test_replay_is_settled_when_the_header_says_the_match_is_over(note):
    from api.scrapers.match_logs import _replay_may_grow

    html = parse_html(f'<div class="match-header-vs-note">{note}</div>')
    rounds = [{"score": {"team1": 12, "team2": 11}}]
    assert _replay_may_grow(html, rounds) is False
