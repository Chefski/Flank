"""
Short-lived upstream pages shared by the scrapers that read the same URL.

Several endpoints parse different parts of one vlr.gg page: live scores, logo
enrichment and match detail all read the match page, for example. They ask
``shared_pages`` for it, so a page fetched a moment ago, or being fetched right
now, is not requested again.

* Only immutable page text is shared. Every caller parses its own tree and
  builds its own payload, so no caller can change what another one sees.
* The caller supplies the fetch (with its own timeout and retries) and how long
  the page may be reused. An error page is handed to whoever waited for it but
  never kept.
* Pages are large (a match page is about 190 KB per theme), so the store is
  bounded by bytes, not by entries.
"""

import asyncio
import time
from collections.abc import Awaitable, Callable
from dataclasses import dataclass

from cachetools import TLRUCache

from utils.constants import DEFAULT_RETRIES, HOME_PAGE_TTL, SHARED_PAGES_MAX_BYTES
from utils.http_client import theme_image_map

HOME_PAGE = "home"


def home_page_lifetime(light_html: str) -> int:
    """Seconds a homepage may be reused: none if a part its scrapers read is missing."""
    known = "js-home-matches-upcoming" in light_html and "js-home-events" in light_html
    return HOME_PAGE_TTL if known else 0


@dataclass(frozen=True, slots=True)
class SharedPage:
    """One fetched page. ``dark_bytes`` is None when no dark variant is known.

    ``fetched_at`` is when the fetch began, so a slow dark request cannot make the
    light page, which carries scores and status, look newer than it is.
    """

    status_code: int
    light_bytes: bytes
    dark_bytes: bytes | None
    fetched_at: float
    expires_at: float

    @property
    def light(self) -> str:
        return self.light_bytes.decode("utf-8")

    @property
    def dark(self) -> str:
        """The dark variant, or the light page when there is none."""
        return (self.light_bytes if self.dark_bytes is None else self.dark_bytes).decode("utf-8")

    @property
    def size(self) -> int:
        if self.dark_bytes is None or self.dark_bytes is self.light_bytes:
            return len(self.light_bytes)
        return len(self.light_bytes) + len(self.dark_bytes)


@dataclass(frozen=True, slots=True)
class _Flight:
    task: asyncio.Task
    retries: int


class SharedPages:
    def __init__(
        self,
        max_bytes: int = SHARED_PAGES_MAX_BYTES,
        timer: Callable[[], float] = time.monotonic,
    ) -> None:
        self._timer = timer
        self._pages: TLRUCache = TLRUCache(
            maxsize=max_bytes,
            ttu=lambda _key, page, _now: page.expires_at,
            timer=timer,
            getsizeof=lambda page: page.size,
        )
        # (key, themed) -> the fetch in progress
        self._inflight: dict[tuple[str, bool], _Flight] = {}

    def now(self) -> float:
        """The clock page ages are measured on."""
        return self._timer()

    def age(self, page: SharedPage) -> float:
        return max(0.0, self._timer() - page.fetched_at)

    def _cached(self, key: str, themed: bool, max_age: float | None) -> SharedPage | None:
        page = self._pages.get(key)
        if page is None or (themed and page.dark_bytes is None):
            return None
        if max_age is not None and self.age(page) >= max_age:
            return None
        return page

    def _joinable(self, key: str, themed: bool) -> _Flight | None:
        # A light-only caller can use a light+dark fetch, not the reverse.
        for flight_key in ((key, True),) if themed else ((key, True), (key, False)):
            flight = self._inflight.get(flight_key)
            if flight is not None and not flight.task.done():
                return flight
        return None

    async def get(
        self,
        key: str,
        fetch: Callable[[], Awaitable[tuple]],
        *,
        lifetime: float | Callable[[str], float],
        themed: bool = False,
        max_age: float | None = None,
        retries: int = DEFAULT_RETRIES,
        join_timeout: float | None = None,
    ) -> SharedPage:
        """Return the page for ``key``: a recent copy, a fetch in progress, or a new one.

        ``fetch`` returns ``(light response, dark response or None)``.
        ``lifetime`` is how many seconds the page may be reused, or a function of
        its light HTML returning that; 0 shares it only with concurrent callers.
        ``max_age`` tightens that for this caller (0 never reuses a stored copy).
        ``retries`` is how often ``fetch`` tries: a caller that joined a less
        persistent fetch makes its own if that one fails, or lacks the dark page. ``join_timeout`` bounds
        the wait for someone else's fetch and raises TimeoutError.
        """
        light_only: SharedPage | None = None
        while True:
            page = self._cached(key, themed, max_age)
            if page is not None:
                return page
            flight = self._joinable(key, themed)
            if flight is None:
                break
            try:
                page = await asyncio.wait_for(asyncio.shield(flight.task), join_timeout)
            except Exception as exc:
                if isinstance(exc, TimeoutError) or flight.retries >= retries:
                    if light_only is None:
                        raise
                    return light_only
                continue
            ok = page.status_code < 400
            lacks_dark = ok and themed and page.dark_bytes is None
            if flight.retries >= retries or (page.status_code < 500 and not lacks_dark):
                return page if ok or light_only is None else light_only
            if ok:
                light_only = page  # good enough if a fetch of our own fails

        # Shielded, so one caller going away does not fail the others.
        try:
            page = await asyncio.shield(self._start(key, fetch, lifetime, themed, retries))
        except Exception:
            if light_only is None:
                raise
            return light_only
        return light_only if light_only is not None and page.status_code >= 400 else page

    def _start(self, key, fetch, lifetime, themed, retries) -> asyncio.Task:
        async def run() -> SharedPage:
            started = self._timer()
            light, dark = await fetch()
            return self._store(key, light, dark, lifetime, started)

        flight_key = (key, themed)
        task = asyncio.create_task(run())
        flight = _Flight(task, retries)
        self._inflight[flight_key] = flight

        def finished(done: asyncio.Task) -> None:
            if self._inflight.get(flight_key) is flight:
                del self._inflight[flight_key]
            if not done.cancelled():
                done.exception()  # mark retrieved even if every waiter has left

        task.add_done_callback(finished)
        return task

    def _store(self, key, light, dark, lifetime, started) -> SharedPage:
        text = light.text
        light_bytes = text.encode("utf-8")
        dark_bytes = None
        if dark is light:
            # Either the themes are identical, or the dark fetch failed and the
            # light page stands in for it. Only the former is worth keeping.
            if theme_image_map.dark_variant(text) is not None:
                dark_bytes = light_bytes
        elif dark is not None:
            dark_bytes = dark.text.encode("utf-8")

        keep_for = 0.0
        if light.status_code < 400:
            keep_for = lifetime(text) if callable(lifetime) else lifetime
        page = SharedPage(light.status_code, light_bytes, dark_bytes, started, started + keep_for)
        if keep_for > 0 and page.size <= self._pages.maxsize:
            existing = self._pages.get(key)
            # A light-only page never replaces one that still has both themes.
            if existing is None or existing.dark_bytes is None or dark_bytes is not None:
                self._pages[key] = page
        return page

    def clear(self) -> None:
        self._pages.clear()
        self._inflight.clear()


shared_pages = SharedPages()
