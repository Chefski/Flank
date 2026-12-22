"""One-line JSON log records for the ways a scrape can quietly go wrong.

Every record is ``{"event": <name>, ...fields}``, so production logs can be
filtered on ``event``:

* ``missing_anchor``  a vlr.gg page did not look like the page we asked for
* ``dropped_row``     one record was unusable and left out of a response
* ``stale_response``  the last good payload was served instead of a fresh one
* ``cooldown``        vlr.gg pushed back and requests to it are paused
* ``circuit_opened``  repeated failures stopped requests to vlr.gg

Field values must be constants, counts or type names chosen by this code. Never
pass a request URL, an id, a search term or anything else a caller supplied.
"""
import json
import logging

logger = logging.getLogger("vlrggapi.events")


def log_event(event: str, **fields: str | int | float | None) -> None:
    """Write one structured warning line."""
    logger.warning("%s", json.dumps({"event": event, **fields}))


def log_dropped_row(resource: str, reason: str) -> None:
    """Record that one row of ``resource`` was left out of a response."""
    log_event("dropped_row", resource=resource, reason=reason)
