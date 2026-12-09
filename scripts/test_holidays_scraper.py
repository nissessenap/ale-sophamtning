"""Tests for holidays_scraper. Run: python3 -I -m unittest discover scripts"""

import io
import json
import shutil
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from datetime import date
from pathlib import Path

import holidays_scraper as hs

HERE = Path(__file__).resolve().parent
FIXTURES = HERE / "fixtures"
HOLIDAYS_JSON = HERE.parent / "app" / "src" / "main" / "assets" / "holidays.json"

JUL_2026_TODAY = date(2026, 12, 9)  # day the live fixture was saved
MIDSOMMAR_2026_TODAY = date(2026, 6, 12)  # day of the Wayback snapshot

EXPECTED_JUL_NYAR_2026 = {
    "2026-12-21": "2026-12-20",
    "2026-12-22": "2026-12-20",
    "2026-12-23": "2026-12-21",
    "2026-12-24": "2026-12-22",
    "2026-12-25": "2026-12-23",
    "2026-12-28": "2026-12-27",
    "2026-12-29": "2026-12-27",
    "2026-12-30": "2026-12-28",
    "2026-12-31": "2026-12-29",
    "2027-01-01": "2026-12-30",
}


def fixture(name):
    return (FIXTURES / name).read_text(encoding="utf-8")


def table(heading, rows, header=("Ordinarie hämtdag", "Hämtas i stället")):
    """A minimal page with one holiday table shaped like ale.se's."""
    body = "".join(f"<tr><td><p>{a}</p></td><td><p>{b}</p></td></tr>" for a, b in rows)
    return (
        "<html><body><h2>Ändrade hämtningsdagar</h2>"
        f"<p><strong>{heading}</strong></p>"
        f'<table class="sv-standard"><thead><tr><th><p>{header[0]}</p></th>'
        f"<th><p>{header[1]}</p></th></tr></thead><tbody>{body}</tbody></table>"
        "</body></html>"
    )


class ParseFixtureTest(unittest.TestCase):
    def test_live_jul_nyar_2026(self):
        moves = hs.parse_moves(fixture("live_jul_nyar_2026.html"), JUL_2026_TODAY)
        self.assertEqual(moves, EXPECTED_JUL_NYAR_2026)

    def test_live_fixture_equals_holidays_json(self):
        moves = hs.parse_moves(fixture("live_jul_nyar_2026.html"), JUL_2026_TODAY)
        file_moves = json.loads(HOLIDAYS_JSON.read_text(encoding="utf-8"))["moves"]
        # The file only grows, so compare the jul/nyår 2026 window exactly.
        window = {k: v for k, v in file_moves.items() if "2026-12-14" <= k <= "2027-01-07"}
        self.assertEqual(moves, window)

    def test_live_fixture_is_a_noop_merge(self):
        data = json.loads(HOLIDAYS_JSON.read_text(encoding="utf-8"))
        moves = hs.parse_moves(fixture("live_jul_nyar_2026.html"), JUL_2026_TODAY)
        _, changed = hs.merge(data, moves, JUL_2026_TODAY)
        self.assertFalse(changed)

    def test_wayback_midsommar_2026_weekday_only(self):
        # Rows are bare weekdays ("måndag" -> "söndag"); week comes from the header "vecka 25".
        moves = hs.parse_moves(fixture("wayback_midsommar_2026.html"), MIDSOMMAR_2026_TODAY)
        self.assertEqual(
            moves,
            {
                "2026-06-15": "2026-06-14",
                "2026-06-16": "2026-06-15",
                "2026-06-17": "2026-06-16",
                "2026-06-18": "2026-06-17",
                "2026-06-19": "2026-06-18",
            },
        )

    def test_no_holiday_section_is_empty(self):
        self.assertEqual(hs.parse_moves(fixture("no_holiday_section.html"), JUL_2026_TODAY), {})

    def test_malformed_table_raises(self):
        with self.assertRaises(hs.ScrapeError):
            hs.parse_moves(fixture("malformed_table.html"), date(2027, 3, 20))


class ParseRulesTest(unittest.TestCase):
    def test_eller_uses_first_date(self):
        html = table("Julvecka 52", [("Tisdag 22 december", "Söndag 20 eller måndag 21 december")])
        self.assertEqual(hs.parse_moves(html, JUL_2026_TODAY), {"2026-12-22": "2026-12-20"})

    def test_eller_with_months_in_both_parts(self):
        html = table("Nyår", [("Fredag 1 januari", "Onsdag 30 december eller torsdag 31 december")])
        self.assertEqual(hs.parse_moves(html, JUL_2026_TODAY), {"2027-01-01": "2026-12-30"})

    def test_year_rollover_in_week_53(self):
        html = table("Nyårsvecka 53", [("Fredag 1 januari (nyårsdagen)", "Onsdag 30 december")])
        self.assertEqual(hs.parse_moves(html, JUL_2026_TODAY), {"2027-01-01": "2026-12-30"})

    def test_year_rollover_without_week(self):
        html = table("Nyår", [("Fredag 1 januari", "Onsdag 30 december")])
        self.assertEqual(hs.parse_moves(html, JUL_2026_TODAY), {"2027-01-01": "2026-12-30"})

    def test_year_from_closest_to_today(self):
        # Early January: "28 december" is the one just past, not next year's.
        html = table("Jul", [("Måndag 28 december", "Söndag 27 december")])
        self.assertEqual(hs.parse_moves(html, date(2027, 1, 2)), {"2026-12-28": "2026-12-27"})

    def test_weekday_mismatch_raises(self):
        html = table("Julvecka 52", [("Måndag 22 december", "Söndag 20 december")])
        with self.assertRaisesRegex(hs.ScrapeError, "weekday"):
            hs.parse_moves(html, JUL_2026_TODAY)

    def test_target_weekday_mismatch_raises(self):
        html = table("Julvecka 52", [("Måndag 21 december", "Lördag 20 december")])
        with self.assertRaisesRegex(hs.ScrapeError, "weekday"):
            hs.parse_moves(html, JUL_2026_TODAY)

    def test_date_not_in_stated_week_raises(self):
        html = table("Julvecka 51", [("Måndag 21 december", "Söndag 20 december")])
        with self.assertRaises(hs.ScrapeError):
            hs.parse_moves(html, JUL_2026_TODAY)

    def test_weekday_only_without_week_raises(self):
        html = table("Påsk", [("måndag", "söndag")])
        with self.assertRaises(hs.ScrapeError):
            hs.parse_moves(html, date(2027, 3, 20))

    def test_target_too_far_raises(self):
        html = table("Julvecka 52", [("Måndag 21 december", "Onsdag 9 december")])
        with self.assertRaisesRegex(hs.ScrapeError, "7 days"):
            hs.parse_moves(html, JUL_2026_TODAY)

    def test_header_variant_istallet_and_week_in_header(self):
        html = table(
            "Påsk",
            [("måndag (annandag påsk)", "tisdag")],
            header=("Påskveckan, vecka 13: Ordinarie dag", "Töms istället"),
        )
        self.assertEqual(hs.parse_moves(html, date(2027, 3, 20)), {"2027-03-29": "2027-03-30"})

    def test_conflicting_duplicate_raises(self):
        html = table(
            "Julvecka 52",
            [("Måndag 21 december", "Söndag 20 december"), ("Måndag 21 december", "Lördag 19 december")],
        )
        with self.assertRaises(hs.ScrapeError):
            hs.parse_moves(html, JUL_2026_TODAY)

    def test_header_only_table_raises(self):
        html = table("Julvecka 52", [])
        with self.assertRaises(hs.ScrapeError):
            hs.parse_moves(html, JUL_2026_TODAY)


class MergeTest(unittest.TestCase):
    BASE = {
        "updated": "2026-12-02",
        "source": hs.SOURCE_URL,
        "moves": {"2026-06-19": "2026-06-18", "2026-12-21": "2026-12-20"},
    }

    def base(self):
        return json.loads(json.dumps(self.BASE))

    def test_add(self):
        data, changed = hs.merge(self.base(), {"2026-12-22": "2026-12-20"}, JUL_2026_TODAY)
        self.assertTrue(changed)
        self.assertEqual(data["moves"]["2026-12-22"], "2026-12-20")
        self.assertEqual(data["updated"], "2026-12-09")

    def test_update(self):
        data, changed = hs.merge(self.base(), {"2026-12-21": "2026-12-19"}, JUL_2026_TODAY)
        self.assertTrue(changed)
        self.assertEqual(data["moves"]["2026-12-21"], "2026-12-19")
        self.assertEqual(data["updated"], "2026-12-09")

    def test_never_deletes(self):
        data, _ = hs.merge(self.base(), {"2026-12-22": "2026-12-20"}, JUL_2026_TODAY)
        self.assertEqual(data["moves"]["2026-06-19"], "2026-06-18")
        self.assertEqual(data["moves"]["2026-12-21"], "2026-12-20")

    def test_noop_keeps_updated(self):
        data, changed = hs.merge(self.base(), {"2026-12-21": "2026-12-20"}, JUL_2026_TODAY)
        self.assertFalse(changed)
        self.assertEqual(data, self.BASE)

    def test_empty_is_noop(self):
        data, changed = hs.merge(self.base(), {}, JUL_2026_TODAY)
        self.assertFalse(changed)
        self.assertEqual(data, self.BASE)

    def test_sanity_bound(self):
        with self.assertRaisesRegex(hs.ScrapeError, "7 days"):
            hs.merge(self.base(), {"2026-12-22": "2026-12-14"}, JUL_2026_TODAY)
        with self.assertRaisesRegex(hs.ScrapeError, "7 days"):
            hs.merge(self.base(), {"2026-12-22": "2026-12-30"}, JUL_2026_TODAY)
        data, changed = hs.merge(self.base(), {"2026-12-22": "2026-12-15"}, JUL_2026_TODAY)
        self.assertTrue(changed)

    def test_dumps_is_stable(self):
        text = hs.dumps(self.base())
        self.assertTrue(text.endswith("}\n"))
        self.assertEqual(list(json.loads(text)), ["moves", "source", "updated"])
        self.assertEqual(hs.dumps(json.loads(text)), text)

    def test_holidays_json_is_normalised(self):
        text = HOLIDAYS_JSON.read_text(encoding="utf-8")
        self.assertEqual(hs.dumps(json.loads(text)), text)


class MainTest(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.tmp)
        self.json = self.tmp / "holidays.json"
        shutil.copy(HOLIDAYS_JSON, self.json)

    def run_main(self, fixture_name, today):
        args = ["--html", str(FIXTURES / fixture_name), "--file", str(self.json), "--today", today]
        with redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
            return hs.main(args)

    def test_no_section_exit_0_no_change(self):
        before = self.json.read_bytes()
        self.assertEqual(self.run_main("no_holiday_section.html", "2027-02-15"), 0)
        self.assertEqual(self.json.read_bytes(), before)

    def test_live_exit_0_no_change(self):
        before = self.json.read_bytes()
        self.assertEqual(self.run_main("live_jul_nyar_2026.html", "2026-12-09"), 0)
        self.assertEqual(self.json.read_bytes(), before)

    def test_malformed_exit_nonzero_no_change(self):
        before = self.json.read_bytes()
        self.assertNotEqual(self.run_main("malformed_table.html", "2027-03-20"), 0)
        self.assertEqual(self.json.read_bytes(), before)

    def test_new_holiday_is_written(self):
        self.assertEqual(self.run_main("wayback_midsommar_2026.html", "2026-06-12"), 0)
        data = json.loads(self.json.read_text(encoding="utf-8"))
        self.assertEqual(data["moves"]["2026-06-15"], "2026-06-14")
        self.assertEqual(data["moves"]["2027-01-01"], "2026-12-30")  # kept
        self.assertEqual(data["updated"], "2026-06-12")


if __name__ == "__main__":
    unittest.main()
