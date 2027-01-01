import re

from utils.cache_headers import cap_edge_ttl, mark_stale
from utils.cache_manager import cache_manager
from utils.constants import CACHE_TTL_RANKINGS, CACHE_TTL_STALE_FALLBACK_EDGE, VLR_RANKINGS_URL
from utils.error_handling import handle_scraper_errors, raise_for_upstream_status, validate_region
from utils.html_parsers import add_image_variants, parse_html
from utils.http_client import fetch_theme_variants, get_http_client
from utils.page_checks import TEAM_LINK, reject_page, require_anchor, require_readable, require_rows
from utils.team_logos import team_logo_store

# vlr.gg split this region into la-n and la-s, so its page has no teams any more.
_REGIONS_WITHOUT_TEAMS = frozenset({"la"})


class _EmptyPeriod(Exception):
    """Leave the shared cache producer without storing an empty ranking list."""


def _normalize_text(value: str) -> str:
    """Collapse whitespace in scraped text values."""
    return re.sub(r"\s+", " ", value or "").strip()


def _extract_ranked_team_name(item) -> str:
    """Extract the ranked team name from structured DOM nodes."""
    team_link = item.css_first("a.rank-item-team")
    if not team_link:
        return ""

    candidates = [
        team_link.attributes.get("data-sort-value", ""),
    ]

    logo_img = team_link.css_first("img")
    if logo_img:
        candidates.append(logo_img.attributes.get("alt", ""))

    for candidate in candidates:
        normalized = _normalize_text(candidate)
        if normalized:
            return normalized

    team_text_elem = team_link.css_first("div.ge-text")
    if not team_text_elem:
        return _normalize_text(team_link.text())

    raw_text = _normalize_text(team_text_elem.text())
    removable_text = [
        _normalize_text(child.text())
        for child in team_text_elem.css("span.ge-text-light, div.rank-item-team-country")
    ]
    for child_text in removable_text:
        if child_text:
            raw_text = raw_text.replace(child_text, "", 1)

    return _normalize_text(raw_text)


_TEAM_HREF_ID = re.compile(r"/team/(\d+)(?:/|$)")


def _extract_ranked_team_id(team_link) -> int | None:
    """Extract the VLR team id from the ranked team's link (``/team/1034/nrg``)."""
    if not team_link:
        return None
    match = _TEAM_HREF_ID.search(team_link.attributes.get("href", "") or "")
    return int(match.group(1)) if match else None


def _extract_last_played_summary(item) -> tuple[str, str, str]:
    """Extract last-played time, opponent label, and opponent logo."""
    last_match = item.css_first("a.rank-item-last")
    if not last_match:
        return "", "", ""

    last_played = ""
    time_block = last_match.css_first("div")
    if time_block:
        last_played = _normalize_text(time_block.text())

    vs_elem = last_match.css_first(".rank-item-last-vs")
    vs_text = _normalize_text(vs_elem.text()) if vs_elem else ""

    opponent_logo = ""
    opponent_name = ""
    opponent_img = last_match.css_first("img")
    if opponent_img:
        opponent_logo = opponent_img.attributes.get("src", "")
        opponent_name = _normalize_text(opponent_img.attributes.get("alt", ""))

    if not opponent_name:
        for span in last_match.css("span"):
            span_text = _normalize_text(span.text())
            span_class = span.attributes.get("class", "")
            if span_text and "rank-item-last-vs" not in span_class:
                opponent_name = span_text
                break

    if not opponent_name:
        blocks = last_match.css("div")
        if len(blocks) > 1:
            trailing_text = _normalize_text(blocks[1].text())
            if trailing_text.startswith(vs_text):
                trailing_text = trailing_text[len(vs_text):]
            opponent_name = _normalize_text(trailing_text)

    if opponent_name and vs_text:
        last_played_team = _normalize_text(f"{vs_text} {opponent_name}")
    elif opponent_name:
        last_played_team = opponent_name
    else:
        last_played_team = ""

    return last_played, last_played_team, opponent_logo


def _parse_rankings(html) -> list[dict]:
    """Parse ranking rows from one appearance variant of the page."""
    result = []
    for item in html.css("div.rank-item"):
        rank_elem = item.css_first("div.rank-item-rank-num")
        rank = _normalize_text(rank_elem.text()) if rank_elem else ""
        team = _extract_ranked_team_name(item)
        team_link = item.css_first("a.rank-item-team")
        team_logo = team_link.css_first("img") if team_link else None
        logo = team_logo.attributes.get("src", "") if team_logo else ""
        logo = re.sub(r"/img/vlr/tmp/vlr.png", "", logo)
        country = _normalize_text(item.css_first("div.rank-item-team-country").text())
        last_played, last_played_team, last_played_team_logo = _extract_last_played_summary(item)

        record_elems = item.css("div.rank-item-record")
        record = _normalize_text(record_elems[0].text()) if record_elems else ""
        recent_record = _normalize_text(record_elems[1].text()) if len(record_elems) > 1 else ""

        earnings = _normalize_text(item.css_first("div.rank-item-earnings").text())

        rating_elem = item.css_first("div.rank-item-rating")
        rating = _normalize_text(rating_elem.text()) if rating_elem else ""

        streak_elem = item.css_first("div.rank-item-streak")
        streak = _normalize_text(streak_elem.text()) if streak_elem else ""

        result.append(
            {
                "rank": rank,
                "team": team,
                # Additive: older app builds ignore it; newer ones open the profile by id.
                "team_id": _extract_ranked_team_id(team_link),
                "country": country,
                "rating": rating,
                "streak": streak,
                "last_played": last_played,
                "last_played_team": last_played_team,
                "last_played_team_logo": last_played_team_logo,
                "record": record,
                "recent_record": recent_record,
                "earnings": earnings,
                "logo": logo,
            }
        )
    return result


@handle_scraper_errors
async def vlr_rankings(region_key):
    async def build():
        region_name = validate_region(region_key)
        url = f"{VLR_RANKINGS_URL}/{region_name}"

        client = get_http_client()
        # vlr.gg now and then serves a ranking page with its heading but no teams.
        # Cached, that blanks the region for an hour, so ask once more and then
        # fail, which serves the last good list and is never cached.
        for _ in range(2):
            light_resp, dark_resp = await fetch_theme_variants(url, client=client)
            status = light_resp.status_code
            raise_for_upstream_status(status, "rankings")

            html = parse_html(light_resp.text)
            require_anchor(html, "rankings", "div.rank-item", "h1.wf-tmp-h")
            require_rows(html, "rankings", "div.rank-item", TEAM_LINK)
            if html.css_first("div.rank-item") is not None:
                break
            heading = html.css_first("h1.wf-tmp-h")
            if heading and "Rankings" in heading.text() and any(
                _normalize_text(node.text(deep=False)) == "No data available for this period"
                for node in html.css("div")
            ):
                raise _EmptyPeriod
            if region_key in _REGIONS_WITHOUT_TEAMS:
                break
        else:
            reject_page("rankings", "div.rank-item")

        result = _parse_rankings(html)
        require_readable("rankings", len(result), sum(1 for row in result if row["team"]))
        dark_result = _parse_rankings(parse_html(dark_resp.text))
        dark_by_team = {item["team"]: item for item in dark_result if item["team"]}

        for index, item in enumerate(result):
            dark_item = dark_by_team.get(item["team"])
            if dark_item is None and index < len(dark_result):
                dark_item = dark_result[index]
            add_image_variants(item, dark_item)
            add_image_variants(item, dark_item, "last_played_team_logo")
            team_logo_store.record_team(item, name=item["team"])

        data = {"data": {"status": status, "segments": result}}

        return data

    try:
        return await cache_manager.get_or_create_async(
            CACHE_TTL_RANKINGS, build, "rankings", region_key
        )
    except _EmptyPeriod:
        # Apply hints per caller, outside the coalesced fetch. Neither response
        # should replace the last good list or extend its original lifetime.
        cap_edge_ttl(CACHE_TTL_STALE_FALLBACK_EDGE)
        saved = cache_manager.last_good("rankings", region_key)
        if saved is not None:
            mark_stale()
            return saved
        return {"data": {"status": 200, "segments": []}}
