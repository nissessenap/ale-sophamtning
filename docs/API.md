# Ale kommun tömningskalender – backend API

Reverse-engineered 2026-12-09 from
<https://ale.se/bygga-och-bo/avfall-och-atervinning/hamtning-av-avfall.html>.
Nothing here is a documented/public API; it may change without notice.

## Where the data comes from

The ale.se page (SiteVision CMS) embeds an iframe:

```
https://edp.ale.se/FutureWeb/SimpleWastePickup/SimpleWastePickup
```

This is **EDP Future "FutureWeb"** (ASP.NET MVC 5.2 on IIS 10), hosted by the
municipality. The widget JS is
`/FutureWeb/Assets/JavascriptComponents/SimpleWastePickup.js` (jQuery UI
autocomplete + knockout). It calls three endpoints, all under
`https://edp.ale.se/FutureWeb/SimpleWastePickup/`:

| Purpose            | Method | Path                       | Response          |
|--------------------|--------|----------------------------|-------------------|
| Address search     | POST   | `SearchAdress` (sic)       | JSON              |
| Schedule (next)    | GET    | `GetWastePickupSchedule`   | JSON              |
| Schedule (PDF)     | GET    | `DownloadWastePickup`      | `application/pdf` |

No auth, no cookies, no CSRF token, no API key. (The page has a
`TokenHiddenField`, but it is empty and never sent.) The User-Agent is not checked.

## 1. Address search

```sh
curl -s -X POST 'https://edp.ale.se/FutureWeb/SimpleWastePickup/SearchAdress' \
  -H 'Content-Type: application/json; charset=utf-8' \
  --data '{"searchText":"Exempelvägen"}'
```

Response:

```json
{"Succeeded":true,"Buildings":[
  "Exempelvägen, Bohus (0900000001)",
  "Exempelvägen 1, Älvängen (9000000001)",
  "..."
]}
```

- `Buildings` is an array of **plain strings** in the form
  `"<street> <nr>, <ort> (<BuildingID>)"`. The BuildingID is 10–11 digits and
  may have leading zeros, so treat it as a string.
- **At most 10 results.** To narrow the list, type more, e.g. `"exempelvägen 1"` or
  `"Exempelvägen 1, Älv"`.
- Prefix match on the start of the street name. It is case-insensitive.
  Searching by ort (`"Älvängen"`) returns nothing, and so does `"Exempelvägen 1 Älvängen"`
  (no comma). One letter already works (`"a"`). The widget itself
  uses `minLength: 2`, `delay: 600ms`.
- **Diacritics are required**: `"Exempelvagen"` gives `[]`. Send UTF-8.
  Raw Latin-1 bytes give `[]`.
- No hits: `{"Succeeded":true,"Buildings":[]}` (HTTP 200).
- `application/x-www-form-urlencoded` (`searchText=...`) also works. GET does
  not (HTTP 500 HTML page).
- The site's JS builds the body by string concatenation with single quotes
  (`{ 'searchText': '...' }`). Don't copy that. Use a real JSON serializer.
- Input containing an apostrophe (`O'Brien`) gives **HTTP 500**, even when the JSON is
  valid. Strip `'` before sending.
- The widget shows an error if `Succeeded` is missing. I never saw
  `Succeeded:false`.

Same street can appear twice with different IDs (e.g. `Ale Torg 7, Nödinge`
→ `3113377711` and `3113010239`). Some entries have no house number (street- or
area-level objects such as `"Albotorget, Skepplanda (0900000003)"`).

## 2. Schedule for one address

```sh
curl -s -G 'https://edp.ale.se/FutureWeb/SimpleWastePickup/GetWastePickupSchedule' \
  --data-urlencode 'address=Exempelvägen 1, Älvängen (9000000001)'
```

- The widget passes the full suggestion string. **The server only looks at
  the `(ID)` in parentheses**: `address=(9000000001)` and
  `address=Foo (9000000001)` both work. A bare `9000000001` (no parens) or a
  string without `(ID)` gives **HTTP 500 with an HTML "Runtime Error" page**.
  Always send `(<id>)`, and URL-encode it.
- Unknown ID in parens: `{"RhServices":[]}` (HTTP 200).

Response (one element trimmed, see `api-samples/` for full):

```json
{"RhServices":[{
  "BinDirection": null,
  "NextWastePickup": "2026-12-10",
  "WastePickupsPerYear": 26,
  "WasteType": "Matavfall",
  "WastePickupFrequency": "Torsdag jämn vecka, helår.",
  "WastePickupFrequencyCode": "Torsdag jämn vecka, helår.",
  "BinType": {"Code":"K140","Size":140.00,"Unit":"l","ContainerType":"Kärl"},
  "NumberOfBins": 1.00,
  "Fee": { "Code":"KÄ140MA26", "WastePickupFrequencyCode":"H20",
           "WastePickupFrequency":"Var 14:e dag, helår. T",
           "Designation":"Kärl 140 L, matavfall. Var 14:e dag", "...": "..." },
  "NumberOfBinsAntl": 0,
  "IsActive": true,
  "ID": 900002,
  "Description": "1 st 140 l kärl för matavfall med tömning torsdag jämn vecka, helår.",
  "StartDate": "/Date(1698271200000)/",
  "StopDate": "/Date(-62135596800000)/",
  "BuildingID": "9000000001"
}]}
```

### Field meanings

| Field | Meaning |
|---|---|
| `WasteType` | Fraction: `Restavfall`, `Matavfall`, `Plast,Papp` (two-compartment bin), `Glas`, `Metallbeh` (metal insert that sits in the glass bin), `Slam`, and for multi-family/business sites `Plast`, `Pappersförp`, `Färgat Glas`, `Ofärgat Glas`, `Metallförp`/`Metallförp.`, `Tidningar`, `Matavfall Verks`, … Free text. Don't hard-code an enum. The widget groups by this and capitalizes the first letter. |
| `NextWastePickup` | **Only the next date.** Normally `YYYY-MM-DD`. Can be **today** (date ≥ today, even late in the evening). For yearly services (`Slam`) it's **`"Jan 2027"` / `"Apr 2027"`** (month + year, English 3-letter month). Not holiday-adjusted, see below. |
| `WastePickupFrequency` | Human-readable schedule (Swedish), see parsing below. `WastePickupFrequencyCode` has been identical to it in every sample. |
| `WastePickupsPerYear` | 52 / 26 / 13 / 156 (3×/week). `0` for yearly slam, and also once for a weekly bin. Don't rely on it. |
| `BinType.Size`/`Unit`/`ContainerType` | e.g. `140`/`l`/`Kärl`, `12`/`l`/`Behållare`, `4.5`/`kbm`/`Brunn`, `Minireningsverk`. The widget shows `NumberOfBins st Size Unit containertype.lower()`. |
| `NumberOfBins` | Decimal (`1.00`, `3.00`). The widget replaces `.` with `,`. |
| `BinDirection` | Where to place the bin. `null` in every sample. The widget shows "Kärlet ska placeras: …" if set. |
| `Description` | Ready-made Swedish sentence ("1 st 140 l kärl för matavfall med tömning …"). |
| `Fee.*` | Tariff info: `Fee.WastePickupFrequencyCode` = `H11` (weekly), `H13` (3×/week), `H20` (every 14 days), `H40`/`MÅNAD` (every 4 weeks), `""` for slam. `Fee.BinType` may be `null`. |
| `StartDate`/`StopDate` | .NET JSON dates `/Date(ms since epoch)/`. `-62135596800000` = `DateTime.MinValue` = "not set". |
| `ID` | Service row ID. `BuildingID` = the ID from search. |

Not observed: `IsActive:false`, non-null `BinDirection`.

### Parsing `WastePickupFrequency`

Patterns seen across about 25 addresses:

```
<Veckodag> jämn vecka, helår.                          every 2 weeks, even ISO weeks
<Veckodag> udda vecka, helår.                          every 2 weeks, odd ISO weeks
<Veckodag> jämn|udda var 4:e vecka startvecka N, helår.  every 4 weeks, ISO week ≡ N (mod 4)
Varje vecka, <dag>[ <dag> ...]                         weekly. Days abbreviated: mån tis ons tor fre (e.g. "mån ons fre")
Varje år, <månad>.                                     yearly (slam). NextWastePickup is "Mon YYYY"
```

Weekdays in full form: Måndag Tisdag Onsdag Torsdag Fredag (capitalized).

I checked the 4-week rule against real `NextWastePickup` values (2026 has 53 ISO weeks):
- `udda … startvecka 1` → 2026-12-31 = W53, 53 mod 4 = 1 ✓
- `udda … startvecka 3` → 2026-12-17 = W51, 51 mod 4 = 3 ✓
- `jämn … startvecka 2` → 2026-12-10 = W50, 50 mod 4 = 2 ✓
- `jämn … startvecka 4` → 2026-12-21 = W52, 52 mod 4 = 0 (≡4) ✓

So "jämn/udda" is redundant when "startvecka" is present.

**Year-boundary gotcha (unverified):** in a 53-week year, odd weeks W53 and W1 come back to back,
so a naive "odd ISO week" rule gives two pickups one week apart. The real
behaviour after W53 is unknown: the PDF only lists dates up to 31 Dec. Re-check
in January. Practical approach: anchor on `NextWastePickup` and add 7/14/28
days, then refresh from the API often, rather than computing from ISO-week rules.

The suffix `helår.` (full year) suggests other variants (e.g. summer-only) may exist. I didn't see one.

## 3. PDF schedule (multiple dates)

```sh
curl -s -G 'https://edp.ale.se/FutureWeb/SimpleWastePickup/DownloadWastePickup' \
  --data-urlencode 'searchAdress=(9000000001)' -o schedule.pdf
```

Note the param name is `searchAdress` here, not `address`. Returns a one-page PDF
(`Hämtschema_anläggning_<today>.pdf`), and the PDF has a text layer
(`pdftotext -layout` works). It lists **every pickup per fraction from today through
31 Dec of the current year** (e.g. `Matavfall: tor 10 dec 2026, tor 24 dec 2026`).
Pickups in the new year are left out, and so are yearly slam pickups. It's the only multi-date source, and
it's awkward to parse on Android. The JSON endpoint gives only "next".

## Holidays

- `NextWastePickup` and the PDF are **not holiday-adjusted**: they show
  2026-12-24, 2026-12-25 and 2027-01-01 as pickup dates.
- The PDF text says alternative days at red days are published "på kommunens
  hemsida och i Alekuriren".
- ale.se publishes them only as **HTML tables on the same page**, section
  `#h-Andradehamtningsdagarunderjulochnyar` ("Ändrade hämtningsdagar under jul och
  nyår"): one `<table class="sv-standard sv-responsiveTable">` per week (Julvecka 52,
  Nyårsvecka 53) with columns "Ordinarie hämtdag" → "Hämtas i stället"
  (sometimes "X eller Y"). Dates are written out as text without a year
  ("Torsdag 24 december (julafton)"). I found no ICS, RSS or JSON. It's scrapeable,
  but the content is edited by hand.

## Gotchas summary

- **No CORS headers.** That doesn't matter for a native Android app, but it rules out a browser/WebView fetch from another origin.
- Errors are **HTTP 500 + HTML** ("Runtime Error"), not JSON. Check
  status and `Content-Type: application/json` before parsing.
- Responses are `no-cache, no-store`. Cache on the client (schedules change rarely).
- Rate limiting: none observed with about 40 requests in a few minutes. Be polite
  (debounce search ≥ 600 ms like the widget, and cache schedules for at least a day).
- UTF-8 everywhere. Responses are UTF-8 JSON with literal å/ä/ö (not `\u`-escaped).
- Numbers come as decimals (`240.00`, `1.00`).
- Store the BuildingID (string) after the user picks an address, and query with
  `address=(<id>)`.

## Samples

See `docs/api-samples/`:
- `search_*.json`: search results, including the diacritics-less empty case
- `schedule_exempelvagen_1_alvangen.json`: villa with 5 fractions (Plast,Papp / Metallbeh / Glas / Restavfall / Matavfall)
- `schedule_exempelvagen_6_surte.json`: villa with 5 fractions, mixed weekdays, includes 2027-01-01
- `schedule_nodinge_ovningsvag_2_nodinge.json`: 2 fractions
- `schedule_exempelgarden_1_nodinge_8types_slam.json`: 8 fractions incl. Slam `"Jan 2027"`
- `schedule_ale_torg_10-16_multiday.json`: "Varje vecka, mån ons fre", NextWastePickup = today
- `schedule_unknown_id_empty.json`, `schedule_no_id_error500.html`: error cases
- `download_*.pdf.txt`: PDF multi-date schedules, as text from `pdftotext -layout`
  (the PDFs themselves are not kept)

Street names and IDs in the samples are made up (Exempelvägen, Exempelgården,
`9000…`), except the public Ale Torg. The rest of each response is real.
