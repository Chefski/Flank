"""
Long-lived index of team logos, filled from pages the API already scrapes.

vlr.gg's match-list pages (``/matches``, ``/matches/results``, the homepage)
carry no team IDs or logos at all, only names and flags, so list responses
cannot show logos from the list page alone. Every match page, team page and
rankings page does carry them, and logos are effectively static, so this
index remembers them for ``CACHE_TTL_TEAM_LOGO`` (a day) under two keys:

* ``match id + slot``, which is exact (written from a match page);
* the team name, casefolded, as a secondary key. A name seen with two
  different team IDs is marked ambiguous and never used.

Each team of a match is tracked on its own. A match page that names a team but
shows no logo for it settles that team as having none for
``TEAM_LOGO_ABSENT_TTL``. A failed fetch, or a page that does not name both teams
yet, settles nothing: ``record_miss`` holds the match back for
``TEAM_LOGO_MISS_TTL`` before it may be fetched again.

It only stores what scrapers hand it; ``api.team_logo_enrichment`` decides
when to fetch more.
"""

from cachetools import TTLCache

from utils.constants import (
    CACHE_TTL_TEAM_LOGO,
    TEAM_LOGO_ABSENT_TTL,
    TEAM_LOGO_CACHE_SIZE,
    TEAM_LOGO_MISS_TTL,
)
from utils.html_parsers import normalize_image_url

_AMBIGUOUS = object()
_PLACEHOLDER_NAMES = frozenset({"", "tbd", "tba"})


def _name_key(name) -> str:
    return " ".join(str(name or "").split()).casefold()


def _logo_entry(team: dict) -> dict | None:
    """Normalise a scraper team dict into the cached logo shape."""
    logo = normalize_image_url(team.get("logo") or team.get("logo_light") or "")
    if not logo:
        return None
    light = normalize_image_url(team.get("logo_light") or "") or logo
    dark = normalize_image_url(team.get("logo_dark") or "") or light
    return {
        "id": str(team.get("id") or team.get("team_id") or ""),
        "url": team.get("url") or "",
        "logo": logo,
        "logo_light": light,
        "logo_dark": dark,
    }


class TeamLogoStore:
    def __init__(
        self,
        ttl: int = CACHE_TTL_TEAM_LOGO,
        maxsize: int = TEAM_LOGO_CACHE_SIZE,
        miss_ttl: int = TEAM_LOGO_MISS_TTL,
        absent_ttl: int = TEAM_LOGO_ABSENT_TTL,
    ) -> None:
        self._by_match: TTLCache = TTLCache(maxsize=maxsize, ttl=ttl)
        self._by_name: TTLCache = TTLCache(maxsize=maxsize, ttl=ttl)
        self._misses: TTLCache = TTLCache(maxsize=maxsize, ttl=miss_ttl)
        # (match id, slot) of teams whose match page shows no logo.
        self._absent: TTLCache = TTLCache(maxsize=maxsize, ttl=absent_ttl)

    # -- writes ------------------------------------------------------------

    def record_team(self, team: dict, name: str | None = None) -> dict | None:
        """Index one team's logo by name; returns the stored entry."""
        entry = _logo_entry(team)
        key = _name_key(name if name is not None else team.get("name") or team.get("team"))
        if entry is None or key in _PLACEHOLDER_NAMES:
            return entry
        existing = self._by_name.get(key)
        if existing is _AMBIGUOUS:
            return entry
        if existing is not None and existing["id"] and entry["id"] and existing["id"] != entry["id"]:
            self._by_name[key] = _AMBIGUOUS
            return entry
        if existing is not None and not entry["id"]:
            # An ID-less source (rankings) never overrides what is already known.
            return entry
        self._by_name[key] = entry
        return entry

    def record_match(self, match_id, teams: list[dict]) -> None:
        """Index both teams of a scraped match page."""
        match_id = str(match_id or "")
        entries = [self.record_team(team) for team in teams[:2]]
        if not match_id or len(entries) != 2:
            return
        previous = self._by_match.get(match_id) or (None, None)
        for slot, team in enumerate(teams[:2]):
            absent = False
            if entries[slot] is None:
                name, team_id = _name_key(team.get("name")), str(team.get("id") or "")
                known = previous[slot]
                # Keep what is known when this page shows the same team, or none at all.
                if known is not None and (known["id"] == team_id if team_id else not name):
                    entries[slot] = known
                else:
                    absent = name not in _PLACEHOLDER_NAMES
            if absent:
                self._absent[(match_id, slot)] = True
            else:
                self._absent.pop((match_id, slot), None)
        if any(entries):
            self._by_match[match_id] = tuple(entries)
        else:
            self._by_match.pop(match_id, None)
        if self.is_settled(match_id):
            self._misses.pop(match_id, None)

    def record_miss(self, match_id) -> None:
        self._misses[str(match_id)] = True

    # -- reads -------------------------------------------------------------

    def is_known_miss(self, match_id) -> bool:
        return str(match_id) in self._misses

    def has_logo(self, match_id, slot: int) -> bool:
        """True when the match's own page supplied a logo for team ``slot``."""
        entries = self._by_match.get(str(match_id or ""))
        return entries is not None and slot < len(entries) and entries[slot] is not None

    def is_settled_team(self, match_id, slot: int) -> bool:
        """True when the match page gave this team's logo or showed it has none."""
        return self.has_logo(match_id, slot) or (str(match_id or ""), slot) in self._absent

    def is_settled(self, match_id) -> bool:
        """True when fetching the match page again would tell nothing new."""
        return all(self.is_settled_team(match_id, slot) for slot in (0, 1))

    def lookup(self, match_id, slot: int, name) -> dict | None:
        """Logo entry for team ``slot`` (0/1) of a match, falling back to its name."""
        entries = self._by_match.get(str(match_id or ""))
        if entries is not None and slot < len(entries) and entries[slot] is not None:
            return entries[slot]
        if (str(match_id or ""), slot) in self._absent:
            return None  # a namesake's logo would be another team's
        entry = self._by_name.get(_name_key(name))
        return None if entry is _AMBIGUOUS else entry

    def clear(self) -> None:
        self._by_match.clear()
        self._by_name.clear()
        self._misses.clear()
        self._absent.clear()


team_logo_store = TeamLogoStore()
