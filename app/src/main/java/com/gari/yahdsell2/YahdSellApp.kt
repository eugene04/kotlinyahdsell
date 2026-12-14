package com.gari.yahdsell2

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import dagger.hilt.android.HiltAndroidApp
import org.maplibre.android.MapLibre

@HiltAndroidApp
class YahdSellApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Open-source maps: no API key and no account needed.
        MapLibre.getInstance(this)
        val channel = NotificationChannel(
            getString(R.string.default_notification_channel_id),
            "YahdSell updates",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply { description = "Messages, offers, bids and listing updates" }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
}
