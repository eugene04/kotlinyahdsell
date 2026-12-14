package com.gari.yahdsell2.data

import android.content.Context
import com.gari.yahdsell2.shared.api.ApiJson
import com.gari.yahdsell2.shared.api.TokenStore
import com.gari.yahdsell2.shared.model.Me
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Small settings kept on the phone: the sign-in token and the last known profile (for offline starts). */
@Singleton
class Prefs @Inject constructor(@ApplicationContext context: Context) : TokenStore {
    private val prefs = context.getSharedPreferences("yahdsell", Context.MODE_PRIVATE)

    override var token: String?
        get() = prefs.getString("token", null)
        set(value) {
            prefs.edit().apply { if (value == null) remove("token") else putString("token", value) }.apply()
        }

    var cachedUser: Me?
        get() = prefs.getString("user", null)?.let { runCatching { ApiJson.decodeFromString(Me.serializer(), it) }.getOrNull() }
        set(value) {
            prefs.edit().apply {
                if (value == null) remove("user") else putString("user", ApiJson.encodeToString(Me.serializer(), value))
            }.apply()
        }

    var pushToken: String?
        get() = prefs.getString("push_token", null)
        set(value) {
            prefs.edit().apply { if (value == null) remove("push_token") else putString("push_token", value) }.apply()
        }

    var welcomeSeen: Boolean
        get() = prefs.getBoolean("welcome_seen", false)
        set(value) = prefs.edit().putBoolean("welcome_seen", value).apply()
}
