package com.gofermail.android

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import org.json.JSONException
import org.json.JSONObject
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage

class GoferPushService : PushService() {
    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) =
        PushSubscriptions.endpoint(applicationContext, instance, endpoint)

    override fun onRegistrationFailed(reason: FailedReason, instance: String) =
        PushSubscriptions.failed(applicationContext, instance)

    override fun onUnregistered(instance: String) =
        PushSubscriptions.failed(applicationContext, instance, unregistered = true)

    override fun onMessage(message: PushMessage, instance: String) {
        if (!message.decrypted || !notificationsAllowed(this)) return
        val server = getSharedPreferences("app", MODE_PRIVATE).getString("server", null)
            ?.let(Server::fromInput) ?: return
        if (!PushSubscriptions.isCurrent(this, server, instance)) return
        val payload = try {
            JSONObject(message.content.toString(Charsets.UTF_8))
        } catch (_: JSONException) {
            return
        }
        val page = server.page(payload.optString("url", "/")) ?: server.origin
        val tag = payload.optString("tag").ifBlank { "gofer-notification" }
        val launch = Intent(this, MainActivity::class.java).apply {
            action = OPEN_NOTIFICATION
            // Make different tags use distinct PendingIntents, even if they open the same folder.
            data = Uri.Builder().scheme("gofer").authority("notification").appendPath(tag).build()
            putExtra("page", page.toString())
            putExtra("instance", instance)
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(
            CHANNEL, getString(R.string.notifications), NotificationManager.IMPORTANCE_DEFAULT
        ))
        val body = payload.optString("body", getString(R.string.push_new))
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.notification_icon)
            .setContentTitle(payload.optString("title").ifBlank { getString(R.string.app_name) })
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(PendingIntent.getActivity(
                this, 0, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            ))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .build()
        manager.notify(tag, 1, notification)
    }

    companion object {
        const val OPEN_NOTIFICATION = "com.gofermail.android.OPEN_NOTIFICATION"
        private const val CHANNEL = "gofer-web-push"

        fun notificationsAllowed(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java)
            return (Build.VERSION.SDK_INT < 33 ||
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
                manager.areNotificationsEnabled() &&
                manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }
    }
}
