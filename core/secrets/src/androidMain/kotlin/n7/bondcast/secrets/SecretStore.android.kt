package n7.bondcast.secrets

import android.content.Context

/** @param name у каждого сервиса своё. */
public fun secretStore(context: Context, name: String): SecretStore = SecureBlobStore(context, name)
