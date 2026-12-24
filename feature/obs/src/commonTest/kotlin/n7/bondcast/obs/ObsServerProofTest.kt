package n7.bondcast.obs

import okio.Buffer
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Те же числа, что в telemetry/obs-remote.test.js: формулы на телефоне и на сервере обязаны совпадать. */
class ObsServerProofTest {

    private val proof = ObsServerProof("пароль", "0123456789abcdef0123456789abcdef", 1_700_000_000_000)

    @Test
    fun `верим только ответу с подписью своего сервера`() {
        val text = """{"state":"closed"}"""
        assertTrue(proof.trusts("eb597d6267599075458daa69df766d29627557fd05135379825798c6a88acd11", text))
        assertFalse(proof.trusts("eb597d6267599075458daa69df766d29627557fd05135379825798c6a88acd11", """{"state":"ready"}"""))
        assertFalse(proof.trusts(null, text))
        // ответ на прошлую просьбу к новой не подходит
        assertFalse(ObsServerProof("пароль", "f".repeat(32), 1_700_000_000_000).trusts("eb597d6267599075458daa69df766d29627557fd05135379825798c6a88acd11", text))
    }

    @Test
    fun `просьба подписана целиком`() {
        val body = proof.body(ObsCommand.Scene("Игра «1»"), "билет")
        assertEquals("""{"nonce":"0123456789abcdef0123456789abcdef","do":"scene","to":"Игра «1»","ticket":"билет"}""", body.decodeToString())
        val expected = Buffer().writeUtf8("v1\nobs-remote\n0\n1700000000000\n").write(body).hmacSha256("пароль".encodeUtf8()).hex()
        assertEquals(expected, proof.headers(body).getValue("X-Bondcast-Sign"))
        assertEquals("""{"nonce":"0123456789abcdef0123456789abcdef","do":"look"}""", proof.body(ObsCommand.Look, "билет").decodeToString())
    }
}
