package com.closetalker.android

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.closetalker.core.storage.ChatThread

/** Builds every notification on the phone itself. Message text is never put in one. */
object AppNotifications {
    const val CONNECTION_ID = 1
    const val ACTION_OPEN_CHAT = "com.closetalker.android.OPEN_CHAT"
    const val EXTRA_PEER_ID = "peer_id"

    private const val MESSAGE_ID = 2
    private const val CHANNEL_CONNECTION = "connection"
    private const val CHANNEL_MESSAGES = "messages"
    private const val ACCENT = 0xFF00685F.toInt()

    fun createChannels(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_MESSAGES, "Messages", NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(CHANNEL_CONNECTION, "Background connection", NotificationManager.IMPORTANCE_LOW)
                    .apply { setShowBadge(false) },
            ),
        )
    }

    fun canShowMessages(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        val channel = context.getSystemService(NotificationManager::class.java)
            .getNotificationChannel(CHANNEL_MESSAGES)
        return channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun connection(context: Context, problem: RadioProblem?): Notification =
        NotificationCompat.Builder(context, CHANNEL_CONNECTION)
            .setSmallIcon(R.drawable.ic_nearby)
            .setColor(ACCENT)
            .setContentTitle(if (problem == null) "Reachable nearby" else "Not reachable")
            .setContentText(problem?.title ?: "People nearby can message you")
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openApp(context, peerId = null))
            .addAction(
                0,
                "Turn off",
                PendingIntent.getService(
                    context,
                    0,
                    BackgroundConnectionService.intent(context, BackgroundConnectionService.ACTION_TURN_OFF),
                    PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()

    fun updateConnection(context: Context, problem: RadioProblem?) =
        post(context, tag = null, id = CONNECTION_ID, notification = connection(context, problem))

    fun showMessage(context: Context, thread: ChatThread) {
        val text = if (thread.unreadCount > 1) "${thread.unreadCount} new messages" else "New message"
        val hidden = messageBuilder(context).setContentTitle("CloseTalker").setContentText("New message").build()
        val notification = messageBuilder(context)
            .setContentTitle(thread.peerDisplayName)
            .setContentText(text)
            .setNumber(thread.unreadCount)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(hidden)
            .setContentIntent(openApp(context, thread.peerId))
            .setAutoCancel(true)
            .build()
        post(context, tag = thread.peerId, id = MESSAGE_ID, notification = notification)
    }

    fun clearMessage(context: Context, peerId: String) =
        NotificationManagerCompat.from(context).cancel(peerId, MESSAGE_ID)

    fun clearAll(context: Context) = NotificationManagerCompat.from(context).cancelAll()

    private fun messageBuilder(context: Context) = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
        .setSmallIcon(R.drawable.ic_chats)
        .setColor(ACCENT)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setCategory(NotificationCompat.CATEGORY_MESSAGE)

    private fun openApp(context: Context, peerId: String?): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
        if (peerId != null) {
            // The data only keeps each person's notification separate; the extra carries the ID.
            intent.setAction(ACTION_OPEN_CHAT)
                .setData(Uri.fromParts("closetalker-chat", peerId, null))
                .putExtra(EXTRA_PEER_ID, peerId)
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    @SuppressLint("MissingPermission") // Without permission Android simply doesn't show it.
    private fun post(context: Context, tag: String?, id: Int, notification: Notification) {
        runCatching { NotificationManagerCompat.from(context).notify(tag, id, notification) }
    }
}
