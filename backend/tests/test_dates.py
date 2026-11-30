from datetime import date, datetime, time

import pytest

from app.ai.dates import extract_time, resolve

# Call happened Wednesday 2026-11-25 at 11:00 local time.
REF = datetime(2026, 11, 25, 11, 0)


@pytest.mark.parametrize("phrase,expected_date,expected_time,ambiguous", [
    ("tomorrow", date(2026, 11, 26), None, False),
    ("the next day", date(2026, 11, 26), None, True),
    ("immediately", date(2026, 11, 25), None, False),
    ("call me tomorrow", date(2026, 11, 26), None, False),
    ("tomorrow at 3 pm", date(2026, 11, 26), time(15, 0), False),
    ("day after tomorrow", date(2026, 11, 27), None, False),
    ("this evening", date(2026, 11, 25), None, False),
    ("by evening", date(2026, 11, 25), None, False),
    ("by end of day", date(2026, 11, 25), None, False),
    ("Friday at 3 PM", date(2026, 11, 27), time(15, 0), False),
    ("on friday", date(2026, 11, 27), None, False),
    ("this Friday", date(2026, 11, 27), None, False),
    ("Wednesday", date(2026, 12, 2), None, True),          # said on a Wednesday → probably next week; confirm
    ("next Monday", date(2026, 11, 30), None, True),       # genuinely ambiguous in English
    ("next week", date(2026, 11, 30), None, True),
    ("after two weeks", date(2026, 12, 9), None, False),
    ("in 3 days", date(2026, 11, 28), None, False),
    ("a week", date(2026, 12, 2), None, False),
    ("in a couple of days", date(2026, 11, 27), None, True),
    ("after 2 months", date(2027, 1, 25), None, False),
    ("end of the month", date(2026, 11, 30), None, False),
    ("15th December", date(2026, 12, 15), None, False),
    ("March 3", date(2027, 3, 3), None, False),             # past in this year → next year
    ("05/12", date(2026, 12, 5), None, False),             # Indian day/month order
    ("3:30 pm on 1st Dec", date(2026, 12, 1), time(15, 30), False),
    ("at 15:30 tomorrow", date(2026, 11, 26), time(15, 30), False),
    ("tomorrow at 3", date(2026, 11, 26), None, True),       # no am/pm: we don't guess the time
    ("after the demo", None, None, True),
    ("yesterday", None, None, True),
    ("31st February", None, None, True),
])
def test_resolve(phrase, expected_date, expected_time, ambiguous):
    r = resolve(phrase, REF)
    assert r.date == expected_date, r.note
    assert r.time == expected_time
    assert r.ambiguous == ambiguous, r.note


def test_no_phrase_is_not_ambiguous_and_has_no_date():
    r = resolve(None, REF)
    assert r.date is None and not r.ambiguous


def test_time_parsing():
    assert extract_time("at 12 pm") == (time(12, 0), False)
    assert extract_time("12 am") == (time(0, 0), False)
    assert extract_time("noon") == (time(12, 0), False)
    assert extract_time("10.15 a.m.") == (time(10, 15), False)
    assert extract_time("at 4") == (None, True)
    assert extract_time("no time here") == (None, False)
