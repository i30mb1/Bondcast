package n7.bondcast.secrets

/**
 * Защищённое хранилище строк по ключу: ключи от чужих сервисов, а не настройки. Android — шифр AES/GCM с ключом в
 * AndroidKeyStore поверх SharedPreferences, iOS — Keychain.
 */
public interface SecretStore {
    public fun read(key: String): String?
    public fun write(key: String, value: String)
    public fun clear(key: String)
}
