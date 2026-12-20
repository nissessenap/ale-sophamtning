#!/usr/bin/env python3
"""Scrape Ale kommun's holiday pickup changes into app/src/main/assets/holidays.json.

Ale publishes moved pickup days as hand-edited HTML tables ("Ordinarie hämtdag" ->
"Hämtas i stället") on the hämtning page, and removes them after the holiday. This
script finds those tables, turns each row into ordinary date -> first new date, and
merges the result into holidays.json (add/update only, never delete).

Exit codes: 0 = ok (changed or not; no tables is the normal state), 1 = tables found
but not understood, or the page could not be fetched. Stdlib only.
"""

import argparse
import json
import re
import sys
import time
import urllib.error
import urllib.request
from datetime import date, timedelta
from html.parser import HTMLParser
from http.cookiejar import CookieJar
from pathlib import Path

SOURCE_URL = "https://ale.se/bygga-och-bo/avfall-och-atervinning/hamtning-av-avfall.html"
USER_AGENT = "ale-sophamtning-holidays-bot/1.0 (+https://github.com/NissesSenap/ale-sophamtning)"
DEFAULT_FILE = Path(__file__).resolve().parent.parent / "app" / "src" / "main" / "assets" / "holidays.json"

MAX_SHIFT_DAYS = 7
WINDOW_BACK_DAYS = 62  # ~2 months
WINDOW_AHEAD_DAYS = 306  # ~10 months

WEEKDAYS = {"måndag": 1, "tisdag": 2, "onsdag": 3, "torsdag": 4, "fredag": 5, "lördag": 6, "söndag": 7}
MONTHS = {
    "januari": 1, "februari": 2, "mars": 3, "april": 4, "maj": 5, "juni": 6,
    "juli": 7, "augusti": 8, "september": 9, "oktober": 10, "november": 11, "december": 12,
}
WEEK_RE = re.compile(r"(?:vecka|\bv\.?)\s*(\d{1,2})\b", re.IGNORECASE)  # "Julvecka 52", "v 25"


class ScrapeError(Exception):
    """The page has holiday tables we could not understand. Fail loudly."""


# --- HTML -> tables ---------------------------------------------------------------


class _TableCollector(HTMLParser):
    """Collects top-level tables as rows of (is_header, text) cells, together with the
    text that came between the previous table and this one."""

    BLOCK_TAGS = {"p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "li", "br", "tr"}

    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.tables = []  # (preceding_text, rows)
        self._context = []
        self._depth = 0
        self._rows = None
        self._cell = None
        self._skip = 0

    def handle_starttag(self, tag, attrs):
        if tag in ("script", "style"):
            self._skip += 1
        elif tag == "table":
            self._depth += 1
            if self._depth == 1:
                self._rows = []
        elif self._depth == 1 and tag == "tr":
            self._rows.append([])
        elif self._depth == 1 and tag in ("td", "th"):
            if not self._rows:
                self._rows.append([])
            self._cell = [tag == "th", []]
            self._rows[-1].append(self._cell)
        if tag in self.BLOCK_TAGS:
            self._text(" ")

    def handle_endtag(self, tag):
        if tag in ("script", "style"):
            self._skip = max(0, self._skip - 1)
        elif tag == "table" and self._depth:
            self._depth -= 1
            if self._depth == 0:
                rows = [[(is_th, _clean("".join(parts))) for is_th, parts in row] for row in self._rows]
                self.tables.append((_clean("".join(self._context)), rows))
                self._context, self._rows, self._cell = [], None, None
        elif tag in ("td", "th") and self._depth == 1:
            self._cell = None
        if tag in self.BLOCK_TAGS:
            self._text(" ")

    def handle_data(self, data):
        self._text(data)

    def _text(self, data):
        if self._skip:
            return
        if self._depth:
            if self._cell is not None:
                self._cell[1].append(data)
        else:
            self._context.append(data)


def _clean(text):
    return re.sub(r"\s+", " ", text).strip()


def _is_new_day_header(text):
    t = text.lower()
    return "stället" in t or "stallet" in t  # "i stället", "istället"


def _is_holiday_header(text):
    return "ordinarie" in text.lower() and _is_new_day_header(text)


# --- Cell text -> date -------------------------------------------------------------


def _parse_cell(text):
    """'Söndag 20 eller måndag 21 december (x)' -> (7, 20, 12). Uses the first
    alternative; the month may only appear after the last alternative."""
    t = re.sub(r"\([^)]*\)", " ", text.lower())
    first = re.split(r"\beller\b", t, maxsplit=1)[0]
    weekday = next((WEEKDAYS[w] for w in re.findall(r"[a-zåäö]+", first) if w in WEEKDAYS), None)
    day_m = re.search(r"\b(\d{1,2})\b", first)
    day = int(day_m.group(1)) if day_m else None
    month = None
    if day_m:
        after = t[day_m.end():]  # `first` is a prefix of `t`
        month = next((MONTHS[w] for w in re.findall(r"[a-zåäö]+", after) if w in MONTHS), None)
        if month is None:
            raise ScrapeError(f"no month after day in {text!r}")
    if weekday is None and day is None:
        raise ScrapeError(f"no weekday or date in {text!r}")
    return weekday, day, month


def _in_window(d, today):
    return -WINDOW_BACK_DAYS <= (d - today).days <= WINDOW_AHEAD_DAYS


def _closest(candidates, anchor):
    return min(candidates, key=lambda d: abs((d - anchor).days)) if candidates else None


def _safe_date(y, m, d):
    try:
        return date(y, m, d)
    except ValueError:
        return None


def _safe_iso(y, w, wd):
    try:
        return date.fromisocalendar(y, w, wd)
    except ValueError:
        return None


def _check_weekday(d, weekday, text):
    if weekday is not None and d.isoweekday() != weekday:
        raise ScrapeError(f"weekday in {text!r} does not match {d.isoformat()} ({d.strftime('%A')})")


def _resolve_source(text, week, today):
    weekday, day, month = _parse_cell(text)
    years = (today.year - 1, today.year, today.year + 1)
    if day is not None:
        cands = [d for y in years if (d := _safe_date(y, month, day)) and _in_window(d, today)]
        if week is not None:
            cands = [d for d in cands if d.isocalendar()[1] == week]
        d = _closest(cands, today)
        if d is None:
            where = f" in week {week}" if week is not None else ""
            raise ScrapeError(f"no year puts {text!r}{where} near {today.isoformat()}")
    else:
        if week is None:
            raise ScrapeError(f"{text!r} has only a weekday and no week number was found")
        cands = [d for y in years if (d := _safe_iso(y, week, weekday)) and _in_window(d, today)]
        d = _closest(cands, today)
        if d is None:
            raise ScrapeError(f"week {week} is not near {today.isoformat()}")
    _check_weekday(d, weekday, text)
    return d


def _resolve_target(text, source):
    weekday, day, month = _parse_cell(text)
    if day is not None:
        cands = [d for y in (source.year - 1, source.year, source.year + 1) if (d := _safe_date(y, month, day))]
        d = _closest(cands, source)
        if d is None:
            raise ScrapeError(f"invalid date in {text!r}")
        _check_weekday(d, weekday, text)
    else:  # bare weekday: the nearest such day to the source
        d = next(source + timedelta(days=n) for n in range(-3, 4) if (source + timedelta(days=n)).isoweekday() == weekday)
    _check_shift(source, d)
    return d


def _check_shift(source, target):
    if abs((target - source).days) > MAX_SHIFT_DAYS:
        raise ScrapeError(f"{source.isoformat()} -> {target.isoformat()} is more than {MAX_SHIFT_DAYS} days")


# --- Public API ----------------------------------------------------------------------


def parse_moves(html, today):
    """Return {ordinary ISO date: new ISO date} for every holiday table on the page.
    {} when there are none. Raises ScrapeError if a holiday table can't be parsed."""
    collector = _TableCollector()
    collector.feed(html)
    collector.close()
    moves = {}
    for preceding, rows in collector.tables:
        header_idx = next((i for i, r in enumerate(rows) if r and any(th for th, _ in r)), 0)
        if header_idx >= len(rows):
            continue
        header = [text for _, text in rows[header_idx]]
        if not _is_holiday_header(" ".join(header)):
            continue
        try:
            src_col = next(i for i, h in enumerate(header) if "ordinarie" in h.lower())
            dst_col = next(i for i, h in enumerate(header) if _is_new_day_header(h) and i != src_col)
        except StopIteration:
            raise ScrapeError(f"can't tell the columns apart in header {header!r}") from None
        # Week number: from the header, else the last one in the text just before the table.
        weeks = WEEK_RE.findall(" ".join(header)) or WEEK_RE.findall(preceding)[-1:]
        week = int(weeks[0]) if weeks else None
        data_rows = [r for r in rows[header_idx + 1:] if any(text for _, text in r)]
        if not data_rows:
            raise ScrapeError(f"holiday table {header!r} has no rows")
        for row in data_rows:
            cells = [text for _, text in row]
            if len(cells) <= max(src_col, dst_col):
                raise ScrapeError(f"row {cells!r} has too few cells")
            source = _resolve_source(cells[src_col], week, today)
            target = _resolve_target(cells[dst_col], source)
            key, value = source.isoformat(), target.isoformat()
            if moves.get(key, value) != value:
                raise ScrapeError(f"{key} is moved to both {moves[key]} and {value}")
            moves[key] = value
    return moves


def merge(data, moves, today):
    """Add/update moves in a holidays.json dict. Never deletes. Returns (data, changed)."""
    current = dict(data.get("moves", {}))
    changed = any(current.get(k) != v for k, v in moves.items())
    if not changed:
        return data, False
    current.update(moves)
    return {**data, "moves": current, "updated": today.isoformat()}, True


def dumps(data):
    return json.dumps(data, ensure_ascii=False, indent=2, sort_keys=True) + "\n"


def fetch(url, attempts=3):
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept-Language": "sv"})
    # ale.se's load balancer sets a cookie; without a jar redirects can loop (307, seen 2026-12-17).
    opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(CookieJar()))
    for attempt in range(1, attempts + 1):
        try:
            with opener.open(req, timeout=30) as resp:
                return resp.read().decode(resp.headers.get_content_charset() or "utf-8")
        except OSError as e:
            if attempt == attempts:
                # URLError's str() is "<urlopen error ...>"; its reason reads better. HTTPError's str() has the code.
                why = e if isinstance(e, urllib.error.HTTPError) else getattr(e, "reason", e)
                raise OSError(f"could not fetch {url} after {attempts} attempts: {why}. ale.se may be down or the page moved; the next scheduled run retries.") from e
            time.sleep(10 * attempt)


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    p.add_argument("--html", help="read this saved page instead of fetching ale.se")
    p.add_argument("--file", default=str(DEFAULT_FILE), help="holidays.json to update")
    p.add_argument("--today", type=date.fromisoformat, default=date.today(), help="YYYY-MM-DD")
    args = p.parse_args(argv)

    try:
        html = Path(args.html).read_text(encoding="utf-8") if args.html else fetch(SOURCE_URL)
        moves = parse_moves(html, args.today)
    except (ScrapeError, OSError) as e:
        print(f"error: {e}", file=sys.stderr)
        return 1
    if not moves:
        print("no holiday tables on the page; nothing to do")
        return 0

    path = Path(args.file)
    data = json.loads(path.read_text(encoding="utf-8"))
    new, changed = merge(data, moves, args.today)
    for k, v in sorted(moves.items()):
        old = data.get("moves", {}).get(k)
        mark = "=" if old == v else ("+" if old is None else f"~ (was {old})")
        print(f"{mark} {k} -> {v}")
    if changed:
        path.write_text(dumps(new), encoding="utf-8")
        print(f"updated {path}")
    else:
        print("no changes")
    return 0


if __name__ == "__main__":
    sys.exit(main())
