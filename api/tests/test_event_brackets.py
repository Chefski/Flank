"""Bracket and group parsing against trimmed copies of real vlr.gg event pages."""

from datetime import UTC, datetime
from pathlib import Path

import pytest
from selectolax.lexbor import LexborHTMLParser as HTMLParser

from api.scrapers.event_detail import _parse_event_brackets, _parse_event_groups
from api.v3_adapters import adapt_event_detail
from tests.test_vlr_selectors import PAGE_CHECKS, PageData, grade_page

FIXTURES = Path(__file__).parent / "fixtures"
TBD = {"id": "", "name": "TBD", "logo": "", "score": "", "is_winner": False}


def _load(name: str) -> str:
    return (FIXTURES / name).read_text(encoding="utf-8")


def _brackets(name: str) -> list[dict]:
    return _parse_event_brackets(HTMLParser(_load(name)))


def _outline(brackets: list[dict]) -> list[tuple[str, list[tuple[str, int]]]]:
    return [
        (bracket["type"], [(item["name"], len(item["matches"])) for item in bracket["rounds"]])
        for bracket in brackets
    ]


def _match(brackets: list[dict], match_id: str) -> dict:
    return next(
        match
        for bracket in brackets
        for item in bracket["rounds"]
        for match in item["matches"]
        if match["match_id"] == match_id
    )


def test_upcoming_triple_elimination_bracket():
    brackets = _brackets("event_3181_triple_elimination_upcoming.html")

    # The two "Qualified" columns repeat advancing teams and are not rounds.
    assert _outline(brackets) == [
        (
            "upper",
            [("Upper Round 1", 4), ("Upper Round 2", 4), ("Upper Round 3", 2), ("Upper Final", 1), ("Grand Final", 1)],
        ),
        (
            "middle",
            [
                ("Middle Round 1", 4),
                ("Middle Round 2", 2),
                ("Middle Round 3", 2),
                ("Middle Round 4", 1),
                ("Middle Final", 1),
            ],
        ),
        (
            "lower",
            [
                ("Lower Round 1", 2),
                ("Lower Round 2", 2),
                ("Lower Round 3", 2),
                ("Lower Round 4", 1),
                ("Lower Round 5", 1),
                ("Lower Final", 1),
            ],
        ),
    ]


def test_unplayed_matches_have_no_score_and_undecided_teams_are_tbd():
    brackets = _brackets("event_3181_triple_elimination_upcoming.html")

    assert _match(brackets, "800955") == {
        "match_id": "800955",
        "url": "https://www.vlr.gg/800955/t1-vs-tbd-vct-2027-pacific-kickoff-ur2",
        "title": "T1 vs. TBD",
        "utc_timestamp": "1799834400",
        "status": "",
        "has_stream": False,
        "team1": {
            "id": "14",
            "name": "T1",
            "logo": "https://owcdn.net/img/62fe0b8f6b084.png",
            "score": "",
            "is_winner": False,
        },
        "team2": TBD,
    }
    # vlr.gg fills these slots with "Loser of 1", which is not a team.
    loser_slot = _match(brackets, "800963")
    assert loser_slot["team1"] == TBD
    assert loser_slot["team2"] == TBD


def test_finished_double_elimination_bracket():
    brackets = _brackets("event_2977_double_elimination.html")

    assert _outline(brackets) == [
        ("upper", [("Upper Round 1", 2), ("Upper Semifinals", 2), ("Upper Final", 1), ("Grand Final", 1)]),
        ("lower", [("Lower Round 1", 2), ("Lower Round 2", 2), ("Lower Round 3", 1), ("Lower Final", 1)]),
    ]
    final = _match(brackets, "734308")
    assert (final["team1"]["name"], final["team1"]["score"], final["team1"]["is_winner"]) == ("100 Thieves", "3", True)
    assert (final["team2"]["name"], final["team2"]["score"], final["team2"]["is_winner"]) == ("LOUD", "2", False)
    assert final["utc_timestamp"] == "1788714000"
    # The page says "6:00 pm, Sep 6" in the timezone of whoever fetched it.
    assert final["status"] == ""


def test_group_stage_page_keeps_one_pair_of_brackets_per_group():
    brackets = _brackets("event_2283_group_brackets.html")

    group = [
        ("upper", [("Opening", 2), ("Winner's", 1)]),
        ("lower", [("Elimination", 1), ("Decider", 1)]),
    ]
    assert _outline(brackets) == group * 2
    assert brackets[2]["rounds"][0]["matches"][0]["match_id"] == "542200"


def test_consolation_final_is_not_merged_into_the_grand_final():
    # Both matches sit in the same section and the same data-col.
    brackets = _brackets("event_2449_consolation_final.html")

    assert _outline(brackets) == [
        ("main", [("Quarterfinals", 4), ("Semifinals", 2), ("Grand Final", 1), ("Consolation Final", 1)])
    ]
    assert brackets[0]["rounds"][2]["matches"][0]["match_id"] == "510155"


def test_forfeited_match_keeps_its_winner():
    final = _match(_brackets("event_2794_forfeit.html"), "599486")

    assert (final["team1"]["score"], final["team1"]["is_winner"]) == ("FF", False)
    assert (final["team2"]["score"], final["team2"]["is_winner"]) == ("", True)


def test_live_match_reports_its_status():
    # No sampled page had a live match; vlr.gg's bracket.css marks one with
    # a.bk-item.mod-live.
    html = _load("event_2794_forfeit.html").replace('class="bk-item', 'class="bk-item mod-live', 1)
    brackets = _parse_event_brackets(HTMLParser(html))

    assert _match(brackets, "599484")["status"] == "LIVE"
    assert _match(brackets, "599485")["status"] == ""


def test_round_without_a_label_is_numbered_by_column():
    html = _load("event_2794_forfeit.html").replace(">Semifinals<", "><", 1).replace("bk-label", "bk-x")
    assert _outline(_parse_event_brackets(HTMLParser(html))) == [("main", [("Round 3", 2), ("Round 4", 1)])]


@pytest.mark.parametrize(
    "markup",
    [
        '<div class="bk-bracket"></div>',
        '<div class="bk-bracket"><div class="bk-cell"></div></div>',
        '<div class="bk-bracket"><div class="bk-cell" data-key data-col style><span class="bk-item mod-empty"></span></div></div>',
    ],
)
def test_empty_bracket_canvas_yields_nothing(markup):
    assert _parse_event_brackets(HTMLParser(markup)) == []


def test_sparse_match_cell_does_not_fail_the_event():
    html = '<div class="bk-bracket"><div class="bk-cell" data-col><a class="bk-item" href title><div class="bk-team"></div></a></div></div>'
    assert _parse_event_brackets(HTMLParser(html)) == [
        {
            "type": "main",
            "rounds": [
                {
                    "name": "Round 1",
                    "matches": [
                        {
                            "match_id": "",
                            "url": "",
                            "title": "",
                            "utc_timestamp": "",
                            "status": "",
                            "has_stream": False,
                            "team1": TBD,
                            "team2": TBD,
                        }
                    ],
                }
            ],
        }
    ]


def test_v3_brackets_from_real_markup():
    detail = adapt_event_detail(
        {
            "event": {"event_id": "3181", "url": "https://www.vlr.gg/event/3181"},
            "brackets": _brackets("event_3181_triple_elimination_upcoming.html"),
        }
    )

    assert [bracket.type for bracket in detail.brackets] == ["upper", "middle", "lower"]
    assert sum(len(item.matches) for bracket in detail.brackets for item in bracket.rounds) == 31
    match = detail.brackets[0].rounds[1].matches[0]
    assert match.starts_at == datetime(2027, 1, 13, 10, tzinfo=UTC)
    assert match.status_text is None
    assert [team.score for team in match.teams] == [None, None]
    assert match.teams[1].name == "TBD"
    assert match.teams[1].image.url is None


@pytest.mark.parametrize(
    ("fixture", "group_id", "first", "last"),
    [
        (
            "event_2977_round_robin.html",
            "2682",
            ("NRG", "United States", "advanced", "5–0", "10/2", "149/107", "+42"),
            ("FURIA", "Brazil", "eliminated", "0–5", "2/10", "115/148", "-33"),
        ),
        (
            "event_2282_swiss.html",
            "1985",
            ("Gen.G", "South Korea", "advanced", "2–0", "4/0", "52/20", "+32"),
            ("MIBR", "Brazil", "eliminated", "0–2", "0/4", "19/52", "-33"),
        ),
    ],
)
def test_group_standings_still_parse(fixture, group_id, first, last):
    fields = ("name", "region", "state", "record", "maps", "rounds", "round_differential")
    [group] = _parse_event_groups(HTMLParser(_load(fixture)))

    assert group["id"] == group_id
    assert tuple(group["teams"][0][key] for key in fields) == first
    assert tuple(group["teams"][-1][key] for key in fields) == last
    assert len(group["matches"]) == 2
    assert {group["matches"][0]["team1"]["score"], group["matches"][0]["team2"]["score"]} <= {"0", "1", "2"}


@pytest.mark.parametrize(
    ("label", "fixture", "redesign"),
    [
        ("event_detail", "event_2977_double_elimination.html", ("bk-", "brk-")),
        ("event_detail", "event_2977_double_elimination.html", ("top:", "inset-block-start:")),
        ("event_round_robin", "event_2977_round_robin.html", ("event-group", "stage-group")),
        ("event_swiss", "event_2282_swiss.html", ("mod-record", "mod-series")),
    ],
)
def test_live_selector_check_notices_a_redesign(label, fixture, redesign):
    check = next(pc for pc in PAGE_CHECKS if pc.label == label)
    assert len(check.urls) == 1, "a second layout could hide a break in the first"
    header = '<div class="event-header"><div class="event-header-main"><h1 class="event-header-main-title">E</h1></div></div>'

    def failed(markup: str) -> bool:
        return grade_page(check, [PageData(url=check.urls[0], tree=HTMLParser(header + markup))])["failed"]

    markup = _load(fixture)
    assert not failed(markup)
    assert failed(markup.replace(*redesign))
