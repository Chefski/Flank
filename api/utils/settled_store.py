"""
Day-long store for scraped data that is verified complete and cannot change.

A finished map's performance and economy tabs and its replay stay the same once
the match is over, so they are kept for ``CACHE_TTL_SETTLED`` instead of being
scraped again. Only callers that have checked completeness may write here.

Values are kept as compressed JSON. A replay is about 630 KB as Python objects
and 19 KB here, the byte budget is exact, and every read decodes a new object,
so callers never share a mutable one.
"""

import json
import time
import zlib
from collections.abc import Callable

from cachetools import TTLCache

from utils.constants import CACHE_TTL_SETTLED, SETTLED_STORE_MAX_BYTES


class SettledStore:
    def __init__(
        self,
        ttl: int = CACHE_TTL_SETTLED,
        max_bytes: int = SETTLED_STORE_MAX_BYTES,
        timer: Callable[[], float] = time.monotonic,
    ) -> None:
        self._entries: TTLCache = TTLCache(
            maxsize=max_bytes, ttl=ttl, timer=timer, getsizeof=len
        )

    def set(self, value, *key: str) -> bool:
        """Keep ``value``; False when it alone would exceed the byte budget."""
        blob = zlib.compress(json.dumps(value, separators=(",", ":")).encode("utf-8"))
        if len(blob) > self._entries.maxsize:
            return False
        self._entries[key] = blob
        return True

    def get(self, *key: str):
        """A fresh copy of the stored value, or None."""
        blob = self._entries.get(key)
        return None if blob is None else json.loads(zlib.decompress(blob))

    def __contains__(self, key: tuple) -> bool:
        return key in self._entries

    def clear(self) -> None:
        self._entries.clear()


settled_store = SettledStore()
