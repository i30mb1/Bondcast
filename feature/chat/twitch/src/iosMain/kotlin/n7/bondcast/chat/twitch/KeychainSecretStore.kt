package n7.bondcast.chat.twitch

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import n7.bondcast.logging.Log
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFMutableDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecItemUpdate
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData

/**
 * Хранилище секретов в Keychain: generic password, service = [service], account = ключ.
 * Доступ — после первой разблокировки и только на этом устройстве (в бэкап не уходит),
 * как ключ AndroidKeyStore на Android.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class KeychainSecretStore(private val service: String) : SecretStore {

    override fun read(key: String): String? = memScoped {
        val result = alloc<CFTypeRefVar>()
        val status = withQuery(key) { query ->
            CFDictionaryAddValue(query, kSecReturnData, kCFBooleanTrue)
            CFDictionaryAddValue(query, kSecMatchLimit, kSecMatchLimitOne)
            SecItemCopyMatching(query, result.ptr)
        }
        if (status != errSecSuccess) {
            if (status != errSecItemNotFound) Log.w(TAG, "чтение Keychain: $status")
            return@memScoped null
        }
        val data = CFBridgingRelease(result.value) as? NSData ?: return@memScoped null
        NSString.create(data = data, encoding = NSUTF8StringEncoding)?.toString()
    }

    override fun write(key: String, value: String) {
        val data = NSString.create(string = value).dataUsingEncoding(NSUTF8StringEncoding) ?: return
        val dataRef = CFBridgingRetain(data)
        try {
            val updated = withQuery(key) { query ->
                val changes = newDictionary()
                try {
                    CFDictionaryAddValue(changes, kSecValueData, dataRef)
                    SecItemUpdate(query, changes)
                } finally {
                    releaseRef(changes)
                }
            }
            if (updated != errSecItemNotFound) {
                if (updated != errSecSuccess) Log.w(TAG, "обновление Keychain: $updated")
                return
            }
            val added = withQuery(key) { query ->
                CFDictionaryAddValue(query, kSecValueData, dataRef)
                CFDictionaryAddValue(query, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
                SecItemAdd(query, null)
            }
            if (added != errSecSuccess) Log.w(TAG, "запись Keychain: $added")
        } finally {
            releaseRef(dataRef)
        }
    }

    override fun clear(key: String) {
        val status = withQuery(key) { query -> SecItemDelete(query) }
        if (status != errSecSuccess && status != errSecItemNotFound) Log.w(TAG, "удаление Keychain: $status")
    }

    /** Запрос «generic password этого service и account»; словарь и строки освобождаются после [block]. */
    private inline fun <T> withQuery(key: String, block: (CFMutableDictionaryRef?) -> T): T {
        val query = newDictionary()
        val serviceRef = CFBridgingRetain(service)
        val accountRef = CFBridgingRetain(key)
        try {
            CFDictionaryAddValue(query, kSecClass, kSecClassGenericPassword)
            CFDictionaryAddValue(query, kSecAttrService, serviceRef)
            CFDictionaryAddValue(query, kSecAttrAccount, accountRef)
            return block(query)
        } finally {
            releaseRef(query)
            releaseRef(serviceRef)
            releaseRef(accountRef)
        }
    }

    private fun newDictionary(): CFMutableDictionaryRef? =
        CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)

    private companion object {
        const val TAG = "TwitchKeychain"
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun releaseRef(ref: CFTypeRef?) {
    if (ref != null) CFRelease(ref)
}
