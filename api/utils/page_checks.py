"""Tell a vlr.gg page we understand from one we do not, before parsing it.

A selector that matches nothing looks exactly like a page with nothing on it, so
a redesign used to come back as ``200`` with empty data, get cached, and replace
the last good copy. Scrapers call these checks first. A failed check logs a
``missing_anchor`` event and raises ``UpstreamLayoutError``, a 502, which
``CacheManager.with_stale_fallback`` answers with the last good payload.

A wrong check takes a working endpoint down, so every anchor used here was
confirmed on real pages in December 2026, including the empty ones: a page past
the end of a list, a search with no hits, an event with nothing scheduled. Those
pages must keep returning 200. ``tests/fixtures/empty_pages`` holds copies.

``page`` and the selectors end up in logs and error details, so they must be
constants, never anything a caller supplied.
"""
import re

from fastapi import HTTPException

from utils.structured_log import log_event

# Links that only a populated page carries. No real empty page has any, not even
# in its header, footer or navigation.
MATCH_OR_NEWS_LINK = re.compile(r"^/\d+/")
# News links sit next to match links on profile pages; only matches are "a-vs-b".
MATCH_LINK = re.compile(r"^/\d+/.*-vs-")
EVENT_LINK = re.compile(r"^/event/\d+")
TEAM_LINK = re.compile(r"^/team/\d+")
PLAYER_LINK = re.compile(r"^/player/\d+")

# vlr.gg serves matches, news articles and forum threads from the same /<id>
# route, so a page of another type means a wrong id, not a new layout.
FORUM_THREAD = ".thread-header"
NEWS_ARTICLE = ".article-body"
MATCH_HEADER = ".match-header-vs"


class UpstreamLayoutError(HTTPException):
    """vlr.gg answered 200 with a page this scraper does not recognise."""

    def __init__(self, page: str) -> None:
        super().__init__(
            status_code=502,
            detail=f"VLR.GG returned an unrecognised page for {page}",
        )


def has_any(html, *selectors: str) -> bool:
    """True when at least one selector matches."""
    return any(html.css_first(selector) is not None for selector in selectors)


def reject_page(page: str, anchor: str) -> None:
    """Log the missing anchor and raise."""
    log_event("missing_anchor", page=page, anchor=anchor)
    raise UpstreamLayoutError(page)


def require_anchor(html, page: str, *selectors: str) -> None:
    """Raise unless at least one of ``selectors`` identifies the page type."""
    if not has_any(html, *selectors):
        reject_page(page, " | ".join(selectors))


def has_links(scope, pattern: re.Pattern) -> bool:
    """True when ``scope`` links to an entity matched by ``pattern``."""
    return any(pattern.match(link.attributes.get("href") or "") for link in scope.css("a[href]"))


def require_rows(scope, page: str, row_selector: str, links: re.Pattern) -> None:
    """Raise when ``scope`` links to entities but has no row we can read.

    With neither rows nor links the page is really empty.
    """
    if scope.css_first(row_selector) is None and has_links(scope, links):
        reject_page(page, row_selector)


def require_rows_or_past_end(html, page: str, row_selector: str, page_number: int) -> None:
    """Raise when a page inside a paginated listing has no row we can read.

    The pager is on every page of a listing, including those past its end, and
    names the last page. Its text is read rather than its buttons, so renamed
    buttons cannot pass for a listing that has ended. Without any number there is
    no proof that this page is past the end.
    """
    if html.css_first(row_selector) is not None:
        return
    require_anchor(html, page, ".action-container-pages")
    pager = html.css_first(".action-container-pages")
    numbers = [int(text) for text in re.findall(r"\d+", pager.text(separator=" "))]
    if not numbers or page_number <= max(numbers):
        reject_page(page, row_selector)


def require_readable(page: str, found: int, readable: int) -> None:
    """Raise when rows were found but not one of them could be read."""
    if found and not readable:
        reject_page(page, "readable row")
