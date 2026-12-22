"""Check that the deployed API returns usable data, not just HTTP 200.

Production deploys from ``main`` while the other scheduled checks test ``dev``,
so they can pass while production is broken. This asks production itself: four
light requests, each retried a couple of times, and none of the routes that fan
out into many vlr.gg requests.

    python3 scripts/check_production.py --report production-report.json

Exits 1 when any check fails. The report holds the Markdown the workflow
(``.github/workflows/api-production-check.yml``) puts in its tracking issue.
Failures come in three kinds, because each sends you somewhere else:

* ``connection``  production could not be reached: look at Vercel;
* ``error``       the API answered with an error or an old copy: look at its logs;
* ``data``        the API answered 200 with wrong data: look at the scraper.

Standard library only, so the workflow needs no install step.
"""
import argparse
import http.client
import json
import re
import sys
import time
import urllib.error
import urllib.request
from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime

BASE_URL = "https://flank-vlr-api.vercel.app"
TIMEOUT_SECONDS = 45
ATTEMPTS = 3
# Longer than the 30 s the edge keeps an old copy, so a retry gets a new answer.
RETRY_DELAY_SECONDS = 35

CONNECTION, ERROR, DATA = "connection", "error", "data"

SEARCH_PATH = "/v2/search?q=sentinels"
UPCOMING_PATH = "/v3/matches?q=upcoming"
EVENTS_PATH = "/v3/events"
EVENT_STATUSES = {"upcoming", "ongoing", "completed"}


class CheckFailed(Exception):
    def __init__(self, kind: str, message: str) -> None:
        super().__init__(message)
        self.kind = kind


@dataclass
class Result:
    name: str
    path: str
    kind: str | None = None  # None when the check passed
    message: str = ""


def _plain(value, limit: int = 200) -> str:
    """Text from the network, made safe to print in a GitHub issue."""
    text = re.sub(r"[^\w .,:;/()'%+-]", " ", str(value))
    return " ".join(text.split())[:limit]


def fetch(path: str) -> dict:
    """GET one production path and return its JSON object."""
    request = urllib.request.Request(
        BASE_URL + path,
        headers={"User-Agent": "production-check/1.0", "Accept": "application/json"},
    )
    try:
        with urllib.request.urlopen(request, timeout=TIMEOUT_SECONDS) as response:
            raw, stale = response.read(), response.headers.get("X-Data-Stale") == "1"
    except urllib.error.HTTPError as exc:
        try:
            detail = json.loads(exc.read())["detail"]
        except (ValueError, KeyError, TypeError, OSError):
            # Not the API's own error format, so the platform answered instead.
            raise CheckFailed(CONNECTION, f"HTTP {exc.code} that did not come from the API") from exc
        raise CheckFailed(ERROR, f"HTTP {exc.code}: {_plain(detail)}") from exc
    except (OSError, http.client.HTTPException) as exc:
        # DNS, TLS, refused connections, timeouts and truncated answers.
        reason = getattr(exc, "reason", None) or exc
        raise CheckFailed(CONNECTION, f"No response: {type(exc).__name__} ({_plain(reason)})") from exc

    try:
        body = json.loads(raw)
    except ValueError as exc:
        raise CheckFailed(CONNECTION, "HTTP 200, but the body is not JSON") from exc
    if stale:
        raise CheckFailed(ERROR, "Serving an old copy because refreshing from vlr.gg keeps failing")
    if not isinstance(body, dict):
        raise CheckFailed(DATA, "The body is not a JSON object")
    return body


def _expect(condition, message: str) -> None:
    if not condition:
        raise CheckFailed(DATA, message)


def _is_utc_time(value) -> bool:
    try:
        return datetime.fromisoformat(value.replace("Z", "+00:00")).tzinfo is not None
    except (AttributeError, ValueError):
        return False


def _is_named(item: dict, *placeholders: str) -> bool:
    """True when ``item`` has a real name, not nothing or a stand-in."""
    name = item["name"]
    return isinstance(name, str) and bool(name.strip()) and name.strip() not in placeholders


def _is_id(value) -> bool:
    return isinstance(value, int) and not isinstance(value, bool) and value > 0


def _share(items: list, predicate: Callable[[dict], bool]) -> float:
    return sum(1 for item in items if predicate(item)) / len(items) if items else 0.0


def check_search(body: dict) -> None:
    teams = body["data"]["segments"]["results"]["teams"]
    _expect(teams, "Searching for a well-known team returned no teams")
    _expect(
        any("sentinels" in team["name"].casefold() and team["id"] for team in teams),
        "Searching for a well-known team did not return that team",
    )


def check_upcoming(body: dict) -> None:
    matches = body["data"]
    _expect(len(matches) >= 3, f"Only {len(matches)} upcoming matches")
    named = _share(matches, lambda match: _is_named(match["event"], "Unknown"))
    _expect(all(_is_id(match["id"]) for match in matches), "An upcoming match has no usable id")
    _expect(named >= 0.9, f"Only {named:.0%} of upcoming matches name their event")
    timed = _share(matches, lambda match: _is_utc_time(match["starts_at"]))
    _expect(timed >= 0.9, f"Only {timed:.0%} of upcoming matches have a start time (starts_at)")


def check_match_detail(body: dict) -> None:
    detail = body["data"]
    _expect(len(detail["teams"]) == 2, "The match does not have two teams")
    _expect(
        any(_is_named(team, "TBD") for team in detail["teams"]), "Neither team in the match has a name"
    )
    _expect(_is_named(detail["event"], "Unknown"), "The match does not name its event")
    _expect(_is_utc_time(detail["starts_at"]), "The match has no start time (starts_at)")


def check_events(body: dict) -> None:
    events = body["data"]
    _expect(len(events) >= 10, f"Only {len(events)} events")
    named = _share(events, lambda event: _is_named(event, "Unknown"))
    _expect(named >= 0.9, f"Only {named:.0%} of events have a name")
    known = _share(events, lambda event: event["status"] in EVENT_STATUSES)
    _expect(known >= 0.9, f"Only {known:.0%} of events have a status")


def run_check(name: str, path: str, check: Callable[[dict], None]) -> tuple[Result, dict | None]:
    """Run one check, retrying so that a single blip never opens an issue."""
    result, body = Result(name, path), None
    for attempt in range(ATTEMPTS):
        if attempt:
            time.sleep(RETRY_DELAY_SECONDS)
        body = None
        try:
            body = fetch(path)
            check(body)
            return Result(name, path), body
        except CheckFailed as exc:
            result = Result(name, path, exc.kind, str(exc))
        except (KeyError, TypeError, AttributeError, IndexError) as exc:
            result = Result(name, path, DATA, f"Unexpected response shape ({type(exc).__name__})")
    return result, body


def _match_to_open(body: dict | None) -> int | None:
    """An upcoming match with a known team, so its page has something to check."""
    try:
        return next(
            match["id"]
            for match in body["data"]
            if _is_id(match["id"]) and any(_is_named(team, "TBD") for team in match["teams"])
        )
    except (StopIteration, KeyError, TypeError):
        return None


def run_all() -> list[Result]:
    search, _body = run_check("Search", SEARCH_PATH, check_search)
    upcoming, upcoming_body = run_check("Upcoming matches", UPCOMING_PATH, check_upcoming)
    results = [search, upcoming]

    match_id = _match_to_open(upcoming_body)
    if match_id is None:
        # Usually follows from the failure above, but never let it pass unseen.
        kind = upcoming.kind or DATA
        results.append(
            Result("Match detail", "/v3/matches/{id}", kind, "Not checked: no upcoming match to open")
        )
    else:
        path = f"/v3/matches/{match_id}?light=true"
        results.append(run_check("Match detail", path, check_match_detail)[0])

    results.append(run_check("Events", EVENTS_PATH, check_events)[0])
    return results


_SECTIONS = (
    (
        CONNECTION,
        "Could not reach production",
        "No usable answer came back, so this says nothing about the data. Check the Vercel "
        "deployment and its status page first.",
    ),
    (
        ERROR,
        "The API answered with an error",
        "Production is up but could not get data from vlr.gg. Search its Vercel logs for "
        "`missing_anchor`, `cooldown` and `circuit_opened`.",
    ),
    (
        DATA,
        "The API answered with wrong data",
        "Production returned 200, but the data is empty or incomplete. Either vlr.gg changed a "
        "page, or the fix is on `dev` and has not been released to `main` yet.",
    ),
)


def build_report(results: list[Result]) -> dict:
    """The outcome plus the issue title and body that describe it."""
    failed = [result for result in results if result.kind]
    only_connection = bool(failed) and all(result.kind == CONNECTION for result in failed)
    lines = [
        f"**{len(results) - len(failed)}** of **{len(results)}** checks passed against "
        f"production ({BASE_URL}), which deploys from `main`.",
        "",
    ]
    for kind, title, advice in _SECTIONS:
        group = [result for result in failed if result.kind == kind]
        if not group:
            continue
        lines += [f"### {title}", "", advice, "", "| Check | Request | Problem |", "|---|---|---|"]
        lines += [f"| {r.name} | `{r.path}` | {r.message} |" for r in group]
        lines.append("")
    lines.append(
        "Reproduce from `api/` with `python3 scripts/check_production.py`. This issue is updated "
        "by each daily run and closed when every check passes."
    )
    return {
        "ok": not failed,
        "failing": sorted(f"{result.name}:{result.kind}" for result in failed),
        "title": (
            "Production API could not be reached"
            if only_connection
            else "Production API is returning errors or wrong data"
        ),
        "body": "\n".join(lines),
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Check the production API.")
    parser.add_argument("--report", help="write the JSON report to this file")
    args = parser.parse_args(argv)

    results = run_all()
    report = build_report(results)
    for result in results:
        outcome = f"FAIL ({result.kind}) {result.message}" if result.kind else "ok"
        print(f"{result.name}: {outcome}")
    if args.report:
        with open(args.report, "w", encoding="utf-8") as handle:
            json.dump(report, handle, indent=2)
    return 0 if report["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
