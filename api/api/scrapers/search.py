"""
Scraper for VLR.GG search results.

Uses vlr.gg's built-in search endpoint to find teams, players, events,
and series by name. Results are categorized by entity type.
"""
from urllib.parse import quote_plus, urljoin

from utils.cache_manager import cache_manager
from utils.constants import CACHE_TTL_SEARCH, VLR_BASE_URL
from utils.error_handling import handle_scraper_errors, raise_for_upstream_status
from utils.html_parsers import extract_text_content, normalize_image_url, parse_html
from utils.http_client import fetch_with_retries, get_http_client
from utils.id_mapper import id_mapper
from utils.page_checks import has_any, reject_page, require_anchor, require_readable
from utils.structured_log import log_dropped_row

# A result row's ``data-acp`` attribute is a type letter followed by the vlr.gg
# id, e.g. "p9" (player), "t2" (team), "e2766" (event), "g99" (event series).
# It is the only reliable id source for a series, whose link can be a vanity
# path such as /vct-2026.
_ACP_TYPES = {"p": "player", "t": "team", "e": "event", "g": "series"}

def _is_positive_id(value: str) -> bool:
    return value.isdigit() and int(value) > 0


# Path heads of a result link: direct entity pages (/player/9/tenz) and the
# older search redirects (/search/r/eventgroup/14/idx).
_HREF_TYPES = {
    "player": "player",
    "team": "team",
    "event": "event",
    "series": "series",
    "eventgroup": "series",
}


def _type_and_id_from_acp(acp: str) -> tuple[str, str]:
    """Read (type, id) from a row's data-acp value, or ("", "") if unusable."""
    acp = acp.strip()
    entity_type = _ACP_TYPES.get(acp[:1], "")
    entity_id = acp[1:]
    if not entity_type or not _is_positive_id(entity_id):
        return "", ""
    return entity_type, entity_id


def _type_and_id_from_href(href: str) -> tuple[str, str]:
    """Read (type, id) from a result link, or ("", "") if unusable.

    /player/9/tenz              → ("player", "9")
    /series/89/vct-partner-...  → ("series", "89")
    /search/r/eventgroup/14/idx → ("series", "14")
    /vct-2026                   → ("", "")
    """
    parts = [p for p in href.split("?")[0].strip("/").split("/") if p]
    if len(parts) >= 3 and parts[:2] == ["search", "r"]:
        parts = parts[2:]
    if len(parts) < 2 or not _is_positive_id(parts[1]):
        return "", ""
    entity_type = _HREF_TYPES.get(parts[0], "")
    return (entity_type, parts[1]) if entity_type else ("", "")


@handle_scraper_errors
async def vlr_search(query: str) -> dict:
    """Search VLR.GG for teams, players, events, and series matching a query.

    Args:
        query: Search term (e.g., player name, team name, event keyword).

    Returns:
        Categorized results dict with players, teams, events keys. Every hit
        in ``events`` carries ``type`` ("event" or "series") and ``url``, the
        absolute vlr.gg URL of the result.
    """
    async def build():
        encoded = quote_plus(query.strip())
        url = f"{VLR_BASE_URL}/search/?q={encoded}&type=all"
        client = get_http_client()
        resp = await fetch_with_retries(url, client=client)
        status = resp.status_code
        raise_for_upstream_status(status, f"search for '{query}'")

        html = parse_html(resp.text)
        require_anchor(html, "search", ".sr")
        rows = html.css("a.sr-row")
        # vlr.gg says so when nothing matched (.sr-empty) and shows a bare form
        # for a blank query (.sr-start). No rows and neither of those means the
        # result markup changed.
        if not rows and not has_any(html, ".sr-empty", ".sr-start"):
            reject_page("search", "a.sr-row")

        players: list[dict] = []
        teams: list[dict] = []
        events: list[dict] = []

        # Each hit is an a.sr-row inside a per-type section (Players, Teams,
        # Series, Events).
        for row in rows:
            href = row.attributes.get("href") or ""
            entity_type, entity_id = _type_and_id_from_acp(row.attributes.get("data-acp") or "")
            if not entity_type:
                entity_type, entity_id = _type_and_id_from_href(href)
            if not entity_type:
                log_dropped_row("search", "no usable type and id")
                continue

            name_elem = row.css_first(".sr-name")
            name = extract_text_content(name_elem) if name_elem else ""
            if not name:
                log_dropped_row("search", "no name")
                continue

            desc_elem = row.css_first(".sr-sub")
            desc = extract_text_content(desc_elem) if desc_elem else ""

            img_elem = row.css_first("img.sr-thumb")
            img = normalize_image_url(img_elem.attributes.get("src") or "") if img_elem else ""

            # Status chip next to the name: "Completed", "Upcoming", "Coach", ...
            tag_elem = row.css_first(".sr-chip")
            tag = extract_text_content(tag_elem) if tag_elem else ""

            entry = {
                "id": entity_id,
                "name": name,
                "img": img,
                "description": desc,
                "tag": tag,
            }

            if entity_type == "player":
                players.append(entry)
            elif entity_type == "team":
                teams.append(entry)
                id_mapper.register_team(name, entity_id)
            else:
                # No link means no url: joining "" would point at the vlr.gg homepage.
                url = urljoin(VLR_BASE_URL, href) if href.strip() else ""
                events.append({**entry, "type": entity_type, "url": url})
                if entity_type == "event":
                    # A series id is not an event id; never map a name to it.
                    id_mapper.register_event(name, entity_id)

        require_readable("search", len(rows), len(players) + len(teams) + len(events))

        data = {
            "data": {
                "status": status,
                "segments": {
                    "query": query.strip(),
                    "results": {
                        "players": players,
                        "teams": teams,
                        "events": events,
                    },
                },
            }
        }
        return data

    return await cache_manager.get_or_create_async(
        CACHE_TTL_SEARCH, build, "search", query.strip().casefold()
    )
