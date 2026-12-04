package com.gofermail.android

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.webkit.CookieManager
import org.json.JSONObject
import org.unifiedpush.android.connector.UnifiedPush
import org.unifiedpush.android.connector.data.PushEndpoint
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

internal object PushSubscriptions {
    private const val SUBSCRIPTION = "/api/push/subscription"
    private val worker = Executors.newSingleThreadExecutor()

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences("push", Context.MODE_PRIVATE)

    private fun cookies(server: Server): String =
        CookieManager.getInstance().getCookie(server.origin.toString()).orEmpty()

    private fun sessionMatches(context: Context, server: Server, jar: String): Boolean =
        prefs(context).let {
            it.getString("server", null) == server.origin.toString() &&
                it.getString("session", null) == sessionFingerprint(jar)
        }

    fun isCurrent(context: Context, server: Server, instance: String?): Boolean =
        !instance.isNullOrEmpty() && instance == prefs(context).getString("instance", null) &&
            sessionMatches(context, server, cookies(server))

    fun hasRegistration(context: Context): Boolean = prefs(context).contains("instance")

    fun status(context: Context, server: Server): Int {
        val state = prefs(context)
        return when {
            !sessionMatches(context, server, cookies(server)) -> R.string.push_intro
            state.contains("failure") -> R.string.push_failed
            !state.contains("instance") -> R.string.push_intro
            !state.contains("endpoint") -> R.string.push_pending
            !GoferPushService.notificationsAllowed(context) -> R.string.push_permission
            else -> R.string.push_ready
        }
    }

    fun enable(activity: Activity, server: Server, result: (Int) -> Unit) {
        val context = activity.applicationContext
        if (UnifiedPush.getDistributors(context).isEmpty()) {
            result(R.string.push_needs_distributor)
            return
        }
        val jar = cookies(server)
        worker.execute {
            val vapid = try {
                request(server, jar, "GET", "/api/push/vapid-public-key").optString("public_key")
            } catch (_: IOException) {
                result(R.string.push_sign_in)
                return@execute
            }
            if (vapid.isEmpty()) {
                result(R.string.push_needs_server)
                return@execute
            }
            activity.runOnUiThread {
                if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                UnifiedPush.tryUseCurrentOrDefaultDistributor(activity) { selected ->
                    if (selected && !activity.isDestroyed && !activity.isFinishing) {
                        worker.execute {
                            val selectedServer = context.getSharedPreferences("app", Context.MODE_PRIVATE)
                                .getString("server", null)
                            if (selectedServer != server.origin.toString() ||
                                sessionFingerprint(jar) != sessionFingerprint(cookies(server))
                            ) {
                                result(R.string.push_sign_in)
                                return@execute
                            }
                            val state = prefs(context)
                            val previous = state.getString("instance", null)
                            val reuse = previous != null && sessionMatches(context, server, jar)
                            val instance = if (reuse) previous!! else UUID.randomUUID().toString()
                            if (!reuse && previous != null) {
                                unregister(context, state, previous)
                            }
                            state.edit().putString("instance", instance)
                                .putString("server", server.origin.toString())
                                .putString("session", sessionFingerprint(jar)).remove("failure").apply()
                            UnifiedPush.register(context, instance = instance, vapid = vapid)
                            result(R.string.push_pending)
                        }
                    }
                }
            }
        }
    }

    fun endpoint(context: Context, instance: String, endpoint: PushEndpoint) {
        worker.execute {
            val state = prefs(context)
            val server = state.getString("server", null)?.let(Server::fromInput) ?: return@execute
            val jar = cookies(server)
            if (instance != state.getString("instance", null) || !sessionMatches(context, server, jar)) return@execute
            val keys = endpoint.pubKeySet
            val address = try { URI(endpoint.url) } catch (_: java.net.URISyntaxException) { null }
            if (keys == null || address?.scheme != "https" || address.host == null || address.userInfo != null) {
                state.edit().putBoolean("failure", true).apply()
                return@execute
            }
            // A temporary endpoint may be replaced by the distributor as soon as connectivity returns.
            if (endpoint.temporary) return@execute
            val payload = endpointJSON(endpoint.url).put(
                "keys", JSONObject().put("p256dh", keys.pubKey).put("auth", keys.auth)
            )
            val previous = state.getString("endpoint", null)
            try {
                request(server, jar, "POST", SUBSCRIPTION, payload)
                if (previous == null) {
                    // The app's enable dialog explains that delivery uses the account's Web Push setting.
                    val settings = request(server, jar, "GET", "/api/settings/ui")
                    val updates = JSONObject().put("desktop_notifications", "true")
                    if (settings.optString("notification_mode") in listOf("off", "browser_tab")) {
                        updates.put("notification_mode", "auto")
                    }
                    request(server, jar, "PATCH", "/api/settings/ui", updates)
                }
                if (previous != null && previous != endpoint.url) {
                    removeEndpoint(server, jar, previous)
                }
                if (!isCurrent(context, server, instance)) {
                    removeEndpoint(server, jar, endpoint.url)
                    return@execute
                }
                state.edit().putString("endpoint", endpoint.url).remove("failure").apply()
            } catch (_: IOException) {
                if (previous != endpoint.url) removeEndpoint(server, jar, endpoint.url)
                state.edit().putBoolean("failure", true).apply()
            }
        }
    }

    fun failed(context: Context, instance: String, unregistered: Boolean = false) {
        worker.execute {
            val state = prefs(context)
            if (instance != state.getString("instance", null)) return@execute
            val server = state.getString("server", null)?.let(Server::fromInput)
            if (unregistered && server != null) removeCurrentEndpoint(context, server)
            val edit = state.edit().putBoolean("failure", true)
            if (unregistered) edit.remove("endpoint")
            edit.apply()
        }
    }

    fun test(context: Context, server: Server, result: (Int) -> Unit) {
        worker.execute {
            val jar = cookies(server)
            val endpoint = prefs(context).getString("endpoint", null)
            if (endpoint == null || !sessionMatches(context, server, jar)) {
                result(R.string.push_sign_in)
                return@execute
            }
            try {
                request(server, jar, "POST", "/api/push/test", endpointJSON(endpoint))
                result(R.string.push_test_sent)
            } catch (_: IOException) {
                result(R.string.push_test_failed)
            }
        }
    }

    fun checkSession(context: Context, server: Server) {
        val state = prefs(context)
        if (!hasRegistration(context) || sessionMatches(context, server, cookies(server))) return
        worker.execute {
            val instance = state.getString("instance", null) ?: return@execute
            if (state.getString("server", null) == server.origin.toString() &&
                !sessionMatches(context, server, cookies(server))
            ) {
                unregister(context, state, instance)
            }
        }
    }

    fun disable(context: Context, server: Server, done: () -> Unit = {}) {
        worker.execute {
            val state = prefs(context)
            val instance = state.getString("instance", null)
            if (instance != null) {
                val jar = cookies(server)
                val endpoint = state.getString("endpoint", null)
                val matches = sessionMatches(context, server, jar)
                unregister(context, state, instance)
                if (matches && endpoint != null) removeEndpoint(server, jar, endpoint)
            }
            done()
        }
    }

    private fun removeCurrentEndpoint(context: Context, server: Server) {
        val jar = cookies(server)
        val endpoint = prefs(context).getString("endpoint", null) ?: return
        if (sessionMatches(context, server, jar)) removeEndpoint(server, jar, endpoint)
    }

    private fun unregister(context: Context, state: SharedPreferences, instance: String) {
        state.edit().clear().apply()
        context.getSystemService(NotificationManager::class.java).cancelAll()
        UnifiedPush.unregister(context, instance)
    }

    private fun removeEndpoint(server: Server, jar: String, endpoint: String) {
        try {
            request(server, jar, "DELETE", SUBSCRIPTION, endpointJSON(endpoint))
        } catch (_: IOException) {
            // The distributor invalidates old endpoints when the instance unregisters.
        }
    }

    private fun endpointJSON(endpoint: String) = JSONObject().put("endpoint", endpoint)

    private fun request(server: Server, jar: String, method: String, path: String, data: JSONObject? = null): JSONObject {
        val connection = server.origin.resolve(path).toURL().openConnection() as HttpsURLConnection
        try {
            connection.requestMethod = method
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", "Gofer Android")
            if (jar.isNotEmpty()) connection.setRequestProperty("Cookie", jar)
            if (data != null) {
                connection.setRequestProperty("Origin", server.origin.toString())
                connection.setRequestProperty("Content-Type", "application/json")
                connection.doOutput = true
                connection.outputStream.use { it.write(data.toString().toByteArray()) }
            }
            if (connection.responseCode !in 200..299) throw IOException("Gofer returned ${connection.responseCode}")
            return connection.inputStream.bufferedReader().use {
                try {
                    JSONObject(it.readText())
                } catch (error: org.json.JSONException) {
                    throw IOException("Gofer returned invalid JSON", error)
                }
            }
        } finally {
            connection.disconnect()
        }
    }
}

// Bind delivery to the WebView session without persisting an additional bearer.
internal fun sessionFingerprint(cookies: String): String {
    val token = cookies.split(';').map(String::trim)
        .firstOrNull { it.startsWith("gofer_session=") }
        ?.substringAfter('=')?.takeIf(String::isNotEmpty) ?: return ""
    val hash = MessageDigest.getInstance("SHA-256").digest(token.toByteArray())
    return Base64.getEncoder().encodeToString(hash)
}
