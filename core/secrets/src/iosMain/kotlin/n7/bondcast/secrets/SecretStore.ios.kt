package n7.bondcast.secrets

/** @param name у каждого сервиса своё. */
public fun secretStore(name: String): SecretStore = KeychainSecretStore(name)
