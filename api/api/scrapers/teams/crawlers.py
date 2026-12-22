"""
Team scraper orchestrators for VLR.GG.

Provides async scraper functions:
  - vlr_team: team profile (header, rating, roster, event placements)
  - vlr_team_stats: per-map statistics
  - vlr_team_matches: paginated match history
  - vlr_team_transactions: roster transaction log
  - vlr_team_roster: grouped roster by category (active/staff/former/benched)
  - vlr_team_schedule: upcoming matches from team page sidebar
"""
import logging
import re

from fastapi import HTTPException

from utils.cache_manager import cache_manager
from utils.constants import (
    CACHE_TTL_TEAM,
    CACHE_TTL_TEAM_MATCHES,
    CACHE_TTL_TEAM_ROSTER,
    CACHE_TTL_TEAM_SCHEDULE,
    CACHE_TTL_TEAM_STATS,
    CACHE_TTL_TEAM_TRANSACTIONS,
    TEAM_PAGE_TTL,
    VLR_TEAM_URL,
)
from utils.error_handling import handle_scraper_errors
from utils.html_parsers import add_image_variants, find_elements_by_selectors, parse_html
from utils.http_client import fetch_theme_variants, fetch_with_retries, get_http_client
from utils.page_checks import (
    MATCH_LINK,
    MATCH_OR_NEWS_LINK,
    PLAYER_LINK,
    has_links,
    reject_page,
    require_anchor,
    require_readable,
)
from utils.shared_pages import SharedPage, shared_pages
from utils.structured_log import log_dropped_row
from utils.team_logos import team_logo_store

from .parsers import (
    _normalize_ws,
    _parse_event_placements,
    _parse_grouped_roster,
    _parse_rating_info,
    _parse_roster,
    _parse_team_fixture,
    _parse_team_header,
    _parse_team_match_item,
    _parse_transaction_item,
    _text,
)

logger = logging.getLogger(__name__)


def _team_page_lifetime(light_html: str) -> int:
    """A page without a team header is not recognised, so it is not kept."""
    return TEAM_PAGE_TTL if "team-header" in light_html else 0


async def _team_page(team_id: str) -> SharedPage:
    """The team page for the parts that need no dark logos (roster, schedule).

    vlr.gg's default theme is the light one, so the copy the profile fetched
    serves here too.
    """
    async def fetch():
        return await fetch_with_retries(f"{VLR_TEAM_URL}/{team_id}", client=get_http_client()), None

    return await shared_pages.get(f"team:{team_id}", fetch, lifetime=_team_page_lifetime)


@handle_scraper_errors
async def vlr_team_stats(team_id: str, date_start: str = "") -> dict:
    """Scrape per-map statistics from the team stats page.

    ``date_start`` (YYYY-MM-DD) restricts the window to matches played on or
    after that day; vlr.gg only honours it as a query parameter, not via a
    timespan. Empty means the full career record.
    """
    cache_key = ("team_stats", team_id, date_start)

    async def build():
        url = f"{VLR_TEAM_URL}/stats/{team_id}/"
        if date_start:
            url = f"{url}?date_start={date_start}"
        client = get_http_client()
        resp = await fetch_with_retries(url, client=client)
        status = resp.status_code

        if status >= 400:
            logger.warning("Non-200 response %d for team stats", status)
            raise HTTPException(
                status_code=status,
                detail=f"VLR.GG returned status {status} for team stats {team_id}",
            )

        html = parse_html(resp.text)
        require_anchor(html, "team_stats", ".team-header")
        # The table lists every map even when the team played none of them.
        require_anchor(html, "team_stats", "table.wf-table.mod-team-maps")
        rows = html.css("table.wf-table.mod-team-maps tbody tr")
        maps: list[dict] = []

        for row in rows:
            tds = row.css("td")
            if len(tds) < 13:
                log_dropped_row("team_stats", "too few cells")
                continue

            map_raw = _text(tds[0])
            m = re.match(r"(.+?)\s*\((\d+)\)", map_raw)
            map_name = m.group(1).strip() if m else map_raw
            map_games = m.group(2) if m else ""

            maps.append({
                "map": _normalize_ws(map_name),
                "games": int(map_games) if map_games.isdigit() else 0,
                "win_pct": _text(tds[2]),
                "wins": int(_text(tds[3])) if _text(tds[3]).isdigit() else 0,
                "losses": int(_text(tds[4])) if _text(tds[4]).isdigit() else 0,
                "atk_first": int(_text(tds[5])) if _text(tds[5]).isdigit() else 0,
                "def_first": int(_text(tds[6])) if _text(tds[6]).isdigit() else 0,
                "atk_rwin_pct": _text(tds[7]),
                "atk_rw": int(_text(tds[8])) if _text(tds[8]).isdigit() else 0,
                "atk_rl": int(_text(tds[9])) if _text(tds[9]).isdigit() else 0,
                "def_rwin_pct": _text(tds[10]),
                "def_rw": int(_text(tds[11])) if _text(tds[11]).isdigit() else 0,
                "def_rl": int(_text(tds[12])) if _text(tds[12]).isdigit() else 0,
            })

        if not maps:
            reject_page("team_stats", "table.wf-table.mod-team-maps tbody tr")

        return {"data": {"status": status, "segments": maps}}

    return await cache_manager.get_or_create_async(CACHE_TTL_TEAM_STATS, build, *cache_key)


@handle_scraper_errors
async def vlr_team(team_id: str) -> dict:
    """Scrape a team profile page from VLR.GG."""
    cache_key = ("team", team_id)

    async def build():
        async def fetch():
            return await fetch_theme_variants(
                f"{VLR_TEAM_URL}/{team_id}", client=get_http_client()
            )

        page = await shared_pages.get(
            f"team:{team_id}", fetch, lifetime=_team_page_lifetime, themed=True
        )
        status = page.status_code

        if status >= 400:
            logger.warning("Non-200 response %d for team", status)
            raise HTTPException(
                status_code=status,
                detail=f"VLR.GG returned status {status} for team {team_id}",
            )

        html = parse_html(page.light)
        require_anchor(html, "team", ".team-header .team-header-name")
        dark_html = parse_html(page.dark)

        header_info = _parse_team_header(html, team_id)
        add_image_variants(
            header_info,
            _parse_team_header(dark_html, team_id),
        )
        team_logo_store.record_team({**header_info, "id": header_info.get("id") or team_id})
        rating = _parse_rating_info(html)
        roster = _parse_roster(html)
        event_placements, total_winnings = _parse_event_placements(html)

        segment = {
            **header_info,
            "rating": rating,
            "roster": roster,
            "event_placements": event_placements,
            "total_winnings": total_winnings,
        }

        return {"data": {"status": status, "segments": [segment]}}

    return await cache_manager.get_or_create_async(CACHE_TTL_TEAM, build, *cache_key)


@handle_scraper_errors
async def vlr_team_matches(team_id: str, page: int = 1) -> dict:
    """Scrape the paginated match history for a team from VLR.GG."""
    page = max(1, min(page, 100))
    cache_key = ("team_matches", team_id, page)

    async def build():
        url = f"{VLR_TEAM_URL}/matches/{team_id}/?page={page}"
        client = get_http_client()
        resp = await fetch_with_retries(url, client=client)
        status = resp.status_code

        if status >= 400:
            logger.warning("Non-200 response %d for team matches", status)
            raise HTTPException(
                status_code=status,
                detail=(
                    f"VLR.GG returned status {status} for team matches "
                    f"{team_id} page {page}"
                ),
            )

        html = parse_html(resp.text)
        require_anchor(html, "team_matches", ".team-header")
        matches: list[dict] = []

        items = find_elements_by_selectors(
            html, ["a.wf-card.m-item", ".wf-card a.m-item", "a.m-item"]
        )

        if not items and has_links(html, MATCH_OR_NEWS_LINK):
            reject_page("team_matches", "a.m-item")

        for item in items:
            try:
                parsed = _parse_team_match_item(
                    item,
                    team_id=team_id,
                    page=page,
                )
                if parsed is not None:
                    matches.append(parsed)
            except Exception as exc:
                log_dropped_row("team_matches", type(exc).__name__)

        require_readable(
            "team_matches", len(items), sum(1 for match in matches if match["match_id"])
        )

        return {
            "data": {
                "status": status,
                "segments": matches,
                "meta": {
                    "page": page,
                    "record_schema": "match-list",
                    "team_id": team_id,
                },
            }
        }

    return await cache_manager.get_or_create_async(CACHE_TTL_TEAM_MATCHES, build, *cache_key)


@handle_scraper_errors
async def vlr_team_transactions(team_id: str) -> dict:
    """Scrape the roster transaction history for a team from VLR.GG."""
    cache_key = ("team_transactions", team_id)

    async def build():
        url = f"{VLR_TEAM_URL}/transactions/{team_id}/"
        client = get_http_client()
        resp = await fetch_with_retries(url, client=client)
        status = resp.status_code

        if status >= 400:
            logger.warning("Non-200 response %d for team transactions", status)
            raise HTTPException(
                status_code=status,
                detail=f"VLR.GG returned status {status} for team transactions {team_id}",
            )

        html = parse_html(resp.text)
        require_anchor(html, "team_transactions", ".team-header")
        transactions: list[dict] = []

        items = find_elements_by_selectors(
            html, ["tr.txn-item", ".txn-item", ".wf-card .txn-item"]
        )

        if not items:
            items = [
                row
                for row in html.css("tr")
                if row.css_first("a[href*='/player/']")
            ]

        if not items:
            content = html.css_first(".col.mod-1") or html.css_first(".col")
            if content:
                items = [
                    card
                    for card in content.css(".wf-card")
                    if card.css_first("a[href*='/player/']")
                ]
        if not items and has_links(html, PLAYER_LINK):
            reject_page("team_transactions", ".txn-item")

        for item in items:
            try:
                parsed = _parse_transaction_item(item)
                if parsed is not None:
                    transactions.append(parsed)
            except Exception as exc:
                log_dropped_row("team_transactions", type(exc).__name__)

        require_readable("team_transactions", len(items), len(transactions))

        return {"data": {"status": status, "segments": transactions}}

    return await cache_manager.get_or_create_async(CACHE_TTL_TEAM_TRANSACTIONS, build, *cache_key)


# ---------------------------------------------------------------------------
# Grouped roster scraper — splits roster into active / staff / former / benched
# and enriches former/benched players with transaction date spans.
# ---------------------------------------------------------------------------


@handle_scraper_errors
async def vlr_team_roster(team_id: str) -> dict:
    """Scrape the team profile roster categorized by status group.

    Fetches ``/team/{team_id}``, then ``/team/transactions/{team_id}/``.
    The roster is grouped into ``active``, ``staff``, ``former``, and
    ``benched``. Former and benched players are enriched with
    ``date_joined`` / ``date_left`` from the transaction log when a
    matching entry is found.

    Args:
        team_id: Numeric VLR.GG team identifier.

    Returns:
        Standard response dict with a single segment containing
        ``active``, ``staff``, ``former``, ``benched`` lists and a
        ``transactions`` list for raw reference.
    """
    cache_key = ("team_roster", team_id)

    async def build():
        page = await _team_page(team_id)
        status = page.status_code

        if status >= 400:
            logger.warning("Non-200 response %d for team roster", status)
            raise HTTPException(
                status_code=status,
                detail=f"VLR.GG returned status {status} for team roster {team_id}",
            )

        html = parse_html(page.light)
        require_anchor(html, "team_roster", ".team-header")
        grouped = _parse_grouped_roster(html)

        # Fetch transactions to enrich former/benched players
        transactions_result = None
        transactions: list[dict] = []
        try:
            transactions_result = await vlr_team_transactions(team_id)
        except Exception:
            pass

        tx_dates_by_name: dict[str, dict[str, str]] = {}
        if transactions_result:
            transactions = transactions_result.get("data", {}).get("segments", [])
            for tx in transactions:
                name = (tx.get("player") or {}).get("name", "").lower().strip()
                if not name:
                    continue
                if name not in tx_dates_by_name:
                    tx_dates_by_name[name] = {}
                date = tx.get("date", "")
                action = tx.get("action", "").lower()
                # Track earliest join and latest leave dates
                if any(kw in action for kw in ("join", "signed")):
                    cur = tx_dates_by_name[name].get("date_joined", "")
                    if not cur or date < cur:
                        tx_dates_by_name[name]["date_joined"] = date
                elif any(kw in action for kw in ("left", "released", "benched", "inactive", "depart")):
                    cur = tx_dates_by_name[name].get("date_left", "")
                    if not cur or date > cur:
                        tx_dates_by_name[name]["date_left"] = date

        for group_key in ("former", "benched"):
            for player in grouped[group_key]:
                name = player.get("alias", "").lower().strip()
                name_dates = tx_dates_by_name.get(name, {})
                if name_dates.get("date_joined"):
                    player["date_joined"] = name_dates["date_joined"]
                if name_dates.get("date_left"):
                    player["date_left"] = name_dates["date_left"]

        segment = {
            "active": grouped["active"],
            "staff": grouped["staff"],
            "former": grouped["former"],
            "benched": grouped["benched"],
            "transactions": transactions,
        }

        return {"data": {"status": status, "segments": [segment]}}

    return await cache_manager.get_or_create_async(
        CACHE_TTL_TEAM_ROSTER, build, *cache_key
    )


# ---------------------------------------------------------------------------
# Team schedule scraper — upcoming matches from the team profile sidebar
# ---------------------------------------------------------------------------


@handle_scraper_errors
async def vlr_team_schedule(team_id: str) -> dict:
    """Scrape upcoming matches listed on a team's profile page.

    Fetches ``/team/{team_id}`` and extracts match cards from the
    upcoming-matches section (sidebar or inline content).

    Args:
        team_id: Numeric VLR.GG team identifier.

    Returns:
        Standard response dict with ``"segments"`` list of fixture dicts.
    """
    cache_key = ("team_schedule", team_id)

    async def build():
        page = await _team_page(team_id)
        status = page.status_code

        if status >= 400:
            logger.warning("Non-200 response %d for team schedule", status)
            raise HTTPException(
                status_code=status,
                detail=f"VLR.GG returned status {status} for team schedule {team_id}",
            )

        html = parse_html(page.light)
        require_anchor(html, "team_schedule", ".team-header")
        fixtures: list[dict] = []

        # Try a sequence of selectors ordered by specificity
        items = find_elements_by_selectors(
            html,
            [
                "a.wf-card.m-item",
                "a.m-item",
                ".wf-card a.m-item",
            ],
        )

        if not items:
            content = html.css_first(".col.mod-1") or html.css_first(".col")
            if content:
                items = content.css("a[href*='/match/']")
        if not items and has_links(html, MATCH_LINK):
            reject_page("team_schedule", "a.m-item")

        for item in items:
            parsed = _parse_team_fixture(item)
            if parsed is not None:
                fixtures.append(parsed)
        require_readable(
            "team_schedule", len(items), sum(1 for fixture in fixtures if fixture["match_id"])
        )

        return {"data": {"status": status, "segments": fixtures}}

    return await cache_manager.get_or_create_async(
        CACHE_TTL_TEAM_SCHEDULE, build, *cache_key
    )
