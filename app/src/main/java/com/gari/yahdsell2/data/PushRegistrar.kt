package com.gari.yahdsell2.data

import android.util.Log
import com.gari.yahdsell2.shared.api.YahdApi
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/** Tells the server where to send phone notifications. Push is optional: failures are ignored. */
@Singleton
class PushRegistrar @Inject constructor(
    private val api: Provider<YahdApi>,
    private val prefs: Prefs
) {
    suspend fun register(token: String? = null) {
        if (prefs.token == null) return
        try {
            val t = token ?: FirebaseMessaging.getInstance().token.await()
            api.get().registerPushToken(t)
            prefs.pushToken = t
        } catch (e: Exception) {
            Log.w("YahdSell", "Push registration skipped: ${e.message}")
        }
    }

    suspend fun unregister() {
        val t = prefs.pushToken ?: return
        runCatching { api.get().unregisterPushToken(t) }
        prefs.pushToken = null
    }
}
