"""The daily production check: what it accepts, and how it names each failure."""
import copy
import http.client
import io
import json
import urllib.error

import pytest

from scripts import check_production as check

TEAM = {"id": 2, "name": "Sentinels"}
MATCH = {
    "id": 501,
    "event": {"name": "New Cup"},
    "teams": [TEAM, {"id": None, "name": "TBD"}],
    "starts_at": "2026-12-22T15:00:00Z",
}
GOOD = {
    check.SEARCH_PATH: {"data": {"segments": {"results": {"teams": [{"id": "2", "name": "Sentinels"}]}}}},
    check.UPCOMING_PATH: {"data": [MATCH] * 5},
    "/v3/matches/501?light=true": {"data": MATCH},
    check.EVENTS_PATH: {"data": [{"name": "New Cup", "status": "ongoing"}] * 12},
}


class Response(io.BytesIO):
    def __init__(self, body: bytes, headers: dict | None = None):
        super().__init__(body)
        self.headers = headers or {}


@pytest.fixture
def production(monkeypatch):
    """Production, as {path: JSON body, exception, or function returning either}."""
    pages = copy.deepcopy(GOOD)
    calls: list[str] = []

    def urlopen(request, timeout):
        path = request.full_url.removeprefix(check.BASE_URL)
        calls.append(path)
        answer = pages[path]
        if callable(answer):  # bodies can be read once, so retries need a new one
            answer = answer()
        if isinstance(answer, Exception):
            raise answer
        if isinstance(answer, Response):
            return answer
        return Response(json.dumps(answer).encode())

    monkeypatch.setattr(check.urllib.request, "urlopen", urlopen)
    monkeypatch.setattr(check.time, "sleep", lambda _seconds: None)
    pages["calls"] = calls
    return pages


def http_error(status: int, body: bytes) -> urllib.error.HTTPError:
    return urllib.error.HTTPError("https://example.test", status, "x", {}, io.BytesIO(body))


def failures() -> dict[str, tuple[str, str]]:
    return {result.name: (result.kind, result.message) for result in check.run_all() if result.kind}


def test_healthy_production_passes_in_four_requests(production, tmp_path):
    report = tmp_path / "report.json"

    assert check.main(["--report", str(report)]) == 0
    assert json.loads(report.read_text())["ok"] is True
    assert len(production["calls"]) == 4


def test_empty_search_is_wrong_data(production):
    production[check.SEARCH_PATH]["data"]["segments"]["results"]["teams"] = []

    assert failures() == {
        "Search": (check.DATA, "Searching for a well-known team returned no teams")
    }


def test_missing_start_times_are_wrong_data(production):
    production[check.UPCOMING_PATH] = {"data": [{**MATCH, "starts_at": None}] * 5}

    kind, message = failures()["Upcoming matches"]
    assert kind == check.DATA
    assert "starts_at" in message
    # The list is still good enough to pick a match from.
    assert "/v3/matches/501?light=true" in production["calls"]


def test_no_events_and_changed_shapes_are_wrong_data(production):
    production[check.EVENTS_PATH] = {"data": []}
    production[check.SEARCH_PATH] = {"data": {}}

    assert {name: kind for name, (kind, _message) in failures().items()} == {
        "Search": check.DATA,
        "Events": check.DATA,
    }


@pytest.mark.parametrize("name", [None, "", "  ", "Unknown"])
def test_missing_names_do_not_pass_as_names(production, name):
    production[check.UPCOMING_PATH] = {"data": [{**MATCH, "event": {"name": name}}] * 5}
    production["/v3/matches/501?light=true"] = {"data": {**MATCH, "teams": [{"name": name or "TBD"}] * 2, "event": {"name": name}}}
    production[check.EVENTS_PATH] = {"data": [{"name": name, "status": "ongoing"}] * 12}

    assert {n: kind for n, (kind, _message) in failures().items()} == {
        "Upcoming matches": check.DATA,
        "Match detail": check.DATA,
        "Events": check.DATA,
    }


def test_a_missing_event_status_is_wrong_data(production):
    production[check.EVENTS_PATH] = {"data": [{"name": "New Cup", "status": None}] * 12}

    assert failures()["Events"][0] == check.DATA


@pytest.mark.parametrize("match_id", [None, "abc", 0, True])
def test_an_unusable_match_id_is_wrong_data_not_a_crash(production, match_id):
    production[check.UPCOMING_PATH] = {"data": [{**MATCH, "id": match_id}] * 5}

    found = failures()
    assert found["Upcoming matches"] == (check.DATA, "An upcoming match has no usable id")
    assert found["Match detail"][0] == check.DATA


@pytest.mark.parametrize(
    "problem",
    [
        urllib.error.URLError("Name or service not known"),
        TimeoutError("timed out"),
        http.client.IncompleteRead(b""),
        lambda: http_error(502, b"<html>platform error</html>"),
        lambda: Response(b"<html>login</html>"),
    ],
)
def test_no_usable_answer_is_a_connection_failure(production, problem):
    for path in GOOD:
        production[path] = problem

    results = check.run_all()
    assert {result.kind for result in results} == {check.CONNECTION}
    report = check.build_report(results)
    assert report["title"] == "Production API could not be reached"
    assert "Could not reach production" in report["body"]
    assert "wrong data" not in report["body"]


def test_api_errors_and_old_copies_are_neither_connection_nor_data(production):
    production[check.SEARCH_PATH] = lambda: Response(b"{}", {"X-Data-Stale": "1"})
    production[check.EVENTS_PATH] = lambda: http_error(
        502, b'{"detail": "VLR.GG returned an unrecognised page for events | @someone `x`"}'
    )

    found = failures()
    assert found["Search"][0] == found["Events"][0] == check.ERROR
    # Text from the network cannot mention people or break the issue's table.
    assert not set("@|`") & set(found["Events"][1])


def test_one_blip_is_retried_and_forgiven(production, monkeypatch):
    real, seen = check.urllib.request.urlopen, []

    def flaky(request, timeout):
        seen.append(request)
        if len(seen) == 1:
            raise TimeoutError
        return real(request, timeout)

    monkeypatch.setattr(check.urllib.request, "urlopen", flaky)
    assert check.main([]) == 0


def test_mixed_failures_are_reported_under_separate_headings(production):
    production[check.SEARCH_PATH] = {"data": {"segments": {"results": {"teams": []}}}}
    production[check.EVENTS_PATH] = TimeoutError()

    report = check.build_report(check.run_all())
    assert report["ok"] is False
    assert report["failing"] == ["Events:connection", "Search:data"]
    assert report["title"] == "Production API is returning errors or wrong data"
    assert report["body"].index("Could not reach production") < report["body"].index("wrong data")
