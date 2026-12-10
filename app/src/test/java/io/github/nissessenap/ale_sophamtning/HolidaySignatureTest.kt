package io.github.nissessenap.ale_sophamtning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.time.LocalDate
import java.util.Base64

class HolidaySignatureTest {
    private fun d(s: String) = LocalDate.parse(s)

    // TEST-ONLY keys, generated per run. The real key never leaves the `holidays` GitHub environment.
    private fun keyPair(): KeyPair = KeyPairGenerator.getInstance("EC").run { initialize(ECGenParameterSpec("secp256r1")); generateKeyPair() }
    private val keys = keyPair()
    private fun sign(data: ByteArray, key: PrivateKey = keys.private): ByteArray =
        Signature.getInstance("SHA256withECDSA").run { initSign(key); update(data); sign() }
    private fun pem(kp: KeyPair) =
        "-----BEGIN PUBLIC KEY-----\n" + Base64.getMimeEncoder().encodeToString(kp.public.encoded) + "\n-----END PUBLIC KEY-----\n"

    private val json = """{"moves":{"2026-12-21":"2026-12-20"},"updated":"2026-12-02"}""".toByteArray()
    private val bundled = Holidays(d("2026-12-01"), emptyMap())

    @Test fun parsesPemKey() {
        assertNotNull(parsePublicKey(pem(keys)))
        assertNull(parsePublicKey(""))
        assertNull(parsePublicKey("-----BEGIN PUBLIC KEY-----\nnot base64 at all\n-----END PUBLIC KEY-----\n"))
        val rsa = KeyPairGenerator.getInstance("RSA").run { initialize(2048); generateKeyPair() }
        assertNull("only P-256", parsePublicKey(pem(rsa)))
    }

    @Test fun validAccepted() {
        val h = acceptDownload(json, sign(json), keys.public, bundled)
        assertEquals(d("2026-12-20"), h?.moves?.get(d("2026-12-21")))
    }

    @Test fun tamperedByteRejected() {
        val sig = sign(json)
        val tampered = json.copyOf().also { it[it.size - 4] = '3'.code.toByte() } // one byte flipped
        assertFalse(tampered.contentEquals(json))
        assertNull(acceptDownload(tampered, sig, keys.public, bundled))
        // Also a tamper that still parses: change a move date.
        val moved = String(json).replace("12-20", "12-19").toByteArray()
        assertNotNull(runCatching { parseHolidays(String(moved)) }.getOrNull())
        assertNull(acceptDownload(moved, sig, keys.public, bundled))
    }

    @Test fun wrongKeyRejected() {
        assertNull(acceptDownload(json, sign(json, keyPair().private), keys.public, bundled))
        assertNull(acceptDownload(json, sign(json), keyPair().public, bundled))
    }

    @Test fun noKeyRejectsEverything() {
        // The committed placeholder pubkey parses to null: no remote data until the real key is committed.
        assertNull(acceptDownload(json, sign(json), null, bundled))
        assertFalse(verifySignature(json, sign(json), null))
    }

    @Test fun garbageSigRejected() {
        assertNull(acceptDownload(json, ByteArray(0), keys.public, bundled))
        assertNull(acceptDownload(json, "<html>404</html>".toByteArray(), keys.public, bundled))
        assertNull(acceptDownload(json, ByteArray(72) { 0x30 }, keys.public, bundled))
    }

    @Test fun olderUpdatedRejected() {
        val sig = sign(json)
        assertNull(acceptDownload(json, sig, keys.public, Holidays(d("2026-12-03"), emptyMap())))
        assertNull("cache newer than download", acceptDownload(json, sig, keys.public, bundled, Holidays(d("2027-01-01"), emptyMap())))
        assertNotNull("equal is OK", acceptDownload(json, sig, keys.public, Holidays(d("2026-12-02"), emptyMap())))
        assertNotNull("no current data", acceptDownload(json, sig, keys.public, null, null))
    }

    @Test fun signedGarbageRejected() {
        val bad = "<html>404</html>".toByteArray()
        assertNull(acceptDownload(bad, sign(bad), keys.public, bundled))
    }

    @Test fun cacheTamperingRejectedOnLoad() {
        val sig = sign(json)
        assertNotNull(verifiedHolidays(json, sig, keys.public))
        val tampered = String(json).replace("12-20", "12-19").toByteArray()
        assertNull(verifiedHolidays(tampered, sig, keys.public))
        assertNull("cache without signature", verifiedHolidays(json, null, keys.public))
        assertNull(verifiedHolidays(null, sig, keys.public))
    }

    /** Interop: a DER signature made by `openssl dgst -sha256 -sign` (as in holidays-publish.yml) verifies here. */
    @Test fun opensslSignatureVerifies() {
        val dir = File("src/test/resources/test-only-signing")
        val key = parsePublicKey(File(dir, "test-only.pub.pem").readText())
        val data = File(dir, "holidays.json").readBytes()
        val sig = File(dir, "holidays.json.sig").readBytes()
        val h = acceptDownload(data, sig, key, bundled)
        assertEquals(parseHolidays(File("src/main/assets/holidays.json").readText()).updated, h?.updated)
        assertNull(acceptDownload(data + '\n'.code.toByte(), sig, key, bundled))
    }

    /** The committed app key is either the placeholder (rejects all) or a valid P-256 key, never a broken paste. */
    @Test fun committedPublicKeyIsPlaceholderOrValid() {
        val text = File("src/main/assets/holidays.pub.pem").readText()
        if ("BEGIN PUBLIC KEY" in text) assertNotNull(parsePublicKey(text))
        else assertTrue(text.contains("PLACEHOLDER"))
    }
}
