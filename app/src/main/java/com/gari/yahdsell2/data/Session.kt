package com.gari.yahdsell2.data

import com.gari.yahdsell2.shared.api.ApiException
import com.gari.yahdsell2.shared.api.YahdApi
import com.gari.yahdsell2.shared.model.AppConfig
import com.gari.yahdsell2.shared.model.Counts
import com.gari.yahdsell2.shared.model.Me
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** Who is signed in, the server's settings and the unread counts. Shared by every screen. */
@Singleton
class Session @Inject constructor(
    private val api: YahdApi,
    private val prefs: Prefs,
    private val push: PushRegistrar
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _user = MutableStateFlow(if (prefs.token != null) prefs.cachedUser else null)
    val user: StateFlow<Me?> = _user.asStateFlow()

    private val _config = MutableStateFlow(AppConfig())
    val config: StateFlow<AppConfig> = _config.asStateFlow()

    private val _counts = MutableStateFlow(Counts())
    val counts: StateFlow<Counts> = _counts.asStateFlow()

    val isSignedIn: Boolean get() = prefs.token != null && _user.value != null

    init {
        api.onUnauthorized = { clearLocal() }
        scope.launch { refresh() }
    }

    /** Loads settings and the profile. Safe to call often. */
    suspend fun refresh() {
        runCatching { _config.value = api.config() }
        if (prefs.token != null) {
            try {
                setUser(api.me())
                push.register()
            } catch (e: ApiException) {
                if (e.isUnauthorized) clearLocal()
            }
        }
    }

    suspend fun refreshCounts() {
        if (prefs.token == null) return
        runCatching { _counts.value = api.counts() }
    }

    suspend fun login(email: String, password: String) {
        setUser(api.login(email, password))
        scope.launch { push.register() }
    }

    suspend fun register(email: String, password: String, name: String) {
        setUser(api.register(email, password, name))
        scope.launch { push.register() }
    }

    suspend fun changePassword(current: String, new: String) {
        setUser(api.changePassword(current, new))
    }

    suspend fun deleteAccount() {
        api.deleteAccount()
        clearLocal()
    }

    fun logout() {
        scope.launch {
            push.unregister()
            api.logout()
            clearLocal()
        }
    }

    fun setUser(me: Me) {
        prefs.cachedUser = me
        _user.value = me
    }

    private fun clearLocal() {
        prefs.token = null
        prefs.cachedUser = null
        _user.value = null
        _counts.value = Counts()
    }
}
