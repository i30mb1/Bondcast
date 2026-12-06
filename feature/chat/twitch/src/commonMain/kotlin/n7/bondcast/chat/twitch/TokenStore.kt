package n7.bondcast.chat.twitch

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Защищённое хранилище строк по ключу. Android — шифр AES/GCM с ключом в AndroidKeyStore
 * поверх SharedPreferences ([SecureBlobStore]), iOS — Keychain.
 */
internal interface SecretStore {
    fun read(key: String): String?
    fun write(key: String, value: String)
    fun clear(key: String)
}

/** Персист токенов Twitch в шифрованном сторе. Один инстанс на приложение. */
internal interface TokenStore {
    fun load(): TwitchTokens?
    fun save(tokens: TwitchTokens)
    fun clear()
}

internal class TokenStoreImpl(private val store: SecretStore) : TokenStore {

    override fun load(): TwitchTokens? = store.read(KEY)?.let(TokenCodec::decode)

    override fun save(tokens: TwitchTokens) {
        store.write(KEY, TokenCodec.encode(tokens))
    }

    override fun clear() {
        store.clear(KEY)
    }

    internal companion object {
        /** Имя SharedPreferences на Android — не менять: в нём токены уже залогиненных. */
        const val PREFS = "twitch_auth"

        /** Ключ записи — не менять по той же причине. */
        const val KEY = "tokens"
    }
}

/**
 * JSON токенов — тот же формат, что писал org.json до KMP: поля access, refresh, user_id,
 * login, scopes, expires_at. Битая или неполная запись — null (как будто не залогинен).
 */
internal object TokenCodec {

    fun encode(tokens: TwitchTokens): String = buildJsonObject {
        put("access", tokens.accessToken)
        put("refresh", tokens.refreshToken)
        put("user_id", tokens.userId)
        put("login", tokens.login)
        put("scopes", JsonArray(tokens.scopes.map(::JsonPrimitive)))
        put("expires_at", tokens.expiresAtMs)
    }.toString()

    fun decode(raw: String): TwitchTokens? = runCatching {
        val json = parseObject(raw)
        TwitchTokens(
            accessToken = json.string("access"),
            refreshToken = json.string("refresh"),
            userId = json.string("user_id"),
            login = json.string("login"),
            scopes = json.array("scopes").strings(),
            expiresAtMs = json.long("expires_at"),
        )
    }.getOrNull()
}
