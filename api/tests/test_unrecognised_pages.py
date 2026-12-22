"""A vlr.gg page we do not recognise is an error, and never replaces good data.

Every scraping route is served a valid page with unknown markup, a tiny body and
(where vlr.gg has one) its real empty page, through the real app and HTTP client.
``fixtures/empty_pages`` holds trimmed copies of real vlr.gg pages from December
2026, so an anchor that is missing on a legitimately empty page fails here.
"""
import json
import logging
import pathlib
import re

import httpx
import pytest

from tests.test_event_detail_resources import AGENTS_HTML
from tests.test_match_logs_scraper import LOGS_TAB_HTML
from tests.test_news_scraper import ARTICLE_HTML, NEWS_HTML
from tests.test_rankings_scraper import RANKINGS_HTML
from tests.test_stats_scraper import make_stats_page
from utils import http_client
from utils.cache_manager import cache_manager
from utils.http_client import EmptyBodyError, circuit_breaker, fetch_with_retries, upstream_guard
from utils.shared_pages import shared_pages

pytestmark = pytest.mark.anyio

EMPTY_PAGES = pathlib.Path(__file__).parent / "fixtures" / "empty_pages"


def empty_page(name: str) -> str:
    return (EMPTY_PAGES / f"{name}.html").read_text()


# Complete, well-formed and full of links, but nothing the scrapers know.
UNKNOWN_PAGE = """<!doctype html><html><head><title>VLR.gg</title></head><body>
<header class="n-top"><form action="/search/"><input name="q"></form></header>
<main class="n-main"><h1 class="n-title">Something new</h1><ul class="n-list">
<li><a class="n-row" href="/9001/alpha-vs-bravo">Alpha vs Bravo</a></li>
<li><a class="n-row" href="/event/77/new-cup">New Cup</a></li>
<li><a class="n-row" href="/team/10/alpha">Alpha</a></li>
<li><a class="n-row" href="/player/20/ace">Ace</a></li>
</ul></main></body></html>"""

HOME = """<html><body>
<div class="js-home-matches-upcoming"><div class="wf-card">
  <a class="wf-module-item" href="/501/alpha-vs-bravo">
    <div class="h-match-team"><div class="h-match-team-name">Alpha</div></div>
    <div class="h-match-team"><div class="h-match-team-name">Bravo</div></div>
    <div class="h-match-eta mod-upcoming">1h 5m</div>
    <div class="h-match-preview-event">New Cup</div>
  </a>
</div></div>
<div class="js-home-events"><h1 class="wf-label mod-sidebar">upcoming Events</h1>
  <div class="wf-module wf-card mod-sidebar"><a class="event-item" href="/event/8/next-cup">
    <div class="event-item-name">Next Cup</div></a></div></div>
</body></html>"""
MATCH_LIST = """<html><body><div class="wf-label mod-large">Tue, December 22, 2026</div><div class="wf-card">
  <a class="wf-module-item match-item" href="/502/alpha-vs-bravo">
    <div class="match-item-time">1:00 PM</div>
    <div class="match-item-vs-team"><div class="match-item-vs-team-name">Alpha</div></div>
    <div class="match-item-vs-team"><div class="match-item-vs-team-name">Bravo</div></div>
    <div class="ml-eta">1h 5m</div>
  </a>
</div><div class="action-container-pages"><a class="btn mod-page">2</a></div></body></html>"""
SEARCH = """<html><body><div class="sr"><h1 class="sr-query">Search</h1>
  <a class="sr-row" data-acp="t2" href="/team/2/sentinels"><span class="sr-name">Sentinels</span></a>
</div>xxxxxxxxxxxxxxxxxxxx</body></html>"""
MATCH = """<html><body><div class="match-header"><div class="match-header-vs">
  <a class="match-header-link mod-1" href="/team/10/alpha"></a>
  <a class="match-header-link mod-2" href="/team/11/bravo"></a>
</div></div></body></html>"""
PLAYER = """<html><body><div class="player-header"><h1 class="wf-title">Ace</h1></div>
<div class="player-summary-container-1"></div></body></html>"""
TEAM = """<html><body><div class="team-header"><div class="team-header-name">
<h1 class="wf-title">Alpha</h1></div></div><div class="team-summary-container-1"></div></body></html>"""
TEAM_STATS = TEAM.replace(
    "</body>", '<table class="wf-table mod-team-maps"><tbody><tr>' + "<td>1</td>" * 14 + "</tr></tbody></table></body>"
)
MIXED_HOME = HOME.replace(
    '<div class="js-home-matches-upcoming"><div class="wf-card">',
    """<div class="js-home-matches-upcoming"><div class="wf-card">
  <a class="wf-module-item" href="/500/live-vs-now"><div class="h-match-team"></div>
    <div class="h-match-team"></div><div class="h-match-eta mod-live">LIVE</div></a>""",
)
LIVE_EVENTS = HOME.replace(
    '<div class="js-home-events">',
    """<div class="js-home-events"><h1 class="wf-label mod-sidebar">live Events</h1>
  <div class="wf-module wf-card mod-sidebar"><a class="event-item" href="/event/7/cup">
    <div class="event-item-name">Cup</div></a></div>""",
)
GAMES_NAV = '<a class="vm-stats-gamesnav-item" data-game-id="285688">1 Abyss</a>'
# vlr.gg no longer renders this control.
AGENTS = AGENTS_HTML.replace('<input type="hidden" name="exclude" value="552">', "")
EVENT = "event_unstarted"

# (route, a page it accepts). The accepted page is a real empty one where vlr.gg
# has such a thing, which also proves that a real empty page is good data.
ROUTES = [
    ("/v3/matches?q=upcoming", HOME),
    ("/v3/matches?q=live_score", HOME),
    ("/v3/matches?q=upcoming_extended", MATCH_LIST),
    ("/v3/matches?q=results", MATCH_LIST),
    ("/v3/matches/501?light=true", MATCH),
    ("/v2/match/501/logs?game_id=285688", LOGS_TAB_HTML),
    ("/v2/match/501/logs", MATCH),
    ("/v3/events", empty_page("events_past_end")),
    ("/v3/events?q=upcoming", empty_page("events_past_end")),
    ("/v3/events?q=completed", empty_page("events_past_end")),
    ("/v3/events?q=live", HOME),
    ("/v3/events/3163", empty_page(EVENT)),
    ("/v3/events/3163/matches", empty_page("event_matches_none")),
    ("/v3/events/3163/stats", empty_page("event_stats_none")),
    ("/v2/event/3163/agents", empty_page("event_agents_none")),
    ("/v2/event/9/agents", AGENTS),
    ("/v2/event/3163/news", empty_page("event_news_none")),
    ("/v2/event/3163/pickem", empty_page("event_pickem_none")),
    ("/v3/news?page=500", empty_page("news_past_end")),
    ("/v3/news/123", ARTICLE_HTML),
    ("/v3/stats?region=all&timespan=30", make_stats_page(selected="all")),
    ("/v2/rankings?region=na", RANKINGS_HTML),
    ("/v2/search?q=sentinels", SEARCH),
    ("/v2/player/20", PLAYER),
    ("/v2/player/20/matches?page=99", empty_page("player_matches_past_end")),
    ("/v2/team/10", TEAM),
    ("/v2/team/10/matches?page=99", empty_page("team_matches_past_end")),
    ("/v2/team/10/transactions", TEAM),
    ("/v2/team/10/stats", TEAM_STATS),
    ("/v2/team/10/roster", TEAM),
    ("/v2/team/10/schedule", TEAM),
]
ROUTE_IDS = [route for route, _page in ROUTES]


class Upstream:
    """vlr.gg, answering every request with whatever ``page`` is now."""

    def __init__(self):
        self.page = UNKNOWN_PAGE
        self.requests = 0

    def __call__(self, _request: httpx.Request) -> httpx.Response:
        self.requests += 1
        return httpx.Response(200, text=self.page)


@pytest.fixture
def upstream(monkeypatch):
    fake = Upstream()

    async def no_sleep(_delay):
        return None

    monkeypatch.setattr("utils.http_client.asyncio.sleep", no_sleep)
    monkeypatch.setattr(
        http_client, "_client", httpx.AsyncClient(transport=httpx.MockTransport(fake))
    )
    cache_manager.clear_all()
    circuit_breaker.reset()
    yield fake
    cache_manager.clear_all()
    circuit_breaker.reset()


def expire_caches():
    """Let every cached payload and page expire while the last good copies live on."""
    cache_manager._caches.clear()
    shared_pages.clear()


def events(caplog) -> list[dict]:
    return [
        json.loads(record.getMessage())
        for record in caplog.records
        if record.name == "vlrggapi.events"
    ]


@pytest.mark.parametrize(("route", "good"), ROUTES, ids=ROUTE_IDS)
async def test_unknown_markup_is_an_error_and_is_logged(async_client, upstream, caplog, route, good):
    with caplog.at_level(logging.INFO):
        response = await async_client.get(route)

    assert response.status_code == 502, response.text[:300]
    assert "unrecognised page" in response.json()["detail"]
    assert response.headers["cache-control"] == "no-store"
    assert [event["event"] for event in events(caplog)][:1] == ["missing_anchor"]


@pytest.mark.parametrize("bad", [UNKNOWN_PAGE, "", "<html></html>"], ids=["unknown", "empty", "tiny"])
@pytest.mark.parametrize(("route", "good"), ROUTES, ids=ROUTE_IDS)
async def test_the_last_good_copy_survives(async_client, upstream, caplog, route, good, bad):
    upstream.page = good
    fresh = await async_client.get(route)
    assert fresh.status_code == 200, fresh.text[:300]
    assert "x-data-stale" not in fresh.headers

    upstream.page = bad
    for _ in range(2):  # the bad page must not have been cached the first time
        expire_caches()
        caplog.clear()
        served = await async_client.get(route)
        assert served.status_code == 200, served.text[:300]
        assert served.json() == fresh.json()
        assert served.headers["x-data-stale"] == "1"
        assert "stale_response" in [event["event"] for event in events(caplog)]


@pytest.mark.parametrize("route", ROUTE_IDS)
async def test_a_tiny_body_is_an_error_without_a_last_good_copy(async_client, upstream, route):
    upstream.page = "<html></html>"
    response = await async_client.get(route)

    assert response.status_code == 502, response.text[:300]
    assert response.headers["cache-control"] == "no-store"


@pytest.mark.parametrize(
    ("route", "page"),
    [
        ("/v3/matches?q=results&from_page=99&to_page=99", "results_past_end"),
        ("/v3/events?q=completed&page=99", "events_past_end"),
        ("/v3/news?page=500", "news_past_end"),
        ("/v2/search?q=zzqxjvkw", "search_no_hits"),
        ("/v2/search?q=", "search_blank_query"),
        ("/v3/events/3163", "event_unstarted"),
        ("/v3/events/3163/matches", "event_matches_none"),
        ("/v3/events/3163/stats", "event_stats_none"),
        ("/v2/event/3163/agents", "event_agents_none"),
        ("/v2/event/3163/news", "event_news_none"),
        ("/v2/event/3163/pickem", "event_pickem_none"),
        ("/v2/player/32365/matches?page=99", "player_matches_past_end"),
        ("/v2/team/10651/matches?page=99", "team_matches_past_end"),
    ],
)
async def test_real_empty_pages_are_good_data(async_client, upstream, caplog, route, page):
    html = empty_page(page)
    if page == "results_past_end":
        # The API stops at page 100, before the end of vlr.gg's 675 pages.
        html = html.replace("675", "98")
    upstream.page = html
    response = await async_client.get(route)

    assert response.status_code == 200, response.text[:300]
    assert events(caplog) == []
    data = response.json()["data"]
    rows = data
    if isinstance(data, dict):
        rows = data.get("segments", data.get("players", data.get("teams", [])))
    if isinstance(rows, dict):  # search
        rows = [hit for hits in rows["results"].values() for hit in hits]
    assert rows == []


async def test_real_stats_page_without_players_is_good_data(upstream):
    """The saved page has its own filters, so it is checked below the route."""
    from selectolax.lexbor import LexborHTMLParser

    from utils.page_checks import require_anchor

    html = LexborHTMLParser(empty_page("stats_no_players"))
    assert html.css_first("table") is None
    require_anchor(html, "stats", "table", ".st-empty")


# A redesign usually keeps the page around the rows and changes the rows, as the
# search page did in late 2026. The page type is still recognisable then.
@pytest.mark.parametrize(
    ("route", "html"),
    [
        ("/v2/search?q=x", SEARCH.replace("sr-row", "result-row")),
        ("/v2/search?q=x", SEARCH.replace('data-acp="t2" href="/team/2/sentinels"', 'href="/t/2"')),
        ("/v3/matches?q=upcoming", HOME.replace("wf-module-item", "n-item")),
        ("/v3/matches?q=upcoming", HOME.replace("h-match-eta", "h-eta")),
        ("/v3/matches?q=live_score", HOME.replace("wf-module-item", "n-item")),
        ("/v3/matches?q=upcoming", HOME.replace("/501/", "/game/")),
        ("/v2/event/9/agents", AGENTS.replace("pr-global-row", "n-row")),
        ("/v2/event/9/agents", AGENTS.replace("pr-matrix-row", "n-row")),
        ("/v2/event/9/agents?exclude=552", AGENTS),
        ("/v2/event/3163/pickem", empty_page("event_unstarted")),
        ("/v2/team/10/schedule", TEAM + '<a href="/9/a-vs-b-cup">x</a>'),
        ("/v2/team/10/schedule", TEAM + '<a class="wf-card m-item" href="/game/a-vs-b">x</a>'),
        ("/v2/player/20/matches", '<div class="player-header"></div>' + "x" * 120),
        ("/v2/match/501/logs?game_id=285688", LOGS_TAB_HTML.replace("lg-round", "n-round")),
        ("/v2/match/501/logs?game_id=285688", LOGS_TAB_HTML.replace("vm-stats-game mod-active", "vm-stats-game")),
        ("/v2/match/501/logs?game_id=285688", GAMES_NAV + LOGS_TAB_HTML.replace("vm-stats-game mod-active", "vm-stats-game")),
        ("/v3/news", NEWS_HTML.replace("Article title", "")),
        ("/v3/matches?q=live_score", MIXED_HOME.replace("/500/", "/game/")),
        ("/v3/events?q=live", LIVE_EVENTS.replace("wf-module wf-card mod-sidebar", "n-card", 1)),
        ("/v3/events?q=live", LIVE_EVENTS.replace('class="event-item" href="/event/7', 'class="n-item" href="/event/7')),
        ("/v3/events?q=live", LIVE_EVENTS.replace("/event/7/", "/cup/")),
        ("/v3/matches?q=results", MATCH_LIST.replace("match-item", "n-item")),
        ("/v3/matches?q=results", MATCH_LIST.replace("/502/", "/match/")),
        ("/v3/matches?q=upcoming_extended", MATCH_LIST.replace("wf-module-item", "n-item")),
        ("/v3/matches?q=upcoming_extended", MATCH_LIST.replace("wf-card", "n-card")),
        ("/v3/news", empty_page("news_past_end")),
        (
            "/v3/events",
            empty_page("events_past_end").replace(
                "upcoming events", '<a class="n-event" href="/event/9/cup">Cup</a>'
            ),
        ),
        ("/v3/events/3163/matches", empty_page("event_matches_none") + '<a href="/9/a-vs-b">x</a>'),
        ("/v2/event/3163/news", empty_page("event_news_none") + '<a href="/9/story">x</a>'),
        ("/v3/events/3163/stats", empty_page("event_unstarted")),
        ("/v2/event/3163/agents", empty_page("event_unstarted")),
        ("/v2/rankings?region=na", RANKINGS_HTML.replace("rank-item", "n-rank") + '<h1 class="wf-tmp-h">R</h1><a href="/team/1/a">A</a>'),
        ("/v2/team/10/matches", TEAM + '<a href="/9/a-vs-b">x</a>'),
        ("/v2/team/10/transactions", TEAM + '<a href="/player/9/ace">x</a>'),
        ("/v2/team/10/stats", TEAM),
        ("/v2/team/10/stats", TEAM_STATS.replace("mod-team-maps", "n-maps")),
        ("/v2/team/10/stats", TEAM_STATS.replace("<tr>" + "<td>1</td>" * 14 + "</tr>", "")),
        ("/v2/team/10/stats", TEAM_STATS.replace("<td>1</td>" * 14, "<td>1</td>" * 9)),
        ("/v3/matches?q=upcoming", MIXED_HOME.replace("mod-upcoming", "mod-next")),
        ("/v3/matches?q=live_score", MIXED_HOME.replace("mod-live", "mod-now")),
        ("/v3/matches?q=results&from_page=73&to_page=73", empty_page("results_past_end").replace("btn mod-page", "n-page")),
        ("/v3/matches?q=results&from_page=73&to_page=73", '<div class="action-container-pages"></div>' + "x" * 120),
        ("/v3/stats?region=all&timespan=30", "<table><tr><td>Something else entirely</td></tr></table>" + "x" * 120),
        ("/v3/stats?region=all&timespan=30", "<table></table>" + "x" * 120),
        ("/v3/stats?region=all&timespan=30", make_stats_page(selected="all").replace("/player/1234/", "/p/")),
        ("/v2/player/20/matches", PLAYER + '<a href="/9/a-vs-b">x</a>'),
        ("/v3/stats?region=all&timespan=30", make_stats_page(selected="all").replace("table", "section")),
    ],
)
async def test_known_page_with_unknown_rows_is_an_error(async_client, upstream, route, html):
    upstream.page = html
    response = await async_client.get(route)

    assert response.status_code == 502, response.text[:300]


@pytest.mark.parametrize("route", ["/v3/matches/501", "/v2/match/501/logs", "/v3/news/501"])
async def test_a_forum_thread_id_is_not_found_rather_than_a_new_layout(
    async_client, upstream, caplog, route
):
    upstream.page = '<html><body><div class="thread-header">Thread</div>' + "x" * 120 + "</body></html>"
    response = await async_client.get(route)

    assert response.status_code == 404
    assert events(caplog) == []


async def test_a_game_of_another_match_is_not_found(async_client, upstream, caplog):
    """vlr.gg then shows the match with none of its maps active."""
    upstream.page = GAMES_NAV + LOGS_TAB_HTML.replace("vm-stats-game mod-active", "vm-stats-game")
    response = await async_client.get("/v2/match/501/logs?game_id=1")

    assert response.status_code == 404
    assert events(caplog) == []


async def test_an_unrecognised_tab_never_replaces_a_complete_match(async_client, upstream, caplog):
    """The per-map tabs are optional: an unknown one makes the payload partial."""
    from tests.test_match_detail_scraper import BASE_MATCH_HTML

    def serve(request):
        return httpx.Response(200, text=UNKNOWN_PAGE if "tab=" in str(request.url) else BASE_MATCH_HTML)

    http_client._client = httpx.AsyncClient(transport=httpx.MockTransport(serve))
    response = await async_client.get("/v3/matches/556")

    assert response.status_code == 200
    assert {event["page"] for event in events(caplog)} == {
        "match_detail_performance",
        "match_detail_economy",
    }
    assert cache_manager.make_cache_key("match_detail", "556", False) in cache_manager._last_good_partial


async def test_a_page_with_only_live_or_only_upcoming_matches_is_good_data(async_client, upstream):
    upstream.page = HOME
    assert (await async_client.get("/v3/matches?q=live_score")).json()["data"] == []
    cache_manager.clear_all()
    upstream.page = HOME.replace("mod-upcoming", "mod-live")
    assert (await async_client.get("/v3/matches?q=upcoming")).json()["data"] == []


async def test_live_events_are_read_from_their_own_section(async_client, upstream):
    upstream.page = LIVE_EVENTS
    assert [event["id"] for event in (await async_client.get("/v3/events?q=live")).json()["data"]] == [7]


async def test_team_news_without_matches_is_an_empty_schedule(async_client, upstream):
    upstream.page = TEAM + '<a class="wf-module-item" href="/9/alpha-signs-ace">News</a>'
    response = await async_client.get("/v2/team/10/schedule")
    assert response.status_code == 200
    assert response.json()["data"]["segments"] == []


async def test_one_odd_homepage_row_is_logged_and_the_rest_is_served(async_client, upstream, caplog):
    upstream.page = MIXED_HOME.replace("mod-live", "mod-postponed")
    response = await async_client.get("/v3/matches?q=upcoming")

    assert [match["id"] for match in response.json()["data"]] == [501]
    assert events(caplog) == [
        {"event": "dropped_row", "resource": "upcoming", "reason": "neither live nor upcoming"}
    ]


# --- logging -----------------------------------------------------------------


async def test_no_log_line_carries_what_the_caller_sent(async_client, upstream, caplog):
    """Search text, ids and URLs stay out of every logger, httpx's included."""
    with caplog.at_level(logging.INFO):
        for page in (UNKNOWN_PAGE, "<html></html>"):
            upstream.page = page
            for route in (
                "/v2/search?q=needle-in-the-logs",
                "/v3/matches/987654321",
                "/v2/player/987654321",
                "/v2/team/987654321",
                "/v2/team/987654321/matches",
                "/v3/events/987654321",
                "/v3/news/987654321",
                "/v3/matches?q=results&from_page=73&to_page=73&request_delay=4.3&max_retries=2",
            ):
                circuit_breaker.reset()
                await async_client.get(route)

    # The test client is httpx too, so main.py's setting is what keeps it quiet.
    assert "missing_anchor" in caplog.text
    assert "Empty response body" in caplog.text
    assert not re.search(r"\d/\d|backoff", caplog.text), "retry limit or delay logged"
    for secret in ("needle-in-the-logs", "987654321", "https://", "73", "4.3"):
        assert secret not in "\n".join(record.getMessage() for record in caplog.records)


def test_httpx_request_lines_are_off():
    assert logging.getLogger("httpx").getEffectiveLevel() >= logging.WARNING


async def test_cooldown_and_circuit_each_log_one_event(monkeypatch, caplog):
    async def no_sleep(_delay):
        return None

    monkeypatch.setattr("utils.http_client.asyncio.sleep", no_sleep)
    circuit_breaker.reset()
    url = "https://example.test/secret-path"
    status = 500
    client = httpx.AsyncClient(
        transport=httpx.MockTransport(lambda _r: httpx.Response(status, text="x" * 200))
    )

    for _ in range(circuit_breaker.fail_max):
        await fetch_with_retries(url, client=client, max_retries=1)
    circuit_breaker.record_failure(url)  # a request that was already in flight
    assert [event["event"] for event in events(caplog)] == ["circuit_opened"]

    caplog.clear()
    circuit_breaker.reset()
    status = 429
    await fetch_with_retries(url, client=client, max_retries=1)
    upstream_guard.record_pushback(url, None)
    assert events(caplog) == [
        {"event": "cooldown", "upstream_status": 429, "pause_seconds": round(upstream_guard.cooldown_base)}
    ]
    assert "secret-path" not in caplog.text
    circuit_breaker.reset()


async def test_a_tiny_body_raises_after_its_retries_and_counts_as_one_failure(monkeypatch):
    async def no_sleep(_delay):
        return None

    monkeypatch.setattr("utils.http_client.asyncio.sleep", no_sleep)
    circuit_breaker.reset()
    fake = Upstream()
    fake.page = "tiny"
    client = httpx.AsyncClient(transport=httpx.MockTransport(fake))

    with pytest.raises(EmptyBodyError):
        await fetch_with_retries("https://example.test/a", client=client, max_retries=3)

    assert fake.requests == 3
    assert circuit_breaker._failures["example.test"] == 1
    circuit_breaker.reset()


def test_v3_adapters_log_each_row_they_drop(caplog):
    from api.v3_adapters import adapt_event_list, adapt_match_list, adapt_news_archive, adapt_stats

    matches, _meta = adapt_match_list(
        {"segments": [{"match": {"match_id": "", "url": "secret"}}, {"match": None}]}, query="results"
    )
    adapt_event_list({"segments": [{"event_id": "secret"}]}, 1)
    adapt_news_archive({"segments": [{"article_id": "secret"}]})
    adapt_stats({"segments": [{"player_id": "secret"}]})

    assert matches == []
    assert [(event["event"], event["resource"]) for event in events(caplog)] == [
        ("dropped_row", "v3_matches"),
        ("dropped_row", "v3_matches"),
        ("dropped_row", "v3_events"),
        ("dropped_row", "v3_news"),
        ("dropped_row", "v3_stats"),
    ]
    assert "secret" not in caplog.text
