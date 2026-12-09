# Holidays and other edge cases

Research done 2026-12-09. Read this together with [API.md](API.md), which covers the endpoints.

## TL;DR

- **The API does not include holiday shifts.** `NextWastePickup` and the PDF return
  holiday dates as-is, e.g. `2026-12-25` (juldagen) and `2027-01-01` (nyårsdagen).
- **Ale moves pickups earlier, not later**, and it moves the whole week. Mondays move to
  **Sunday**. If you remind "the evening before the API date" during jul/nyår 2026,
  **every reminder in weeks 52 and 53 comes one or two days too late.**
- The shifts are published by hand for each holiday, as an HTML table on ale.se and in
  Alekuriren. There is no feed or API, and no rule is written down anywhere.
- PoC: trust the API date, refresh it daily, **and ship a hard-coded override table for
  weeks 52/53 of 2026** (it's below). Without the table the PoC is wrong at its first jul.
- Real app: keep the override table remote (a JSON file you can update without an app
  release), with an optional scraper of the ale.se table. Use a computed list of red days
  to warn "this week may be moved, check ale.se" when no override has been published.

## 1. What Ale publishes for red days

### Current notice: jul/nyår 2026 (verbatim)

Source: <https://ale.se/bygga-och-bo/avfall-och-atervinning/hamtning-av-avfall.html>
(fetched 2026-12-09, page says "Uppdaterades: 2 december 2026"). It's the first section
of the page, heading "Ändrade hämtningsdagar under jul och nyår", HTML id
`h-Andradehamtningsdagarunderjulochnyar`.

> Kom ihåg att ställa ut kärlet senast kl 06.00 den första angivna dagen och låta kärlet
> stå kvar tills det blivit tömt.
>
> **Julvecka 52**
>
> | Ordinarie hämtdag | Hämtas i stället |
> |---|---|
> | Måndag 21 december | Söndag 20 december |
> | Tisdag 22 december | Söndag 20 eller måndag 21 december |
> | Onsdag 23 december | Måndag 21 eller tisdag 22 december |
> | Torsdag 24 december (julafton) | Tisdag 22 eller onsdag 23 december |
> | Fredag 25 december (juldagen) | Onsdag 23 december |
>
> **Nyårsvecka 53**
>
> | Ordinarie hämtdag | Hämtas istället |
> |---|---|
> | Måndag 28 december | Söndag 27 december |
> | Tisdag 29 december | Söndag 27 eller måndag 28 december |
> | Onsdag 30 december | Måndag 28 eller tisdag 29 december |
> | Torsdag 31 december (nyårsafton) | Tisdag 29 eller onsdag 30 december |
> | Fredag 1 januari (nyårsdagen) | Onsdag 30 december |

Things to notice:
- **Every weekday in the week moves**, not only the red days. Monday 21 Dec is a normal
  workday, and it still moves to Sunday.
- Some days get a **two-day window** ("X eller Y"). Put the bin out by 06:00 on the
  **first** day and leave it out. So the reminder belongs on the evening before X.
- Dates have **no year**, and Fri 1 Jan 2027 sits in the "Nyårsvecka 53" table (that's right:
  2027-01-01 is ISO week 2026-W53).
- Sunday pickups break the regulations' "vardagar 06:00–21:00" rule (§25 k). The same
  paragraph allows temporary changes: "Tillfälligt ändrad tid meddelas i lokalpress samt
  på kommunens hemsida" ([Föreskrifter om avfallshantering, KF 2022-01-24 §23](https://ale.se/download/18.61f65edc18d873f589a3481f/1708087339934/F%C3%B6reskrifter%20om%20avfallshantering.pdf)).

### No 2027 notices yet

Nothing on ale.se covers 2027 beyond 1 Jan (checked the page and the site search
`https://ale.se/sok.html?query=hämtningsdagar`, 2026-12-09). Red days in 2027 that fall on
a weekday (computed with the rules in §4): trettondedag jul Wed 6 Jan; långfredag Fri 26
Mar; annandag påsk Mon 29 Mar; Kristi himmelsfärd Thu 6 May; midsommarafton Fri 25 Jun;
julafton Fri 24 Dec; nyårsafton Fri 31 Dec. 1 maj (Sat) and nationaldagen (Sun) don't
affect weekday pickups in 2027.

### Earlier notices (Wayback Machine)

The section is replaced for each holiday and removed afterwards, so old notices only
survive in archive snapshots:

- **Midsommar 2026** (snapshot 2026-06-12, [web.archive.org/web/20260612234313/…](https://web.archive.org/web/20260612234313/https://ale.se/bygga-och-bo/avfall-och-atervinning/hamtning-av-avfall.html)):
  > Under helgdagar kan dagen vi hämtar dina sopor ändras.
  > Är två dagar angivna i tabellen ska du ställa ut kärlet senast kl 06.00 den första angivna dagen och låta kärlet stå kvar tills det blivit tömt.
  > Midsommarveckan 2026, v 25 – Ordinarie dag för hämtning → Töms i stället:
  > måndag → söndag, tisdag → måndag, onsdag → tisdag, torsdag → onsdag, fredag (midsommarafton) → torsdag

  Same pattern again: the whole week moves one day earlier, and Monday becomes Sunday.
- **Generic text up to late 2025** (snapshots [2025-07-17](https://web.archive.org/web/20250717215816/https://ale.se/bygga-och-bo/avfall-och-atervinning/hamtning-av-avfall.html), [2025-10-28](https://web.archive.org/web/20251028103636/https://ale.se/bygga-och-bo/avfall-och-atervinning/hamtning-av-avfall.html)):
  > Sophämtningen kan ändras både under påsk-, jul- och nyårsveckorna. Dessutom kan hämtningsdagen ändras exempelvis vid första maj och midsommar.

  > Oftast kommer sopbilen på samma veckodag, men till exempel vid storhelger kan hämtningsdagen flyttas. Ställ därför gärna fram kärlet dagen innan dina sopor brukar hämtas.
- **Påsk, 1 maj and Kristi himmelsfärd 2026**: no snapshot captured a table (snapshots
  2026-02-11, 2026-02-16, then 2026-06-12). **Unknown.**
- **Jul 2025**: no snapshot from Dec 2025. **Unknown.**

## 2. Rule or ad hoc? Who does the work?

**Ad hoc for each holiday, but with a clear pattern.** No rule is published anywhere. In
both tables we have (midsommar 2026 and jul/nyår 2026), the whole week was **pulled one
day earlier**, Monday's route ran on Sunday, and some days got a two-day window. Don't
encode this as a rule: we have no data for Easter (two red days in two different weeks) or
Ascension (Thursday), and the "eller" windows show that routes get re-planned by hand.

Sources the schedule tells people to read: the PDF schedule from the API says:
> Vid röda dagar, helgdagar så som påsk, midsommar, jul- och nyår förekommer alternativa
> tömningsdagar. Information kommer att finnas på kommunens hemsida och i Alekuriren.

(`docs/api-samples/download_exempelvagen_1_alvangen.pdf.txt`, from
`https://edp.ale.se/FutureWeb/SimpleWastePickup/DownloadWastePickup`.)

**Operator: the municipality itself, not a contractor**, as far as public sources show.
- Regulations §3: "Avfallshanteringen i kommunen utförs av Renhållningsenheten på
  verksamhet Teknik eller den eller de som kommunen bestämmer kallad Renhållaren"
  ([Föreskrifter](https://ale.se/download/18.61f65edc18d873f589a3481f/1708087339934/F%C3%B6reskrifter%20om%20avfallshantering.pdf)).
- Letters and the PDF are signed "Renhållningen, Ale kommun"
  ([letter Sept 2025](https://ale.se/download/18.c3cd1d0199370e8613a2984/1758702941642/Brev%202%20till%20alla%201-%20och%202%20bostadshus%20f%C3%B6rutom%20sopklubbarna_september%202025.pdf)).
  The page says "vi hämtar" and "våra renhållningsarbetare".
- I found no contractor name or procurement. Renova (the Göteborg regional company)
  isn't mentioned. The scheduling system is EDP Future, hosted at `edp.ale.se` (see API.md).
- So there is no third party with a better feed. The only machine-readable holiday data
  is the HTML table on ale.se.

## 3. Is `NextWastePickup` holiday-adjusted? **No.**

Evidence (API samples fetched 2026-12-09, `docs/api-samples/`):

| Address (sample file) | Fraction | Frequency | `NextWastePickup` | Published actual day |
|---|---|---|---|---|
| Exempelgården 1 | Metallförp | Fredag jämn var 4:e vecka startvecka 4 | **2026-12-25** (juldagen) | Wed 23 Dec |
| Exempelgården 1 | Färgat Glas | Fredag udda var 4:e vecka startvecka 1 | **2027-01-01** (nyårsdagen) | Wed 30 Dec |
| Exempelvägen 6, Surte | Glas | Fredag udda var 4:e vecka startvecka 1 | **2027-01-01** | Wed 30 Dec |
| Exempelvägen 6, Surte | Matavfall | Måndag jämn vecka | 2026-12-21 | **Sun 20 Dec** |
| Exempelvägen 6, Surte | Restavfall | Måndag jämn var 4:e vecka startvecka 4 | 2026-12-21 | **Sun 20 Dec** |

The PDF lists `tor 24 dec 2026` (julafton) and `fre 25 dec 2026` (juldagen) too
(`download_*.pdf.txt`). The API returns the plain frequency dates. It never picks a date
that is a red day's replacement.

How to check again (e.g. before påsk 2027): find a bin whose plain-frequency date falls
in the holiday week, call `GetWastePickupSchedule`, and compare it with the table on
ale.se. Easiest: on 2026-12-18, Surte Matavfall should still say `2026-12-21`, while the
notice says Sun 20 Dec.

## 4. Swedish red days and how to compute them

Legal list: [Lag (1989:253) om allmänna helgdagar](https://www.riksdagen.se/sv/dokument-och-lagar/dokument/svensk-forfattningssamling/lag-1989253-om-allmanna-helgdagar_sfs-1989-253/).
Only the ones that can fall Mon–Fri matter for pickups.

| Day | Rule | 2026 | 2027 |
|---|---|---|---|
| Nyårsdagen | 1 Jan | Thu (W1) | Fri (2026-W53) |
| Trettondedag jul | 6 Jan | Tue | Wed |
| Långfredagen | Easter − 2 | Fri 3 Apr | Fri 26 Mar |
| Påskdagen | Easter Sunday (Gregorian computus) | 5 Apr | 28 Mar |
| Annandag påsk | Easter + 1 | Mon 6 Apr | Mon 29 Mar |
| Första maj | 1 May | Fri | Sat |
| Kristi himmelsfärdsdag | Easter + 39 (Thursday) | Thu 14 May | Thu 6 May |
| Pingstdagen | Easter + 49 (Sunday) | 24 May | 16 May |
| Nationaldagen | 6 Jun | Sat | Sun |
| Midsommardagen | Saturday in 20–26 Jun | 20 Jun | 26 Jun |
| Alla helgons dag | Saturday in 31 Oct–6 Nov | 31 Oct | 6 Nov |
| Juldagen | 25 Dec | Fri | Sat |
| Annandag jul | 26 Dec | Sat | Sun |
| *Julafton* (de facto) | 24 Dec | Thu | Fri |
| *Nyårsafton* (de facto) | 31 Dec | Thu | Fri |
| *Midsommarafton* (de facto) | Friday in 19–25 Jun (midsommardagen − 1) | Fri 19 Jun | Fri 25 Jun |

The three *afton* days aren't red days by law, but Ale treats them as non-pickup days
(julafton and nyårsafton in the 2026 jul table, midsommarafton in the midsommar 2026 table,
sources in §1). Valborgsmässoafton (30 Apr), påskafton and pingstafton were never mentioned. Ignore them.

**Libraries**
- No JVM or Android standard library does this. `java.time` has nothing. Android's
  `android.icu.util` doesn't expose ICU's `Holiday`/`EasterHoliday` classes
  (`https://developer.android.com/reference/android/icu/util/Holiday` → 404).
- [Jollyday](https://github.com/focus-shift/jollyday) (`de.focus-shift:jollyday-core`,
  active, 2.x releases in 2026 per [deps.dev](https://deps.dev/maven/de.focus-shift%3Ajollyday-core))
  supports Sweden. But it needs Java 17 plus an XML binding (JAXB or Jackson) to load
  its XML country files (README). That's heavy for an Android app.
- **Recommendation: write it yourself, about 40 lines** (Meeus/Butcher Easter algorithm,
  the fixed dates, two "Saturday in window" rules, and the afton days), plus one unit test
  checking the 2026/2027 table above. The holiday list is only a *warning trigger*
  anyway (see §6). It can't tell you the real replacement day.

## 5. Other edge cases

**ISO weeks and jämn/udda.** Use `date.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)` (or
`WeekFields.ISO`). Never use `WeekFields.of(Locale.getDefault())`, because a US-locale
phone numbers weeks differently. Years with 53 ISO weeks: 2020, **2026**, 2032, 2037,
2043, 2048 (computed). 2027-01-01 belongs to 2026-W53, so pair the week with
`IsoFields.WEEK_BASED_YEAR`, not the calendar year.

**What happens across W53 → W1 (unknown).** Odd weeks W53 and W1 come back to back.
For "udda vecka" (e.g. Thu W53 = 31 Dec, then Thu W1 = 7 Jan, or W2 = 14 Jan?) and for
"var 4:e vecka startvecka 1" (53 ≡ 1 mod 4, and so is W1), a rule-based calculation gives
pickups one week apart. The PDF stops at 31 Dec, so we can't see what EDP does. **Verify on
2027-01-01–02**: query Exempelvägen 1 Älvängen (Plast,Papp "Torsdag udda") and Exempelgården 1
(Färgat Glas "startvecka 1"), and record `NextWastePickup`. Until then, never compute
dates from the frequency text. Use the API date.

**"var 4:e vecka startvecka N".** ISO week ≡ N (mod 4), N in 1..4, checked against
four real dates (API.md). "jämn/udda" is redundant then (N even ⇔ jämn).

**4-week restavfall and route changes in 2026.** Restavfall went from every 2 weeks to
every 4 weeks for villor/fritidshus on 1 Feb 2026 (the Sept 2025 letter said 1 Jan; the
[2026-02-05 news](https://ale.se/nyheter/nyheter/2026-02-05-andrade-hamtningsdagar-for-restavfall-fran-13-april.html) says 1 Feb). The same news item:
"Från och med 13 april kommer en del av våra villa- och fritidshusägare få ny hämtningsdag
för restavfallet." So **frequency and weekday can change mid-year**. Refresh daily, and
if `WastePickupFrequency` changes, tell the user.

**helår vs sommar.** Every sample says `helår.` Fritidshus can choose summer pickup:
"tretton tillfällen var fjortonde dag under perioden april till oktober. … udda veckor
startar sommarhämtningen vecka 15 och pågår fram till och med vecka 39 … jämna veckor …
vecka 16 … till och med vecka 40" ([2025-07 snapshot](https://web.archive.org/web/20250717215816/https://ale.se/bygga-och-bo/avfall-och-atervinning/hamtning-av-avfall.html)).
The regulations say "13 hämtningstillfällen varannan vecka under perioden april till
september" (§21 a, [Föreskrifter](https://ale.se/download/18.61f65edc18d873f589a3481f/1708087339934/F%C3%B6reskrifter%20om%20avfallshantering.pdf)).
We haven't seen the exact frequency string. Parse defensively: show the raw text, and
treat an unknown suffix as "trust `NextWastePickup` only". In the off-season, expect a
next date months away, or none at all.

**Other frequencies.** Kvartalshämtning (every 3 months) exists for restavfall and
metall/glas ([dispens page](https://ale.se/bygga-och-bo/avfall-och-atervinning/hamtning-av-avfall/dispens-och-andring-av-hamtningsintervall-for-avfall.html)).
Uppehåll (pause) of 6+ months is possible on the same page. Expect services with no next
date, or a date far away. Weekly multi-day ("Varje vecka, mån ons fre") and yearly slam
(`"Jan 2027"`, month only) are covered in API.md. For slam, don't send an evening reminder.
Show the month at most.

**No next date.** Possible with uppehåll, the summer off-season, or an unknown ID
(`{"RhServices":[]}`). Show "ingen hämtning planerad" and don't schedule anything. Don't
keep an old date.

**Several bins on the same day.** Common (e.g. Restavfall + Matavfall on Thu 10 Dec at
Exempelvägen 1). Group by date into one notification: "I morgon: Restavfall, Matavfall".
The metal insert sits inside the glass bin ("Metallbeh"). Mention it only when the glass
bin isn't collected the same day.

**Pickup is today / timing.** The bin must be out by 06:00 on the pickup day
([hämtning page](https://ale.se/bygga-och-bo/avfall-och-atervinning/hamtning-av-avfall.html)),
and trucks run 06:00–21:00 (§25 k). So the evening before (e.g. 19:00) is the right
time. `NextWastePickup` can be today, even late in the evening (API.md). Don't fire a
reminder for a past evening, and treat "today" as already handled.

**DST and scheduling.**
- Compute the trigger as
  `ZonedDateTime.of(pickup.minusDays(1), LocalTime.of(19, 0), ZoneId.of("Europe/Stockholm"))`.
  Use calendar arithmetic, not "pickup − 24 h" in millis. The clock changes on Sunday
  02:00/03:00, so an evening reminder is never inside the gap.
- Use the Swedish zone, not the device zone, so a user abroad still gets a reminder
  that makes sense for the bins at home.
- Use an inexact alarm (`setAndAllowWhileIdle`/`setWindow`, `RTC_WAKEUP`). That's enough
  for a reminder. Exact alarms need `SCHEDULE_EXACT_ALARM`, which "is not pre-granted to
  fresh installs of apps targeting Android 13", and `USE_EXACT_ALARM` is limited to
  alarm-clock/calendar apps
  ([Android alarms doc](https://developer.android.com/develop/background-work/services/alarms/schedule)).
  On Android 12+, inexact alarms fire "within one hour of the supplied trigger time" (same
  doc). Pick e.g. 18:00 with a window so the reminder lands before ~19:00.
- "By default, all alarms are canceled when a device shuts down". Reschedule on
  `BOOT_COMPLETED` (same doc), and also on `TIME_SET`/`TIMEZONE_CHANGED` and after each
  daily refresh.
- Android 13+ needs the runtime `POST_NOTIFICATIONS` permission.
- Alternative: run a daily WorkManager job (refresh + reschedule), and use one inexact
  alarm per reminder evening.

**Address changes.** Store the `BuildingID` (string). Moving, a new owner ("Dispenser är
personliga och om en fastighet byter ägare förfaller dispensen", [dispens page](https://ale.se/bygga-och-bo/avfall-och-atervinning/hamtning-av-avfall/dispens-och-andring-av-hamtningsintervall-for-avfall.html)),
or a changed subscription can change or empty the services. If the refresh returns
`RhServices: []` for a stored ID, tell the user and ask them to search again. Don't
silently keep the old dates. The same street can have two IDs (API.md). Let the user pick,
and show the address string.

## 6. Recommendations

### PoC (ship before 20 Dec 2026)
1. Store the BuildingID and fetch `GetWastePickupSchedule` **once a day** (plus on app
   open). Trust `NextWastePickup` as the base date.
2. **Hard-code the 2026 jul/nyår override** as `Map<LocalDate, LocalDate>`, mapping the
   ordinary date to the *first* replacement day:
   ```
   2026-12-21→12-20, 12-22→12-20, 12-23→12-21, 12-24→12-22, 12-25→12-23,
   2026-12-28→12-27, 12-29→12-27, 12-30→12-28, 12-31→12-29, 2027-01-01→2026-12-30
   ```
   Remind on the evening before the mapped date. In the notification, say it's moved
   and that the bin should stay out until it's emptied (two-day windows). Example: Mon
   21 Dec → Sun 20 Dec → remind **Sat 19 Dec** evening.
3. Group bins by date, so one notification per evening. Inexact alarm around 18–19
   Europe/Stockholm, rescheduled after every refresh and on boot.
4. Link to the ale.se page in the app ("Kontrollera alltid på ale.se").

Without step 2, a reminder based only on the API **misses every jul/nyår 2026 pickup**
(it fires on the new pickup day or after it).

### Real implementation
1. **Override data source**: a small JSON file in the repo (served from GitHub raw or
   Pages), `{"overrides":[{"ordinary":"2027-03-29","earliest":"…","latest":"…","source":"<url>","note":"…"}]}`,
   fetched daily and cached. Update it by hand when Ale publishes (about 5 times a year).
2. **Optional scraper** to make that easier: fetch the hämtning page, find the `<h2>`
   whose text starts with "Ändrade hämtningsdagar", parse each following
   `table.sv-responsiveTable`, and map "Torsdag 24 december" → date. Swedish month names;
   infer the year from the nearest date to today, then check that the weekday matches.
   Ale edits the page by hand and the heading changes ("…vid helgdagar", "…under jul och
   nyår"), so treat scraper output as a suggestion. It's better to run it in CI to
   open a PR on the JSON than to run it on-device.
3. **Safety net from the holiday calculation** (§4): if a pickup's ISO week contains a red
   day or afton on a weekday and no override exists, show "Röd dag denna vecka – hämtningen
   kan flyttas, kolla ale.se", and send an **extra reminder one day earlier**. Both
   tables we have moved pickups *earlier* by one day, so an early reminder costs little,
   and a late one means a missed pickup.
4. **Sanity check**: if `NextWastePickup` is itself a red day or afton (e.g. 2026-12-25,
   2027-01-01), it is certainly moved. Always flag it.
5. **Never derive dates from `WastePickupFrequency`** until the W53→W1 behaviour is
   checked (Jan 2027). Use it only for display and for spotting changes.
6. Track frequency/weekday changes between refreshes and notify ("Din hämtningsdag för
   Restavfall har ändrats").

### Open questions / verify later
- W53→W1 behaviour for udda and startvecka-1 bins (check 2027-01-01).
- Påsk/1 maj/Kristi himmelsfärd tables: watch ale.se from about March 2027 and archive each
  notice (e.g. save it to the Wayback Machine), so we build up a history.
- The exact frequency string for sommarhämtning (find a fritidshus address).
- Whether Ale ever moves pickups *later* (no example so far).
