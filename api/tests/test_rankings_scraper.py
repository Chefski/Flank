import httpx
import pytest
from fastapi import HTTPException
from selectolax.lexbor import LexborHTMLParser as HTMLParser

from api.scrapers.rankings import (
    _extract_last_played_summary,
    _extract_ranked_team_id,
    _extract_ranked_team_name,
    vlr_rankings,
)
from utils.cache_manager import cache_manager
from utils.constants import CACHE_TTL_RANKINGS, CACHE_TTL_STALE_FALLBACK_EDGE

RANKINGS_HTML = """
<html>
  <body>
    <div class="rank-item wf-card fc-flex">
      <div class="rank-item-rank-num">1</div>
      <a href="/team/1034/nrg" data-sort-value="NRG" class="rank-item-team fc-flex">
        <img src="//owcdn.net/img/team.png" alt="NRG">
        <div class="ge-text">
          NRG
          <span class="ge-text-light">#Z5K</span>
          <div class="rank-item-team-country">United States</div>
        </div>
      </a>
      <div class="rank-item-rating">1916</div>
      <div class="rank-item-streak"><span>1L</span></div>
      <a data-sort-value="9172" class="rank-item-last fc-flex" href="/626550/example-match">
        <div>6d ago</div>
        <div>
          <span class="rank-item-last-vs">vs.</span>
          <img src="//owcdn.net/img/opponent.png" alt="Paper Rex">
          <span style="font-weight: 700;">Paper Rex</span>
        </div>
      </a>
      <div class="rank-item-record">47-24</div>
      <div class="rank-item-record">166-85</div>
      <div class="rank-item-earnings">$2,125,500</div>
    </div>
  </body>
</html>
"""

DARK_RANKINGS_HTML = RANKINGS_HTML.replace(
    "//owcdn.net/img/team.png",
    "//owcdn.net/img/team-dark.png",
).replace(
    "//owcdn.net/img/opponent.png",
    "//owcdn.net/img/opponent-dark.png",
)


FALLBACK_ROW_HTML = """
<div class="rank-item wf-card fc-flex">
  <a class="rank-item-team fc-flex" href="/team/1/example">
    <div class="ge-text">
      Team Liquid
      <span class="ge-text-light">#ABC</span>
      <div class="rank-item-team-country">Brazil</div>
    </div>
  </a>
  <a class="rank-item-last fc-flex" href="/match/1">
    <div>22h ago</div>
    <div>
      <span class="rank-item-last-vs">vs.</span>
      <span style="font-weight: 700;">Evil Geniuses</span>
    </div>
  </a>
</div>
"""


class FakeResponse:
    def __init__(self, status_code: int, text: str):
        self.status_code = status_code
        self.text = text
        self.content = text.encode("utf-8")
        self.headers: dict = {}


class FakeAsyncClient:
    def __init__(self, light_response: FakeResponse, dark_response: FakeResponse | None = None):
        self.light_response = light_response
        self.dark_response = dark_response or light_response
        self.calls = []
        self.request_headers = []

    async def get(self, url: str, timeout=None, headers=None):
        self.calls.append((url, timeout))
        self.request_headers.append(headers)
        if headers and "%3A1%7D" in headers.get("Cookie", ""):
            return self.dark_response
        return self.light_response


@pytest.mark.anyio
async def test_vlr_rankings_preserves_current_output_shape(monkeypatch):
    cache_manager.clear_all()
    client = FakeAsyncClient(
        FakeResponse(200, RANKINGS_HTML),
        FakeResponse(200, DARK_RANKINGS_HTML),
    )

    monkeypatch.setattr("api.scrapers.rankings.get_http_client", lambda: client)

    data = await vlr_rankings("na")

    assert data == {
        "data": {
            "status": 200,
            "segments": [
                {
                    "rank": "1",
                    "team": "NRG",
                    "team_id": 1034,
                    "country": "United States",
                    "rating": "1916",
                    "streak": "1L",
                    "last_played": "6d ago",
                    "last_played_team": "vs. Paper Rex",
                    "last_played_team_logo": "//owcdn.net/img/opponent.png",
                    "last_played_team_logo_light": "//owcdn.net/img/opponent.png",
                    "last_played_team_logo_dark": "//owcdn.net/img/opponent-dark.png",
                    "record": "47-24",
                    "recent_record": "166-85",
                    "earnings": "$2,125,500",
                    "logo": "//owcdn.net/img/team.png",
                    "logo_light": "//owcdn.net/img/team.png",
                    "logo_dark": "//owcdn.net/img/team-dark.png",
                }
            ],
        }
    }
    assert client.calls == [
        ("https://www.vlr.gg/rankings/north-america", httpx.USE_CLIENT_DEFAULT),
        ("https://www.vlr.gg/rankings/north-america", httpx.USE_CLIENT_DEFAULT),
    ]
    assert {headers["Cookie"] for headers in client.request_headers} == {
        "settings=%7B%22dark_mode%22%3A0%7D",
        "settings=%7B%22dark_mode%22%3A1%7D",
    }
    cache_manager.clear_all()


EMPTY_RANKINGS_HTML = "<html><body><h1 class='wf-tmp-h'>Rankings: Europe</h1></body></html>"


def _serve_pages(monkeypatch, *pages: str) -> list[str]:
    """Answer each rankings fetch with the next page; the returned list is what is left."""
    remaining = list(pages)

    async def fake_fetch_theme_variants(url, *, client=None):
        response = FakeResponse(200, remaining.pop(0))
        return response, response

    monkeypatch.setattr("api.scrapers.rankings.fetch_theme_variants", fake_fetch_theme_variants)
    monkeypatch.setattr("api.scrapers.rankings.get_http_client", lambda: object())
    return remaining


@pytest.fixture
def clean_cache():
    cache_manager.clear_all()
    yield
    cache_manager.clear_all()


@pytest.mark.anyio
async def test_a_rankings_page_without_teams_is_fetched_again(monkeypatch, clean_cache):
    _serve_pages(monkeypatch, EMPTY_RANKINGS_HTML, RANKINGS_HTML)

    data = await vlr_rankings("eu")

    assert [row["team"] for row in data["data"]["segments"]] == ["NRG"]


@pytest.mark.anyio
async def test_rankings_without_teams_fail_and_are_not_cached(monkeypatch, clean_cache):
    _serve_pages(monkeypatch, EMPTY_RANKINGS_HTML, EMPTY_RANKINGS_HTML, RANKINGS_HTML)

    with pytest.raises(HTTPException) as error:
        await vlr_rankings("eu")
    assert error.value.status_code == 502

    data = await vlr_rankings("eu")
    assert [row["team"] for row in data["data"]["segments"]] == ["NRG"]


@pytest.mark.anyio
async def test_rankings_without_teams_do_not_replace_the_last_good_list(monkeypatch, clean_cache):
    _serve_pages(monkeypatch, RANKINGS_HTML, EMPTY_RANKINGS_HTML, EMPTY_RANKINGS_HTML)
    good = await vlr_rankings("eu")
    cache_manager.invalidate(CACHE_TTL_RANKINGS, "rankings", "eu")

    assert await vlr_rankings("eu") == good


@pytest.mark.anyio
async def test_the_split_latin_america_region_may_be_empty(monkeypatch, clean_cache):
    remaining = _serve_pages(monkeypatch, EMPTY_RANKINGS_HTML, EMPTY_RANKINGS_HTML)

    assert (await vlr_rankings("la"))["data"]["segments"] == []
    assert len(remaining) == 1  # no second request


def test_rankings_helpers_fall_back_to_structured_text_nodes():
    row = HTMLParser(FALLBACK_ROW_HTML).css_first("div.rank-item")

    assert _extract_ranked_team_name(row) == "Team Liquid"
    assert _extract_last_played_summary(row) == (
        "22h ago",
        "vs. Evil Geniuses",
        "",
    )


def test_ranked_team_id_comes_from_the_team_link():
    row = HTMLParser(FALLBACK_ROW_HTML).css_first("div.rank-item")
    assert _extract_ranked_team_id(row.css_first("a.rank-item-team")) == 1

    no_href = HTMLParser('<a class="rank-item-team">X</a>').css_first("a")
    assert _extract_ranked_team_id(no_href) is None
    assert _extract_ranked_team_id(None) is None


NO_PERIOD_HTML = """
<h1 class="wf-tmp-h"><span>Valorant Team Rankings:&nbsp; North America</span></h1>
<div style="text-align: center; margin: 50px 0;">
    No data available for this period
</div>
"""


@pytest.mark.anyio
async def test_empty_period_is_success_and_does_not_hide_recovery(async_client, monkeypatch, clean_cache):
    remaining = _serve_pages(monkeypatch, NO_PERIOD_HTML, NO_PERIOD_HTML)
    response = await async_client.get("/v2/rankings?region=na")
    assert response.status_code == 200
    assert response.json()["data"]["segments"] == []
    assert "x-data-stale" not in response.headers
    assert f"s-maxage={CACHE_TTL_STALE_FALLBACK_EDGE}," in response.headers["cache-control"]
    assert cache_manager.last_good("rankings", "na") is None
    assert remaining == [NO_PERIOD_HTML]
    _serve_pages(monkeypatch, RANKINGS_HTML)
    assert (await vlr_rankings("na"))["data"]["segments"][0]["team"] == "NRG"


@pytest.mark.anyio
async def test_empty_period_preserves_last_good_rankings(async_client, monkeypatch, clean_cache):
    _serve_pages(monkeypatch, RANKINGS_HTML, NO_PERIOD_HTML, NO_PERIOD_HTML)
    good = await vlr_rankings("na")
    cache_manager.invalidate(CACHE_TTL_RANKINGS, "rankings", "na")
    response = await async_client.get("/v2/rankings?region=na")
    assert response.status_code == 200
    assert response.headers["x-data-stale"] == "1"
    assert f"s-maxage={CACHE_TTL_STALE_FALLBACK_EDGE}," in response.headers["cache-control"]
    assert response.json()["data"] == good["data"]
    assert cache_manager.last_good("rankings", "na") == good
    assert cache_manager.get(CACHE_TTL_RANKINGS, "rankings", "na") is None


@pytest.mark.anyio
@pytest.mark.parametrize("html", [
    "<div>No data available for this period</div>",
    NO_PERIOD_HTML.replace("Team Rankings", "Team Stats"),
    NO_PERIOD_HTML + '<a href="/team/123/new-layout">Team</a>',
    EMPTY_RANKINGS_HTML + "<script>No data available for this period</script>",
])
async def test_empty_period_does_not_mask_unrecognised_layouts(monkeypatch, clean_cache, html):
    _serve_pages(monkeypatch, html, html)
    with pytest.raises(HTTPException) as error:
        await vlr_rankings("na")
    assert error.value.status_code == 502
