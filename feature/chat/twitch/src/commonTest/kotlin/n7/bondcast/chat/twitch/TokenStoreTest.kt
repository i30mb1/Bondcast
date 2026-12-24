package n7.bondcast.chat.twitch

import n7.bondcast.secrets.SecretStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TokenStoreTest {

    private val tokens = TwitchTokens(
        accessToken = "acc/1",
        refreshToken = "ref+2",
        userId = "42",
        login = "cool_user",
        scopes = setOf("user:read:chat", "moderator:read:chatters"),
        expiresAtMs = 1_765_000_000_000L,
    )

    private class MemoryStore : SecretStore {
        val values = mutableMapOf<String, String>()
        override fun read(key: String): String? = values[key]
        override fun write(key: String, value: String) {
            values[key] = value
        }
        override fun clear(key: String) {
            values.remove(key)
        }
    }

    @Test
    fun `запись и чтение токенов без потерь`() {
        assertEquals(tokens, TokenCodec.decode(TokenCodec.encode(tokens)))
    }

    @Test
    fun `читает запись которую писал org json до KMP`() {
        // org.json экранирует «/» как «\/» — уже залогиненные не должны вылететь после обновления
        val legacy = """{"access":"acc\/1","refresh":"ref+2","user_id":"42","login":"cool_user",""" +
            """"scopes":["user:read:chat","moderator:read:chatters"],"expires_at":1765000000000}"""
        assertEquals(tokens, TokenCodec.decode(legacy))
    }

    @Test
    fun `пишет те же поля что и раньше`() {
        val json = parseObject(TokenCodec.encode(tokens))
        assertEquals(setOf("access", "refresh", "user_id", "login", "scopes", "expires_at"), json.keys)
    }

    @Test
    fun `битая или неполная запись — не залогинен`() {
        assertNull(TokenCodec.decode("not json"))
        assertNull(TokenCodec.decode("""{"access":"a","refresh":"r"}"""))
    }

    @Test
    fun `стор пишет под прежним ключом и очищает его`() {
        val memory = MemoryStore()
        val store = TokenStoreImpl(memory)

        store.save(tokens)
        assertEquals(setOf("tokens"), memory.values.keys)
        assertEquals(tokens, store.load())

        store.clear()
        assertNull(store.load())
    }
}
