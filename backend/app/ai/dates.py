"""Deterministic resolution of spoken time expressions ("tomorrow", "Friday at 3 PM", "after two weeks").

The LLM extracts the phrase; this module turns it into a calendar date relative to when the call
happened, in the user's timezone. Rules:
- Never invent a time. A time is returned only if one was stated with am/pm, 24h format, noon or midnight.
- Anything that could reasonably mean two different dates is returned with ambiguous=True so the user
  confirms it before a reminder is created.
- If the phrase can't be parsed, date is None and ambiguous=True.
"""
import calendar
import re
from dataclasses import dataclass
from datetime import date, datetime, time, timedelta

WEEKDAYS = {name: i for i, name in enumerate(["monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"])}
WEEKDAY_ABBR = {"mon": 0, "tue": 1, "tues": 1, "wed": 2, "thu": 3, "thur": 3, "thurs": 3, "fri": 4, "sat": 5, "sun": 6}
MONTHS = {name.lower(): i for i, name in enumerate(calendar.month_name) if name}
MONTHS.update({name.lower(): i for i, name in enumerate(calendar.month_abbr) if name})
MONTHS["sept"] = 9
NUMBER_WORDS = {"a": 1, "an": 1, "one": 1, "two": 2, "three": 3, "four": 4, "five": 5, "six": 6, "seven": 7, "eight": 8, "nine": 9,
                "ten": 10, "eleven": 11, "twelve": 12, "fifteen": 15, "twenty": 20, "thirty": 30, "couple of": 2, "few": 3}

_QTY = r"\d+|a|an|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|fifteen|twenty|thirty|couple of|few"
_RELATIVE_RE = re.compile(rf"\b(?:in|after|within|about|around)?\s*(?:a |an )?({_QTY})\s+(day|week|month)s?\b")

_TODAY_RE = re.compile(
    r"\b(today|tonight|this (morning|afternoon|evening)|by (evening|eod|end of day)|end of (the )?day|eod|later today"
    r"|right after this call|after this call|immediately|right away|right now|asap|as soon as possible)\b"
)

PARTS_OF_DAY = ("morning", "afternoon", "evening", "tonight", "night", "eod", "end of day", "lunch")


@dataclass(frozen=True)
class ResolvedDate:
    date: date | None
    time: time | None
    ambiguous: bool
    note: str  # human-readable explanation of how it was resolved

    @property
    def resolved(self) -> bool:
        return self.date is not None


def _num(token: str) -> int | None:
    token = token.strip().lower()
    if token.isdigit():
        return int(token)
    return NUMBER_WORDS.get(token)


def _add_months(d: date, n: int) -> date:
    m = d.month - 1 + n
    y = d.year + m // 12
    m = m % 12 + 1
    return date(y, m, min(d.day, calendar.monthrange(y, m)[1]))


_TIME_RE = re.compile(r"\b(?:at\s+|by\s+|around\s+)?(\d{1,2})(?:[:.](\d{2}))?\s*(a\.?m\.?|p\.?m\.?)(?=\W|$)", re.I)
_TIME24_RE = re.compile(r"\b([01]?\d|2[0-3]):([0-5]\d)\b")
_BARE_AT_RE = re.compile(r"\bat\s+(\d{1,2})(?:[:.](\d{2}))?\b(?!\s*(?:a\.?m|p\.?m|%|days?|weeks?|months?))", re.I)


def extract_time(text: str) -> tuple[time | None, bool]:
    """Returns (time, ambiguous). 'at 3' without am/pm is ambiguous and yields no time."""
    t = text.lower()
    if "noon" in t:
        return time(12, 0), False
    if "midnight" in t:
        return time(0, 0), False
    m = _TIME_RE.search(t)
    if m:
        h, mi, ap = int(m.group(1)), int(m.group(2) or 0), m.group(3).replace(".", "")
        if not 1 <= h <= 12 or mi > 59:
            return None, True
        if ap.startswith("p") and h != 12:
            h += 12
        if ap.startswith("a") and h == 12:
            h = 0
        return time(h, mi), False
    m = _TIME24_RE.search(t)
    if m and int(m.group(1)) >= 13 or (m and m.group(1).startswith("0")):
        return time(int(m.group(1)), int(m.group(2))), False
    if m or _BARE_AT_RE.search(t):
        return None, True
    return None, False


def _next_weekday(ref: date, wd: int, *, allow_today: bool) -> date:
    delta = (wd - ref.weekday()) % 7
    if delta == 0 and not allow_today:
        delta = 7
    return ref + timedelta(days=delta)


def resolve(phrase: str | None, reference: datetime) -> ResolvedDate:
    """`reference` is the call start in the user's local timezone (aware or naive local)."""
    if not phrase or not phrase.strip():
        return ResolvedDate(None, None, False, "no date mentioned")
    p = " " + re.sub(r"\s+", " ", phrase.lower().strip()) + " "
    today = reference.date()
    t, time_ambiguous = extract_time(p)
    part_of_day = any(w in p for w in PARTS_OF_DAY)

    def done(d: date | None, note: str, ambiguous: bool = False) -> ResolvedDate:
        return ResolvedDate(d, t if d else None, ambiguous or time_ambiguous or d is None, note)

    # --- explicit calendar dates: "15th March", "March 15", "15/03", "15-03-2026"
    m = re.search(r"\b(\d{1,2})(?:st|nd|rd|th)?(?: of)? ([a-z]{3,9})\b(?: (\d{4}))?", p)
    if m and m.group(2) in MONTHS:
        return _calendar_date(int(m.group(1)), MONTHS[m.group(2)], m.group(3), today, done)
    m = re.search(r"\b([a-z]{3,9}) (\d{1,2})(?:st|nd|rd|th)?\b(?:,? (\d{4}))?", p)
    if m and m.group(1) in MONTHS:
        return _calendar_date(int(m.group(2)), MONTHS[m.group(1)], m.group(3), today, done)
    m = re.search(r"\b(\d{1,2})[/-](\d{1,2})(?:[/-](\d{2,4}))?\b", p)
    if m:
        # India uses day/month order.
        year = m.group(3)
        if year and len(year) == 2:
            year = "20" + year
        return _calendar_date(int(m.group(1)), int(m.group(2)), year, today, done, note_prefix="day/month order")

    # --- relative days
    if re.search(r"\b(day after tomorrow|overmorrow)\b", p):
        return done(today + timedelta(days=2), "day after tomorrow")
    if re.search(r"\b(tomorrow|tmrw|tomorow)\b", p):
        return done(today + timedelta(days=1), "tomorrow")
    if re.search(r"\b(the )?(next|following) day\b", p):
        return done(today + timedelta(days=1), "the day after the call — please confirm", True)
    if re.search(_TODAY_RE, p):
        return done(today, "today")
    if re.search(r"\byesterday\b", p):
        return done(None, "refers to the past")

    # --- "in/after/within N days|weeks|months", "N days later", "a week from now"
    m = re.search(_RELATIVE_RE, p)
    if m:
        n = _num(m.group(1)) or 1
        unit = m.group(2)
        vague = m.group(1) in ("couple of", "few") or "within" in p or "about" in p or "around" in p
        if unit == "day":
            return done(today + timedelta(days=n), f"{n} day(s) after the call", vague)
        if unit == "week":
            return done(today + timedelta(weeks=n), f"{n} week(s) after the call", vague)
        return done(_add_months(today, n), f"{n} month(s) after the call", vague)
    if re.search(r"\bfortnight\b", p):
        return done(today + timedelta(days=14), "two weeks after the call")

    # --- weekdays
    wd_name = next((w for w in list(WEEKDAYS) if re.search(rf"\b{w}\b", p)), None)
    wd = WEEKDAYS[wd_name] if wd_name else next((v for k, v in WEEKDAY_ABBR.items() if re.search(rf"\b{k}\b", p)), None)
    if wd is not None:
        if re.search(r"\bnext\b", p):
            # "next Friday" is genuinely ambiguous in English; resolve to the Friday of next week and ask.
            start_next_week = today + timedelta(days=7 - today.weekday())
            return done(start_next_week + timedelta(days=wd), "next week's day — please confirm", True)
        if re.search(r"\bthis\b", p):
            return done(_next_weekday(today, wd, allow_today=True), "this week")
        same_day = wd == today.weekday()
        # "on Friday" said on a Friday most likely means next week — flag it.
        return done(_next_weekday(today, wd, allow_today=False), "next occurrence", same_day)

    # --- week / month boundaries
    if re.search(r"\b(next week|following week)\b", p):
        return done(today + timedelta(days=7 - today.weekday()), "start of next week (no specific day said)", True)
    if re.search(r"\b(this week|end of (the )?week|by (the )?weekend|weekend)\b", p):
        friday = today + timedelta(days=(4 - today.weekday()) % 7)
        return done(friday, "end of this week (no specific day said)", True)
    if re.search(r"\b(next month|following month)\b", p):
        return done(_add_months(today.replace(day=1), 1), "next month (no specific day said)", True)
    if re.search(r"\b(end of (the )?month|month[- ]end|by month end)\b", p):
        return done(today.replace(day=calendar.monthrange(today.year, today.month)[1]), "end of this month")

    if t is not None or part_of_day:
        # A time without a day ("at 4 PM", "in the evening") — most likely today, but confirm.
        return done(today, "time mentioned without a day — assumed today, please confirm", True)
    return ResolvedDate(None, None, True, "could not understand the date")


def _calendar_date(day: int, month: int, year: str | None, today: date, done, note_prefix: str = "") -> ResolvedDate:
    if not 1 <= month <= 12:
        return done(None, "invalid month")
    y = int(year) if year else today.year
    try:
        d = date(y, month, day)
    except ValueError:
        return done(None, "invalid date")
    if not year and d < today - timedelta(days=1):
        d = date(y + 1, month, min(day, calendar.monthrange(y + 1, month)[1]))  # "15th March" said in December → next year
    return done(d, ("explicit date" + (f", {note_prefix}" if note_prefix else "")))
