package com.gofermail.android

import java.net.URI
import java.util.Locale

internal class Server private constructor(val origin: URI) {
    fun page(value: String): URI? {
        val target = parseURI(value)?.let(origin::resolve) ?: return null
        return target.takeIf {
            properOrigin(it) && it.host.equals(origin.host, ignoreCase = true) &&
                effectivePort(it) == effectivePort(origin)
        }
    }

    companion object {
        fun fromInput(value: String): Server? {
            val address = value.trim()
            val url = parseURI(if ("://" in address) address else "https://$address") ?: return null
            if (!properOrigin(url) || url.path !in listOf("", "/") ||
                url.rawQuery != null || url.rawFragment != null
            ) return null
            return Server(URI("https", null, url.host.lowercase(Locale.ROOT),
                url.port.takeUnless { it == 443 } ?: -1, null, null, null))
        }

        private fun properOrigin(uri: URI): Boolean =
            uri.scheme.equals("https", ignoreCase = true) && uri.host != null &&
                uri.rawUserInfo == null && (uri.port == -1 || uri.port in 1..65535)

        private fun effectivePort(uri: URI): Int = if (uri.port == -1) 443 else uri.port

        private fun parseURI(value: String): URI? = try {
            URI(value)
        } catch (_: java.net.URISyntaxException) {
            null
        }
    }
}
