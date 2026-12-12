package com.gari.yahdsell2.server

import com.gari.yahdsell2.shared.api.ApiJson
import com.gari.yahdsell2.shared.model.*
import io.ktor.http.HttpStatusCode
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.sql.Connection

object Chats {
    /** Finds or creates the one conversation between two people. */
    fun ensure(c: Connection, user1: String, user2: String, productId: String?): String {
        val (a, b) = if (user1 < user2) user1 to user2 else user2 to user1
        val existing = c.one("SELECT id FROM chats WHERE user_a = ? AND user_b = ?", listOf(a, b)) { it.str("id") }
        if (existing != null) {
            if (productId != null) c.exec("UPDATE chats SET product_id = ? WHERE id = ?", listOf(productId, existing))
            return existing
        }
        val id = newId()
        val t = now()
        c.exec(
            "INSERT INTO chats (id, user_a, user_b, product_id, last_activity, created_at) VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (user_a, user_b) DO NOTHING",
            listOf(id, a, b, productId, t, t)
        )
        return c.one("SELECT id FROM chats WHERE user_a = ? AND user_b = ?", listOf(a, b)) { it.str("id") }!!
    }

    fun post(c: Connection, chatId: String, senderId: String, m: SendMessageRequest): ChatMessage {
        val id = newId()
        val t = now()
        c.exec(
            "INSERT INTO messages (id, chat_id, sender_id, type, text, image_url, video_url, lat, lng, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            listOf(id, chatId, senderId, m.type, m.text, m.imageUrl, m.videoUrl, m.location?.lat, m.location?.lng, t)
        )
        val preview = when (m.type) {
            MessageType.IMAGE -> "Photo"
            MessageType.VIDEO -> "Video"
            MessageType.LOCATION -> "Location"
            else -> m.text.take(200)
        }
        c.exec("UPDATE chats SET last_message = ?, last_activity = ? WHERE id = ?", listOf(preview, t, chatId))
        c.exec(
            "INSERT INTO chat_reads (chat_id, user_id, last_read_at) VALUES (?, ?, ?) ON CONFLICT (chat_id, user_id) DO UPDATE SET last_read_at = EXCLUDED.last_read_at",
            listOf(chatId, senderId, t)
        )
        return c.one("SELECT * FROM messages WHERE id = ?", listOf(id)) { it.toMessage() }!!
    }

    private const val SUMMARY_SELECT = """
        SELECT ch.*, o.id AS other_id, o.display_name AS other_name, o.profile_pic_url AS other_pic, o.is_verified AS other_verified,
               p.name AS product_name, p.image_urls AS product_images,
               (SELECT count(*) FROM messages m WHERE m.chat_id = ch.id AND m.sender_id <> ?
                  AND m.created_at > coalesce((SELECT last_read_at FROM chat_reads r WHERE r.chat_id = ch.id AND r.user_id = ?), 0)) AS unread
        FROM chats ch
        JOIN users o ON o.id = CASE WHEN ch.user_a = ? THEN ch.user_b ELSE ch.user_a END
        LEFT JOIN products p ON p.id = ch.product_id
    """

    private fun java.sql.ResultSet.toSummary() = ChatSummary(
        id = str("id"),
        otherUser = toLiteProfile("other_"),
        productId = strOrNull("product_id"),
        productName = strOrNull("product_name"),
        productImageUrl = stringList("product_images").firstOrNull(),
        lastMessage = str("last_message"),
        lastActivity = getLong("last_activity"),
        unreadCount = getInt("unread")
    )

    fun list(c: Connection, userId: String) = c.list(
        "$SUMMARY_SELECT WHERE (ch.user_a = ? OR ch.user_b = ?) AND (ch.last_message <> '' OR EXISTS (SELECT 1 FROM messages m WHERE m.chat_id = ch.id)) ORDER BY ch.last_activity DESC LIMIT 200",
        listOf(userId, userId, userId, userId, userId)
    ) { it.toSummary() }

    fun summary(c: Connection, chatId: String, userId: String): ChatSummary {
        val s = c.one("$SUMMARY_SELECT WHERE ch.id = ? AND (ch.user_a = ? OR ch.user_b = ?)", listOf(userId, userId, userId, chatId, userId, userId)) { it.toSummary() }
        return s ?: notFound("This conversation doesn't exist.")
    }
}

fun Route.chatRoutes(app: App) {
    authenticate("jwt") {
        get("/chats") {
            val user = call.user()
            call.respond(app.db.read { Chats.list(it, user.id) })
        }

        post("/chats") {
            val user = call.user()
            val req = call.receive<OpenChatRequest>()
            if (req.recipientId == user.id) badRequest("You can't message yourself.")
            val summary = app.db.tx { c ->
                if (c.count("SELECT count(*) FROM users WHERE id = ? AND deleted_at IS NULL", listOf(req.recipientId)) == 0) notFound("This user doesn't exist.")
                req.productId?.let { pid -> if (c.count("SELECT count(*) FROM products WHERE id = ?", listOf(pid)) == 0) notFound("This listing doesn't exist.") }
                Chats.summary(c, Chats.ensure(c, user.id, req.recipientId, req.productId), user.id)
            }
            call.respond(summary)
        }

        get("/chats/{id}") {
            val user = call.user()
            val id = call.pathId()
            call.respond(app.db.read { Chats.summary(it, id, user.id) })
        }

        get("/chats/{id}/messages") {
            val user = call.user()
            val id = call.pathId()
            val after = call.request.queryParameters["after"]?.toLongOrNull()
            val messages = app.db.read { c ->
                Chats.summary(c, id, user.id)
                if (after != null) {
                    c.list("SELECT * FROM messages WHERE chat_id = ? AND created_at > ? ORDER BY created_at LIMIT 500", listOf(id, after)) { it.toMessage() }
                } else {
                    c.list("SELECT * FROM (SELECT * FROM messages WHERE chat_id = ? ORDER BY created_at DESC LIMIT 300) t ORDER BY created_at", listOf(id)) { it.toMessage() }
                }
            }
            call.respond(messages)
        }

        post("/chats/{id}/messages") {
            val user = call.user()
            val id = call.pathId()
            val req = call.receive<SendMessageRequest>()
            val clean = when (req.type) {
                MessageType.TEXT -> SendMessageRequest(MessageType.TEXT, Validate.text(req.text, "Message", 4000, required = true))
                MessageType.IMAGE -> SendMessageRequest(MessageType.IMAGE, Validate.text(req.text, "Caption", 500), imageUrl = Validate.url(req.imageUrl, "Photo") ?: badRequest("Photo is missing."))
                MessageType.VIDEO -> SendMessageRequest(MessageType.VIDEO, Validate.text(req.text, "Caption", 500), videoUrl = Validate.url(req.videoUrl, "Video") ?: badRequest("Video is missing."))
                MessageType.LOCATION -> {
                    val loc = req.location ?: badRequest("Location is missing.")
                    Validate.location(loc.lat, loc.lng)
                    SendMessageRequest(MessageType.LOCATION, Validate.text(req.text, "Note", 300), location = loc)
                }
                else -> badRequest("This kind of message isn't supported.")
            }
            val (message, notes) = app.db.tx { c ->
                val s = Chats.summary(c, id, user.id)
                val m = Chats.post(c, id, user.id, clean)
                val preview = when (clean.type) {
                    MessageType.IMAGE -> "Sent a photo"
                    MessageType.VIDEO -> "Sent a video"
                    MessageType.LOCATION -> "Shared a location"
                    else -> clean.text.take(120)
                }
                // Messages go to the phone only; the chat list already shows them, so they aren't added to notifications.
                m to listOf(App.Note(s.otherUser.id, user.displayName, preview, "chat", mapOf("chatId" to id), store = false))
            }
            app.pushNotes(notes)
            call.respond(message)
        }

        post("/chats/{id}/read") {
            val user = call.user()
            val id = call.pathId()
            app.db.tx { c ->
                Chats.summary(c, id, user.id)
                c.exec(
                    "INSERT INTO chat_reads (chat_id, user_id, last_read_at) VALUES (?, ?, ?) ON CONFLICT (chat_id, user_id) DO UPDATE SET last_read_at = EXCLUDED.last_read_at",
                    listOf(id, user.id, now())
                )
            }
            call.respond(HttpStatusCode.NoContent)
        }
    }
}

private val dataSerializer = MapSerializer(String.serializer(), String.serializer())

fun Route.notificationRoutes(app: App) {
    authenticate("jwt") {
        get("/notifications") {
            val user = call.user()
            val items = app.db.read { c ->
                c.list("SELECT * FROM notifications WHERE user_id = ? ORDER BY created_at DESC LIMIT 200", listOf(user.id)) {
                    AppNotification(
                        id = it.str("id"), title = it.str("title"), body = it.str("body"), type = it.str("type"),
                        data = runCatching { ApiJson.decodeFromString(dataSerializer, it.str("data_json")) }.getOrDefault(emptyMap()),
                        isRead = it.getBoolean("is_read"), createdAt = it.getLong("created_at")
                    )
                }
            }
            call.respond(items)
        }

        post("/notifications/{id}/read") {
            val user = call.user()
            val id = call.pathId()
            app.db.tx { c -> c.exec("UPDATE notifications SET is_read = true WHERE id = ? AND user_id = ?", listOf(id, user.id)) }
            call.respond(HttpStatusCode.NoContent)
        }

        post("/notifications/read-all") {
            val user = call.user()
            app.db.tx { c -> c.exec("UPDATE notifications SET is_read = true WHERE user_id = ?", listOf(user.id)) }
            call.respond(HttpStatusCode.NoContent)
        }

        delete("/notifications") {
            val user = call.user()
            app.db.tx { c -> c.exec("DELETE FROM notifications WHERE user_id = ?", listOf(user.id)) }
            call.respond(HttpStatusCode.NoContent)
        }
    }
}
