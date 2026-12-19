package n7.bondcast.qr

internal class QrPayloadParserImpl : QrPayloadParser {

    override fun parse(raw: String): QrPayload {
        val text = raw.trim()
        return parseObs(text) ?: parseBondcast(text) ?: QrPayload.Unknown(raw)
    }

    // obs-websocket «Показать сведения о подключении»: obsws://<ip>:<port>/<password>
    // (пароль percent-encoded; без пароля — obsws://<ip>:<port>). См. ConnectInfo.cpp.
    private fun parseObs(text: String): QrPayload? {
        if (!text.startsWith(OBS_PREFIX)) return null
        val rest = text.removePrefix(OBS_PREFIX)
        val authority = rest.substringBefore('/')
        val password = if (rest.contains('/')) decode(rest.substringAfter('/')) else ""
        val host = authority.substringBeforeLast(':', "")
        val port = authority.substringAfterLast(':', "").toIntOrNull()
        if (host.isBlank() || port == null) return null
        return QrPayload.ObsConnect(host = host, port = port, password = password)
    }

    // свой формат под будущую генерацию: bondcast://config?host=..&port=..&name=..&...
    private fun parseBondcast(text: String): QrPayload? {
        if (!text.startsWith(BONDCAST_PREFIX)) return null
        val query = text.substringAfter('?', "")
        val params = query.split("&")
            .filter { it.isNotBlank() }
            .associate { pair ->
                pair.substringBefore('=') to decode(pair.substringAfter('=', ""))
            }
        // код «дома, по Wi-Fi»: старым сборкам host — домашний, а внешний лежит рядом
        val outside = params["outside"]?.ifBlank { null }
        return QrPayload.ServerConfig(
            host = outside ?: params["host"],
            port = params["port"]?.toIntOrNull(),
            streamName = params["name"],
            passphrase = params["pass"],
            bonding = params["bonding"]?.let { it == "1" || it.equals("true", ignoreCase = true) },
            srtlaHost = outside ?: params["srtlaHost"],
            srtlaPort = params["srtlaPort"]?.toIntOrNull(),
            obsPort = params["obsPort"]?.toIntOrNull(),
            obsPassword = params["obsPass"],
            telemetryPassword = params["telemetry"]?.ifBlank { null },
            homeHost = if (outside == null) params["home"]?.ifBlank { null } else params["host"],
        )
    }

    private fun decode(value: String): String = runCatching { percentDecode(value) }.getOrDefault(value)

    private companion object {
        const val OBS_PREFIX = "obsws://"
        const val BONDCAST_PREFIX = "bondcast://"
    }
}

/**
 * Разбор `application/x-www-form-urlencoded`, как `java.net.URLDecoder`: `+` — пробел, `%XX` — байт UTF-8.
 * Битая последовательность — исключение, тогда [QrPayloadParserImpl] оставляет строку как есть.
 */
internal fun percentDecode(value: String): String {
    if ('%' !in value && '+' !in value) return value
    val out = StringBuilder(value.length)
    val bytes = ArrayList<Byte>()
    var i = 0
    while (i < value.length) {
        val c = value[i]
        when {
            c == '%' -> {
                require(i + 2 <= value.lastIndex) { "обрыв %-последовательности" }
                bytes += value.substring(i + 1, i + 3).toInt(16).toByte()
                i += 3
                continue
            }
            else -> {
                if (bytes.isNotEmpty()) {
                    out.append(bytes.toByteArray().decodeToString(throwOnInvalidSequence = true))
                    bytes.clear()
                }
                out.append(if (c == '+') ' ' else c)
            }
        }
        i++
    }
    if (bytes.isNotEmpty()) out.append(bytes.toByteArray().decodeToString(throwOnInvalidSequence = true))
    return out.toString()
}
