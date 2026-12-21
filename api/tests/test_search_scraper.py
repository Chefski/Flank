"""Tests for the search scraper: result types, URLs and the cache key."""
import pytest

from api.scrapers.search import vlr_search
from utils.cache_manager import cache_manager


def _row(href: str, acp: str, name: str, sub: str = "", chip: str = "", alias: str = "") -> str:
    """One result row in vlr.gg's search markup (a.sr-row, Dec 2026)."""
    acp_attr = f' data-acp="{acp}"' if acp else ""
    alias_html = f'<span class="sr-alias">{alias}</span>' if alias else ""
    chip_html = f'<span class="sr-chip mod-completed">{chip}</span>' if chip else ""
    sub_html = f'<span class="sr-sub">{sub}</span>' if sub else ""
    return f"""
    <a class="sr-row" href="{href}"{acp_attr} data-acn="0" data-acq="q">
      <img class="sr-thumb" src="//owcdn.net/img/x.png" alt="" loading="lazy">
      <span class="sr-main">
        <span class="sr-title">
          <i class="flag mod-us"></i> <span class="sr-name">{name}</span>
          {alias_html} {chip_html}
        </span>
        {sub_html}
      </span>
      <span class="sr-count"><b>3</b> matches played</span>
    </a>"""


def _section(label: str, *rows: str) -> str:
    return f"""
    <div class="sr-section">
      <h2 class="wf-label mod-large sr-section-label">{label}</h2>
      <div class="wf-card mod-flush">{"".join(rows)}</div>
    </div>"""


# Built outside SEARCH_HTML because comments inside f-string replacement
# fields need Python 3.12+, and the API supports 3.11.
_EVENTS_SECTION = _section(
    "Events",
    _row("/event/2283/valorant-champions-2025", "e2283", "Valorant Champions 2025",
         sub="Sep 12 – Oct 5, 2025", chip="Completed"),
    _row("/search/r/event/2284/idx", "", "Legacy redirect link"),
    _row("/event/2285/no-name", "e2285", ""),
    # A malformed data-acp falls back to the link.
    _row("/event/2286/bad-acp", "e0", "Bad data-acp"),
    # No link at all: the hit keeps its id but gets no url.
    _row("", "e2287", "No link"),
)


SEARCH_HTML = f"""
<html><body>
  <div class="header-search"><form action="/search/"><input name="q"></form></div>
  <div class="sr">
    <h1 class="sr-query">Search: <span class="sr-query-term">q</span></h1>
    <div class="wf-filter wf-card mod-dark"><a class="wf-filter-item mod-active" href="/search/?q=q">All</a></div>
    <div class="sr-columns mod-two">
      <div class="sr-column">
        {_section("Players",
                  _row("/player/9/tenz", "p9", "TenZ", sub="Tyson Ngo"),
                  _row("/player/36945/tenzin", "p36945", "Tenzin", sub="Phuntsok Namgyal", chip="Coach",
                       alias="alias: Tenzou"))}
        {_section("Teams", _row("/team/2/sentinels", "t2", "Sentinels"))}
      </div>
      <div class="sr-column">
        {_section("Series",
                  _row("/vct-2026", "g86", "Valorant Champions Tour 2026", sub="Jan 15 – Oct 18, 2026",
                       chip="Completed"),
                  _row("/series/89/vct-partner-series-2026", "", "VCT Partner Series 2026"),
                  _row("/vct-2027", "", "Series with no usable id"))}
        {_EVENTS_SECTION}
      </div>
    </div>
  </div>
</body></html>
"""


class FakeResponse:
    def __init__(self, status_code: int, text: str):
        self.status_code = status_code
        self.text = text
        self.content = text.encode("utf-8")
        self.headers: dict = {}


@pytest.fixture
def fake_search(monkeypatch):
    cache_manager.clear_all()
    calls: list[str] = []
    registered: list[tuple[str, str]] = []

    async def fake_fetch(url, *, client=None, **kwargs):
        calls.append(url)
        return FakeResponse(200, SEARCH_HTML)

    monkeypatch.setattr("api.scrapers.search.fetch_with_retries", fake_fetch)
    monkeypatch.setattr("api.scrapers.search.get_http_client", lambda: object())
    monkeypatch.setattr(
        "api.scrapers.search.id_mapper.register_event",
        lambda name, event_id: registered.append((name, event_id)),
    )
    yield calls, registered
    cache_manager.clear_all()


@pytest.mark.anyio
async def test_rows_are_sorted_by_type_with_name_sub_chip_and_thumb(fake_search):
    data = await vlr_search("tenz")
    results = data["data"]["segments"]["results"]

    assert results["players"] == [
        {"id": "9", "name": "TenZ", "img": "https://owcdn.net/img/x.png",
         "description": "Tyson Ngo", "tag": ""},
        # The alias and chip sit beside the name; neither leaks into it.
        {"id": "36945", "name": "Tenzin", "img": "https://owcdn.net/img/x.png",
         "description": "Phuntsok Namgyal", "tag": "Coach"},
    ]
    assert [(t["id"], t["name"], t["description"]) for t in results["teams"]] == [("2", "Sentinels", "")]
    # Team and player hits carry no type or url.
    assert "type" not in results["teams"][0]
    assert "type" not in results["players"][0]


@pytest.mark.anyio
async def test_event_hits_carry_their_type_and_absolute_url(fake_search):
    _calls, registered = fake_search

    data = await vlr_search("champions")
    events = data["data"]["segments"]["results"]["events"]

    assert [(hit["id"], hit["type"], hit["url"]) for hit in events] == [
        # A vanity series link has no id in its path; data-acp supplies it.
        ("86", "series", "https://www.vlr.gg/vct-2026"),
        # Without data-acp, the id and type come from the link.
        ("89", "series", "https://www.vlr.gg/series/89/vct-partner-series-2026"),
        ("2283", "event", "https://www.vlr.gg/event/2283/valorant-champions-2025"),
        ("2284", "event", "https://www.vlr.gg/search/r/event/2284/idx"),
        ("2286", "event", "https://www.vlr.gg/event/2286/bad-acp"),
        ("2287", "event", ""),
    ]
    assert events[0]["description"] == "Jan 15 – Oct 18, 2026"
    assert events[0]["tag"] == "Completed"
    # Only real events may be mapped to an event id.
    assert registered == [
        ("Valorant Champions 2025", "2283"),
        ("Legacy redirect link", "2284"),
        ("Bad data-acp", "2286"),
        ("No link", "2287"),
    ]


@pytest.mark.anyio
async def test_search_cache_key_ignores_case_and_surrounding_space(fake_search):
    calls, _registered = fake_search

    first = await vlr_search("Champions ")
    second = await vlr_search("  CHAMPIONS")

    assert second is first
    assert len(calls) == 1
