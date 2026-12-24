package com.chefski.flank.notify

import android.content.Context
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat

/** The kinds of notification someone can turn off one by one in the system's settings. */
internal object Channels {
    fun reminders(context: Context) = channel(
        context, "reminders", "Match reminders", "Before your favourite teams play", NotificationManagerCompat.IMPORTANCE_HIGH,
    )

    fun live(context: Context) = channel(
        context, "live", "Followed matches", "The score of matches you follow", NotificationManagerCompat.IMPORTANCE_LOW,
    )

    private fun channel(context: Context, id: String, name: String, description: String, importance: Int): String {
        NotificationManagerCompat.from(context).createNotificationChannel(
            NotificationChannelCompat.Builder(id, importance).setName(name).setDescription(description).build(),
        )
        return id
    }
}
