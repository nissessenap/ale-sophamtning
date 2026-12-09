# Visual style

Colour and font cues for the app, taken from the CSS on https://ale.se. The app is
**unofficial**. It borrows a green colour palette and an Open Sans look, and nothing else.

Sources (fetched with curl on 2026-12-09):

- `https://ale.se/` and `https://ale.se/bygga-och-bo/avfall-och-atervinning/hamtning-av-avfall.html`
- Sitevision theme `.sv-theme-grundtema` (both pages use `<body class="... sv-theme-grundtema">`), defined in
  `/2.5fd12f7d18528fc3a8a1/1782/4909/print/SiteVision.css`
- Per-page layout classes in `/2.5fd12f7d18528fc3a8a1/auto/.../SiteVision.css`
- Site overrides in `/download/18.b3c5ea618d54d964e94737/.../main.css`
- Envision framework defaults in `/sitevision/system-resource/.../envision/envision.css`
- The tömningskalender iframe at `https://edp.ale.se/FutureWeb/SimpleWastePickup/SimpleWastePickup`
  and its `CustomStyleSheet.css`

## Do not copy

- No logo, coat of arms (`logotyp ale kommun ... .svg`), favicon, photos or illustrations.
- No "Ale kommun" in the app name or launcher icon. Use our own name and icon.
- Don't call it "official" anywhere. Show the disclaimer below.
- Don't use the font files hosted on ale.se. Get Open Sans from Google Fonts.

### Disclaimer (Swedish)

Show it on the about/settings screen and in the store listing. A short form can go in the footer
of the main screen.

> Inofficiell app – ej kopplad till Ale kommun.

Longer form:

> Detta är en inofficiell app med öppen källkod. Den är inte utvecklad av eller kopplad till Ale kommun.
> Kontrollera alltid hämtningsdagar på ale.se.

## Colours (from the CSS)

| Role on ale.se | CSS source | Hex |
|---|---|---|
| Header bar and footer background | `.c6172` (header), `.c6500` (footer) | `#006A32` |
| Primary button / brand element | `--env-element-primary-background-color` | `#006A32` |
| Secondary button | `--env-element-secondary-background-color` | `#007838` |
| UI brand accent (menu toggle, focus border, "to top" button, event buttons) | `--env-ui-color-brand`, main.css `#00853e` | `#00853E` |
| UI brand dark | `--env-ui-color-brand-dark` `hsla(148,100%,18.1%)` | ~`#005C2B` |
| Text on green | `--env-element-primary-font-color` | `#FFFFFF` |
| Mobile menu toggle text | main.css | `#E5F3EC` |
| Body text | `--env-font-color` | `#2F302E` |
| Links | `--env-link-font-color`, underlined | `#2F302E` (same as text, not green) |
| Muted text | `--env-font-color-muted` `hsla(90,2%,18%,.66)` | `#2F302E` at 66 % |
| Page background | `--env-background-color` | `#FFFFFF` |
| Light grey section | `--env-section-background-color-05` | `#F2F2F2` |
| **Tömningskalender widget border** | `.c6231 { border-color:#b9d5b8 }` | `#B9D5B8` |
| Secondary block background | `--env-block-secondary-background-color` | `#B9D5B8` |
| Info element / light green tint | `--env-element-info-background-color` | `#CCE4D7` |
| Green tint background | `rgba(0,133,62,0.11)` (`.c6373`) | about `#E5F3EB` on white |
| Border (green) | `--env-border-color` | `#339D65` |
| Neutral border | `--env-element-background-color`, `.c6249` | `#CCCDCF` |
| Input border | `--env-form-input-border-color` | `#949494` |
| Search field border | main.css `.sp-ale-search` | `#D0D5DD` |
| Warning | `--env-element-warning-background-color` | `#FFCD45` (text `#202330`) |
| Error / danger | `--env-element-danger-background-color` | `#BE4848` |
| Success | `--env-element-success-background-color` | `#005D2B` |
| Focus ring | `--env-focus-color` | `#5CB3FD` |

Tömningskalender iframe (edp.ale.se, separate system): `--primary-color` and `--button-color`
`#049045`, visited/hover link `#5596A3`. White on `#049045` only reaches 4.13:1, so don't use it for
text-bearing buttons.

Contrast checked with WCAG 2 luminance:

- White on `#006A32`: 6.76:1 (AA)
- White on `#00853E`: 4.75:1 (AA for normal text)
- `#2F302E` on white: 13.27:1
- `#2F302E` on `#B9D5B8`: 8.38:1

## Font

- `--env-font-family: "open sans"`. ale.se hosts Open Sans v34 woff2 files itself (weights 400, 600,
  700) through `@font-face` in the theme CSS. Headings use weight 800 (the browser synthesises it
  because 800 isn't loaded).
- **Open Sans is a free Google Font under the SIL Open Font License 1.1.** You can bundle it in the
  APK, with `OFL.txt` included in the licences screen or the repo.
- Options, best first:
  1. Bundle `OpenSans[wdth,wght].ttf` (variable font) or the static 400/600/700 TTFs from
     https://fonts.google.com/specimen/Open+Sans in `res/font/`. Works offline and needs no
     Play Services.
  2. Downloadable font via `androidx.compose.ui:ui-text-google-fonts` (needs GMS, so it won't work
     on de-Googled/F-Droid devices).
  3. Fall back to `FontFamily.SansSerif` (Roboto). It looks close enough.

### Type scale on ale.se (base 1em = 16px)

| Token | Size | Weight | Line height |
|---|---|---|---|
| heading-01 | 3em (48px) | 800 | 1.2 |
| heading-02 | 2.5em (40px) | 800 | 1.2 |
| heading-03 | 2.0625em (33px) | 800 | 1.2 |
| heading-04 | 1.75em (28px) | 800 | 1.2 |
| body-01 | 1.2em (~19px) | 400 | 1.6 |
| button | 1em | 400 (600 on event buttons) | 1 |
| caption | 0.85rem | 400 | - |

The website scale is too large for a phone. Keep the M3 default sizes and change only the family
and weights. Use bold (700/800) headings and roomy body line height (~1.5).

## Shape and spacing

- `--env-border-radius: 1em` (16px) for medium. Small is 0.5em (8px). Large is 1.5em (24px).
- Buttons: `--env-button-border-radius: 0.375em` (6px), `min-height: 2.75em` (44px),
  horizontal padding 1.3125em (21px), 1px border the same colour as the fill.
- Tömningskalender box (`.c6231`): 1px solid `#B9D5B8`, `border-radius: 10px`, padding 1em (16px).
- Cards (`.sp-ale-breakactivity-listing-card`, pinboard): `border-radius: 0.625rem` (10px), white,
  `box-shadow: 0 3px 8px rgba(0,0,0,.14)`.
- Search fields: pill (`border-radius: 2rem`), 1px `#D0D5DD` border, green `#00853E` border on focus.
- Badges/tags: 3px radius, `#DCDCDC` background, 600 weight, 0.75em.
- Spacing scale (`--env-spacing-*`): 2, 4, 8, 12, **16**, 20, 24, 28, 32 px
  (0.125em … 2em). Sections use 2–3em vertical padding. The content grid is 1200px max.

Maps to Compose as: 4/8/12/16/24/32 dp spacing, `shapes.small = 6.dp` (buttons),
`medium = 10.dp` (cards, the calendar box), `large = 16.dp`.

## Kotlin

```kotlin
package io.github.example.sophamtning.ui.theme // own namespace; never se.ale.* (implies official)

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// Palette taken from the ale.se CSS (see table above)
val Green700 = Color(0xFF006A32)   // header/footer, primary button
val Green600 = Color(0xFF007838)   // secondary button
val Green500 = Color(0xFF00853E)   // UI brand accent
val Green800 = Color(0xFF005C2B)   // brand dark
val GreenBorder = Color(0xFF339D65)
val Sage = Color(0xFFB9D5B8)       // tömningskalender border / secondary block
val Mint = Color(0xFFCCE4D7)       // info background
val MintTint = Color(0xFFE5F3EC)
val Ink = Color(0xFF2F302E)        // body text + links
val InkVariant = Color(0xFF49506D)
val Neutral = Color(0xFFCCCDCF)
val Warning = Color(0xFFFFCD45)
val Danger = Color(0xFFBE4848)

val LightColors = lightColorScheme(
    primary = Green700,
    onPrimary = Color.White,
    primaryContainer = Mint,
    onPrimaryContainer = Color(0xFF00210D),
    secondary = Green600,
    onSecondary = Color.White,
    secondaryContainer = Sage,
    onSecondaryContainer = Ink,
    tertiary = Green500,
    onTertiary = Color.White,
    tertiaryContainer = MintTint,
    onTertiaryContainer = Ink,
    error = Danger,
    onError = Color.White,
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    background = Color.White,
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    surfaceVariant = Color(0xFFF2F2F2),
    onSurfaceVariant = InkVariant,
    surfaceContainer = Color(0xFFF7F7F7),
    outline = Sage,              // calendar card border
    outlineVariant = Neutral,
)

// Dark variant: not on ale.se. Derived by lifting the greens to keep contrast.
val DarkColors = darkColorScheme(
    primary = Color(0xFF7FD8A0),          // 10.8:1 on background
    onPrimary = Color(0xFF00391A),
    primaryContainer = Green700,
    onPrimaryContainer = Color(0xFFCCE4D7),
    secondary = Sage,
    onSecondary = Color(0xFF1F3520),
    secondaryContainer = Color(0xFF2E4A30),
    onSecondaryContainer = Sage,
    tertiary = Color(0xFF8FD3A8),
    onTertiary = Color(0xFF00391A),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    background = Color(0xFF121412),
    onBackground = Color(0xFFE2E3DF),
    surface = Color(0xFF121412),
    onSurface = Color(0xFFE2E3DF),
    surfaceVariant = Color(0xFF2A2D2A),
    onSurfaceVariant = Color(0xFFC1C9C0),
    surfaceContainer = Color(0xFF1C1F1C),
    outline = Color(0xFF5E7A60),          // muted sage border
    outlineVariant = Color(0xFF3A403A),
)

// Bundle res/font/open_sans_*.ttf from Google Fonts (OFL 1.1). Use FontFamily.SansSerif if absent.
val OpenSans = FontFamily(
    Font(R.font.open_sans_regular, FontWeight.Normal),
    Font(R.font.open_sans_semibold, FontWeight.SemiBold),
    Font(R.font.open_sans_bold, FontWeight.Bold),
    Font(R.font.open_sans_extrabold, FontWeight.ExtraBold),
)

private val base = Typography()
val AppTypography = Typography(
    displayLarge = base.displayLarge.copy(fontFamily = OpenSans, fontWeight = FontWeight.ExtraBold),
    displayMedium = base.displayMedium.copy(fontFamily = OpenSans, fontWeight = FontWeight.ExtraBold),
    displaySmall = base.displaySmall.copy(fontFamily = OpenSans, fontWeight = FontWeight.ExtraBold),
    headlineLarge = base.headlineLarge.copy(fontFamily = OpenSans, fontWeight = FontWeight.ExtraBold),
    headlineMedium = base.headlineMedium.copy(fontFamily = OpenSans, fontWeight = FontWeight.ExtraBold),
    headlineSmall = base.headlineSmall.copy(fontFamily = OpenSans, fontWeight = FontWeight.Bold),
    titleLarge = base.titleLarge.copy(fontFamily = OpenSans, fontWeight = FontWeight.Bold),
    titleMedium = base.titleMedium.copy(fontFamily = OpenSans, fontWeight = FontWeight.SemiBold),
    titleSmall = base.titleSmall.copy(fontFamily = OpenSans, fontWeight = FontWeight.SemiBold),
    bodyLarge = base.bodyLarge.copy(fontFamily = OpenSans),
    bodyMedium = base.bodyMedium.copy(fontFamily = OpenSans),
    bodySmall = base.bodySmall.copy(fontFamily = OpenSans),
    labelLarge = base.labelLarge.copy(fontFamily = OpenSans, fontWeight = FontWeight.SemiBold),
    labelMedium = base.labelMedium.copy(fontFamily = OpenSans, fontWeight = FontWeight.SemiBold),
    labelSmall = base.labelSmall.copy(fontFamily = OpenSans, fontWeight = FontWeight.SemiBold),
)

val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(3.dp),   // badges
    small = RoundedCornerShape(6.dp),        // buttons (0.375em)
    medium = RoundedCornerShape(10.dp),      // cards, calendar box
    large = RoundedCornerShape(16.dp),       // --env-border-radius
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun AppTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
```

### Usage notes

- Pickup cards: `OutlinedCard(border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline))`,
  `shape = shapes.medium`, 16dp padding. This copies the calendar box.
- Buttons: M3 `Button` with `shape = MaterialTheme.shapes.small` and min height 44dp.
- Top app bar: a solid `primary` (`#006A32`) bar is the strongest "Ale" signal. To make it easier
  to tell the app apart from an official one, use a `surface` top bar with green accents and keep
  solid green for buttons and highlights.
- Skip dynamic colour (Material You), or make it opt-in, so the green palette stays.
- Links in body text: `Ink` and underlined, as on ale.se, or `primary` for tappable rows.
