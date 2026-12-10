package io.github.nissessenap.ale_sophamtning

import org.json.JSONObject
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.X509EncodedKeySpec
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Base64
import kotlin.math.abs
import java.time.temporal.TemporalAdjusters.nextOrSame
import java.time.temporal.TemporalAdjusters.previousOrSame

// Pure logic (docs/HOLIDAYS.md): Ale's published holiday moves, plus a computed red-day list as a safety net.

/** [moves] maps the API's ordinary date to the first replacement day ("X eller Y" -> X). */
data class Holidays(val updated: LocalDate, val moves: Map<LocalDate, LocalDate>)

/** assets/holidays.json format. Throws on anything malformed, so a bad download is never cached. */
fun parseHolidays(json: String): Holidays {
    val o = JSONObject(json)
    val m = o.getJSONObject("moves")
    return Holidays(LocalDate.parse(o.getString("updated")), m.keys().asSequence().associate { LocalDate.parse(it) to LocalDate.parse(m.getString(it)) })
}

/**
 * The holidays signing key from a PEM `PUBLIC KEY` block (`openssl pkey -pubout`), or null if [pem] isn't an
 * EC P-256 key. The committed placeholder asset parses to null, so nothing remote is accepted until the real key.
 */
fun parsePublicKey(pem: String): PublicKey? = runCatching {
    val b64 = pem.substringAfter("-----BEGIN PUBLIC KEY-----", "").substringBefore("-----END PUBLIC KEY-----", "")
    KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getMimeDecoder().decode(b64)))
}.getOrNull()?.takeIf { it is ECPublicKey && it.params.order.bitLength() == 256 }

/** SHA256withECDSA over the exact bytes; [sig] is DER, as `openssl dgst -sha256 -sign` writes it. */
fun verifySignature(data: ByteArray, sig: ByteArray, key: PublicKey?): Boolean = key != null && runCatching {
    Signature.getInstance("SHA256withECDSA").run { initVerify(key); update(data); verify(sig) }
}.getOrDefault(false)

/** Signed holidays.json bytes (download or cache), verified BEFORE parsing. Null if unsigned, tampered or malformed. */
fun verifiedHolidays(data: ByteArray?, sig: ByteArray?, key: PublicKey?): Holidays? =
    if (data == null || sig == null || !verifySignature(data, sig, key)) null
    else runCatching { parseHolidays(data.toString(Charsets.UTF_8)) }.getOrNull()

/**
 * A download worth caching: validly signed, parseable, and not older than any [current] source (bundled, cache).
 * Equal `updated` is accepted (a harmless re-download); older is a replayed old file and rejected.
 */
fun acceptDownload(data: ByteArray, sig: ByteArray, key: PublicKey?, vararg current: Holidays?): Holidays? =
    verifiedHolidays(data, sig, key)?.takeIf { h -> current.all { it == null || h.updated >= it.updated } }

/**
 * Union of all sources; on conflicting dates the most recently `updated` source wins, and on equal `updated` the
 * earlier argument wins (pass the bundled asset first). Moves of more than 7 days are typos and dropped.
 */
fun mergeHolidays(vararg sources: Holidays?): Map<LocalDate, LocalDate> =
    sources.filterNotNull().reversed().sortedBy { it.updated }.fold(emptyMap()) { acc, h ->
        acc + h.moves.filter { (from, to) -> abs(ChronoUnit.DAYS.between(from, to)) <= 7 }
    }

/** Anonymous Gregorian (Meeus/Jones/Butcher) computus. */
fun easter(y: Int): LocalDate {
    val a = y % 19; val b = y / 100; val c = y % 100
    val h = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30
    val l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7
    val m = (a + 11 * h + 22 * l) / 451
    return LocalDate.of(y, (h + l - 7 * m + 114) / 31, (h + l - 7 * m + 114) % 31 + 1)
}

/** Swedish red days (Lag 1989:253) plus the de facto non-pickup days julafton, nyårsafton and midsommarafton. */
fun redDays(y: Int): Set<LocalDate> {
    val e = easter(y)
    val midsommar = LocalDate.of(y, 6, 20).with(nextOrSame(DayOfWeek.SATURDAY))
    return setOf(
        LocalDate.of(y, 1, 1), LocalDate.of(y, 1, 6), e.minusDays(2), e, e.plusDays(1), LocalDate.of(y, 5, 1),
        e.plusDays(39), e.plusDays(49), LocalDate.of(y, 6, 6), midsommar.minusDays(1), midsommar,
        LocalDate.of(y, 10, 31).with(nextOrSame(DayOfWeek.SATURDAY)),
        LocalDate.of(y, 12, 24), LocalDate.of(y, 12, 25), LocalDate.of(y, 12, 26), LocalDate.of(y, 12, 31),
    )
}

/** True if Mon–Fri of [d]'s ISO week has a red/afton day (weekend ones don't move weekday pickups). */
fun isHolidayWeek(d: LocalDate): Boolean {
    val monday = d.with(previousOrSame(DayOfWeek.MONDAY))
    return (0L..4L).map(monday::plusDays).any { it in redDays(it.year) }
}
