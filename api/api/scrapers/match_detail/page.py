"""One shared fetch of a match page for every scraper that reads it."""

from datetime import timedelta

from utils.constants import (
    MATCH_PAGE_IMMINENT_SECONDS,
    MATCH_PAGE_TTL_FINAL,
    MATCH_PAGE_TTL_LIVE,
    MATCH_PAGE_TTL_SCHEDULED,
)
from utils.html_parsers import HTMLParser, parse_eta_to_timedelta, parse_html
from utils.shared_pages import SharedPage, shared_pages

from .parsers import _is_live, _parse_match_header


def is_final(html: HTMLParser) -> bool:
    """True when the match header says the match is over."""
    return _parse_match_header(html)["status"].strip().lower() in ("final", "completed")


def match_page_lifetime(light_html: str) -> int:
    """Seconds a match page may be reused, from the status in its header.

    A match about to start, or a page without a recognisable status, gets 0: it
    is only shared between concurrent callers, so nobody is told that a match
    which has just gone live is still scheduled.
    """
    html = parse_html(light_html)
    if _is_live(html):
        return MATCH_PAGE_TTL_LIVE
    if is_final(html):
        return MATCH_PAGE_TTL_FINAL
    eta = parse_eta_to_timedelta(_parse_match_header(html)["status"])
    if eta is not None and eta >= timedelta(seconds=MATCH_PAGE_IMMINENT_SECONDS):
        return MATCH_PAGE_TTL_SCHEDULED
    return 0


async def get_match_page(match_id: str, fetch, *, themed: bool = True, **options) -> SharedPage:
    """The match page, shared across live scores, logos, detail and replays.

    See ``SharedPages.get`` for ``fetch`` and the remaining options.
    """
    return await shared_pages.get(
        f"match:{match_id}", fetch, lifetime=match_page_lifetime, themed=themed, **options
    )
