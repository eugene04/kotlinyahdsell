package com.gari.yahdsell2.server

import com.gari.yahdsell2.shared.api.ApiJson
import com.gari.yahdsell2.shared.model.FeeConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import org.slf4j.LoggerFactory
import java.io.File
import java.sql.Connection

/** Everything the routes need, created once at startup. */
class App(
    val config: ServerConfig,
    val db: Db,
    val storage: MediaStorage,
    val push: PushSender,
    val mailer: Mailer,
    val stripe: StripeClient
) {
    val tokens = Tokens(config.jwtSecret)
    val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val log = LoggerFactory.getLogger("yahdsell.app")

    fun isAdmin(role: String, email: String) = role == "admin" || email.lowercase() in config.adminEmails

    fun fees(c: Connection): FeeConfig {
        val values = c.list("SELECT key, value FROM settings WHERE key LIKE 'fee.%'") { it.str("key") to it.str("value") }.toMap()
        return FeeConfig(
            listingFeeCents = values["fee.listing"]?.toLongOrNull() ?: 0,
            bumpFeeCents = values["fee.bump"]?.toLongOrNull() ?: 0,
            featureFeeCents = values["fee.feature"]?.toLongOrNull() ?: 0
        )
    }

    fun saveFees(c: Connection, fees: FeeConfig) {
        listOf("fee.listing" to fees.listingFeeCents, "fee.bump" to fees.bumpFeeCents, "fee.feature" to fees.featureFeeCents)
            .forEach { (k, v) ->
                c.exec("INSERT INTO settings (key, value) VALUES (?, ?) ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value", listOf(k, v.toString()))
            }
    }

    /** A notification to keep in the user's list (inside the caller's transaction). Push is sent afterwards. */
    data class Note(val userId: String, val title: String, val body: String, val type: String, val data: Map<String, String> = emptyMap(), val store: Boolean = true)

    fun storeNotes(c: Connection, notes: List<Note>) {
        notes.filter { it.store }.forEach { n ->
            c.exec(
                "INSERT INTO notifications (id, user_id, title, body, type, data_json, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                listOf(newId(), n.userId, n.title.take(200), n.body.take(500), n.type, ApiJson.encodeToString(n.data), now())
            )
        }
    }

    /** Sends phone notifications without making the request wait. */
    fun pushNotes(notes: List<Note>) {
        if (!push.enabled || notes.isEmpty()) return
        background.launch {
            for (n in notes) {
                runCatching {
                    val tokens = db.read { c -> c.list("SELECT token FROM push_tokens WHERE user_id = ?", listOf(n.userId)) { it.str("token") } }
                    for (t in tokens) {
                        if (!push.send(t, n.title, n.body, n.data + ("type" to n.type))) {
                            db.read { c -> c.exec("DELETE FROM push_tokens WHERE token = ?", listOf(t)) }
                        }
                    }
                }.onFailure { log.warn("Push failed: {}", it.message) }
            }
        }
    }

    /** Stores and pushes in one go, for code that isn't already inside a transaction. */
    suspend fun notify(notes: List<Note>) {
        if (notes.isEmpty()) return
        db.tx { storeNotes(it, notes) }
        pushNotes(notes)
    }

    companion object {
        fun create(config: ServerConfig): App {
            val log = LoggerFactory.getLogger("yahdsell.app")
            val db = Db(config)
            db.migrate()
            val storage: MediaStorage = if (config.supabaseStorageEnabled) {
                SupabaseStorage(config.supabaseUrl!!.trimEnd('/'), config.supabaseKey!!, config.supabaseBucket).also { supabase ->
                    // Make the public "media" bucket if this is a new Supabase project.
                    // A failure here is logged, not fatal: uploads try again when the bucket is missing.
                    runCatching { kotlinx.coroutines.runBlocking { supabase.ensureBucket() } }
                        .onFailure { log.warn("Could not check the storage bucket: {}", it.message) }
                }
            } else {
                LocalStorage(File(config.mediaDir), config.publicBaseUrl)
            }
            log.info("Media storage: {}", storage.description)
            val app = App(config, db, storage, PushSender(config.fcmServiceAccountJson), Mailer(config), StripeClient(config.stripeSecretKey, config.stripeWebhookSecret))
            log.info("Push: {}, payments: {}, email: {}", app.push.enabled, app.stripe.enabled, app.mailer.enabled)
            return app
        }
    }
}
