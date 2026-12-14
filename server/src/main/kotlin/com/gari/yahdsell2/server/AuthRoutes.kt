package com.gari.yahdsell2.server

import com.gari.yahdsell2.shared.model.*
import io.ktor.http.HttpStatusCode
import io.ktor.server.auth.authenticate
import io.ktor.server.plugins.ratelimit.rateLimit
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import org.slf4j.LoggerFactory

private val log = LoggerFactory.getLogger("yahdsell.auth")

fun Route.authRoutes(app: App) {
    rateLimit(AUTH_LIMIT) {
        route("/auth") {
            post("/register") {
                val req = call.receive<RegisterRequest>()
                val email = Validate.email(req.email)
                Validate.password(req.password)
                val name = Validate.displayName(req.displayName)
                val hash = Passwords.hash(req.password)
                val id = newId()
                val me = app.db.tx { c ->
                    if (c.count("SELECT count(*) FROM users WHERE lower(email) = lower(?) AND deleted_at IS NULL", listOf(email)) > 0) {
                        conflict("An account with this email already exists. Try signing in.")
                    }
                    c.exec(
                        "INSERT INTO users (id, email, password_hash, display_name, created_at) VALUES (?, ?, ?, ?, ?)",
                        listOf(id, email, hash, name, now())
                    )
                    c.me(id, app.config.adminEmails)!!
                }
                call.respond(HttpStatusCode.Created, AuthResponse(app.tokens.create(id, 0), me))
            }

            post("/login") {
                val req = call.receive<LoginRequest>()
                val row = app.db.read { c ->
                    c.one(
                        "SELECT id, password_hash, token_version FROM users WHERE lower(email) = lower(?) AND deleted_at IS NULL",
                        listOf(req.email.trim())
                    ) { Triple(it.str("id"), it.str("password_hash"), it.getInt("token_version")) }
                }
                if (row == null || !Passwords.matches(req.password, row.second)) {
                    unauthorized("That email and password don't match.")
                }
                val me = app.db.read { it.me(row.first, app.config.adminEmails)!! }
                call.respond(AuthResponse(app.tokens.create(row.first, row.third), me))
            }

            post("/forgot") {
                val req = call.receive<ForgotPasswordRequest>()
                if (!app.mailer.enabled) throw ApiError(HttpStatusCode.ServiceUnavailable, "Password reset by email isn't set up on this server yet.")
                val email = req.email.trim()
                val code = Passwords.resetCode()
                val userId = app.db.tx { c ->
                    val uid = c.one("SELECT id FROM users WHERE lower(email) = lower(?) AND deleted_at IS NULL", listOf(email)) { it.str("id") }
                    if (uid != null) {
                        c.exec("UPDATE password_resets SET used = true WHERE user_id = ?", listOf(uid))
                        c.exec(
                            "INSERT INTO password_resets (id, user_id, code_hash, expires_at, created_at) VALUES (?, ?, ?, ?, ?)",
                            listOf(newId(), uid, Passwords.hash(code), now() + 30 * 60_000L, now())
                        )
                    }
                    uid
                }
                if (userId != null) {
                    runCatching {
                        app.mailer.send(
                            email, "Your YahdSell reset code",
                            "Your code to reset your YahdSell password is $code\n\nIt works for 30 minutes. If you didn't ask for this, you can ignore this email."
                        )
                    }.onFailure { log.error("Reset email failed", it) }
                }
                // Same answer either way, so nobody can test which emails have accounts.
                call.respond(HttpStatusCode.NoContent)
            }

            post("/reset") {
                val req = call.receive<ResetPasswordRequest>()
                Validate.password(req.newPassword)
                val newHash = Passwords.hash(req.newPassword)
                val ok = app.db.tx { c ->
                    val uid = c.one("SELECT id FROM users WHERE lower(email) = lower(?) AND deleted_at IS NULL", listOf(req.email.trim())) { it.str("id") }
                        ?: return@tx false
                    val reset = c.one(
                        "SELECT id, code_hash, attempts FROM password_resets WHERE user_id = ? AND used = false AND expires_at > ? ORDER BY created_at DESC LIMIT 1",
                        listOf(uid, now())
                    ) { Triple(it.str("id"), it.str("code_hash"), it.getInt("attempts")) } ?: return@tx false
                    if (reset.third >= 5) return@tx false
                    if (!Passwords.matches(req.code.trim(), reset.second)) {
                        c.exec("UPDATE password_resets SET attempts = attempts + 1 WHERE id = ?", listOf(reset.first))
                        return@tx false
                    }
                    c.exec("UPDATE password_resets SET used = true WHERE id = ?", listOf(reset.first))
                    c.exec("UPDATE users SET password_hash = ?, token_version = token_version + 1 WHERE id = ?", listOf(newHash, uid))
                    true
                }
                if (!ok) badRequest("That code is wrong or has expired. Ask for a new one.")
                call.respond(HttpStatusCode.NoContent)
            }
        }
    }
}

fun Route.userRoutes(app: App) {
    authenticate("jwt") {
        route("/me") {
            get {
                val user = call.user()
                call.respond(app.db.read { it.me(user.id, app.config.adminEmails) } ?: notFound())
            }

            put {
                val user = call.user()
                val req = call.receive<UpdateProfileRequest>()
                val name = Validate.displayName(req.displayName)
                val bio = Validate.text(req.bio, "Bio", 500)
                val pic = Validate.url(req.profilePicUrl, "Profile picture")
                val phone = req.phone?.trim()?.takeIf { it.isNotEmpty() }?.also { if (it.length > 30) badRequest("That phone number is too long.") }
                val me = app.db.tx { c ->
                    c.exec("UPDATE users SET display_name = ?, bio = ?, profile_pic_url = ?, phone = ? WHERE id = ?", listOf(name, bio, pic, phone, user.id))
                    c.me(user.id, app.config.adminEmails)!!
                }
                call.respond(me)
            }

            delete {
                val user = call.user()
                app.db.tx { c ->
                    c.exec("UPDATE products SET status = 'removed', updated_at = ? WHERE seller_id = ? AND status IN ('active', 'pending_payment')", listOf(now(), user.id))
                    c.exec("UPDATE offers SET status = 'withdrawn' WHERE buyer_id = ? AND status = 'pending'", listOf(user.id))
                    c.exec("UPDATE swaps SET status = 'withdrawn' WHERE (proposer_id = ? OR target_id = ?) AND status = 'pending'", listOf(user.id, user.id))
                    c.exec("DELETE FROM push_tokens WHERE user_id = ?", listOf(user.id))
                    c.exec("DELETE FROM follows WHERE follower_id = ? OR followee_id = ?", listOf(user.id, user.id))
                    c.exec("DELETE FROM wishlist WHERE user_id = ?", listOf(user.id))
                    c.exec("DELETE FROM saved_searches WHERE user_id = ?", listOf(user.id))
                    c.exec("DELETE FROM notifications WHERE user_id = ?", listOf(user.id))
                    // Keep the row so chats and reviews still make sense, but erase personal details.
                    c.exec(
                        """UPDATE users SET email = ?, password_hash = '', display_name = 'Deleted user', bio = '', profile_pic_url = NULL,
                           phone = NULL, verification_requested = false, token_version = token_version + 1, deleted_at = ? WHERE id = ?""",
                        listOf("deleted-${user.id}@deleted.invalid", now(), user.id)
                    )
                }
                call.respond(HttpStatusCode.NoContent)
            }

            post("/password") {
                val user = call.user()
                val req = call.receive<ChangePasswordRequest>()
                Validate.password(req.newPassword)
                val hash = app.db.read { c -> c.one("SELECT password_hash FROM users WHERE id = ?", listOf(user.id)) { it.str("password_hash") } } ?: notFound()
                if (!Passwords.matches(req.currentPassword, hash)) badRequest("Your current password is wrong.")
                val newHash = Passwords.hash(req.newPassword)
                // Signs out other phones too; this phone signs in again with the new password.
                val (version, me) = app.db.tx { c ->
                    c.exec("UPDATE users SET password_hash = ?, token_version = token_version + 1 WHERE id = ?", listOf(newHash, user.id))
                    val v = c.one("SELECT token_version FROM users WHERE id = ?", listOf(user.id)) { it.getInt(1) }!!
                    v to c.me(user.id, app.config.adminEmails)!!
                }
                call.respond(AuthResponse(app.tokens.create(user.id, version), me))
            }

            get("/counts") {
                val user = call.user()
                val counts = app.db.read { c ->
                    Counts(
                        unreadNotifications = c.count("SELECT count(*) FROM notifications WHERE user_id = ? AND is_read = false", listOf(user.id)),
                        unreadChats = c.count(
                            """SELECT count(*) FROM chats ch
                               LEFT JOIN chat_reads r ON r.chat_id = ch.id AND r.user_id = ?
                               WHERE (ch.user_a = ? OR ch.user_b = ?)
                                 AND EXISTS (SELECT 1 FROM messages m WHERE m.chat_id = ch.id AND m.sender_id <> ? AND m.created_at > coalesce(r.last_read_at, 0))""",
                            listOf(user.id, user.id, user.id, user.id)
                        )
                    )
                }
                call.respond(counts)
            }

            post("/push-tokens") {
                val user = call.user()
                val token = call.receive<PushTokenRequest>().token.trim()
                if (token.isEmpty() || token.length > 4096) badRequest("Invalid push token.")
                app.db.tx { c ->
                    c.exec(
                        "INSERT INTO push_tokens (token, user_id, created_at) VALUES (?, ?, ?) ON CONFLICT (token) DO UPDATE SET user_id = EXCLUDED.user_id, created_at = EXCLUDED.created_at",
                        listOf(token, user.id, now())
                    )
                }
                call.respond(HttpStatusCode.NoContent)
            }

            post("/push-tokens/remove") {
                val user = call.user()
                val token = call.receive<PushTokenRequest>().token
                app.db.tx { c -> c.exec("DELETE FROM push_tokens WHERE token = ? AND user_id = ?", listOf(token, user.id)) }
                call.respond(HttpStatusCode.NoContent)
            }

            post("/verification-request") {
                val user = call.user()
                app.db.tx { c -> c.exec("UPDATE users SET verification_requested = true WHERE id = ? AND is_verified = false", listOf(user.id)) }
                call.respond(HttpStatusCode.NoContent)
            }
        }
    }

    authenticate("jwt", optional = true) {
        get("/users/{id}") {
            val viewer = call.userOrNull()
            val id = call.pathId()
            call.respond(app.db.read { it.userProfile(id, viewer?.id) } ?: notFound("This user doesn't exist."))
        }

        get("/users/{id}/reviews") {
            val id = call.pathId()
            val reviews = app.db.read { c ->
                c.list(
                    """SELECT r.*, u.display_name AS reviewer_name, u.profile_pic_url AS reviewer_pic
                       FROM reviews r JOIN users u ON u.id = r.reviewer_id WHERE r.seller_id = ? ORDER BY r.created_at DESC LIMIT 200""",
                    listOf(id)
                ) { it.toReview() }
            }
            call.respond(reviews)
        }
    }

    authenticate("jwt") {
        post("/users/{id}/follow") {
            val user = call.user()
            val id = call.pathId()
            if (id == user.id) badRequest("You can't follow yourself.")
            val added = app.db.tx { c ->
                if (c.count("SELECT count(*) FROM users WHERE id = ? AND deleted_at IS NULL", listOf(id)) == 0) notFound("This user doesn't exist.")
                c.exec("INSERT INTO follows (follower_id, followee_id, created_at) VALUES (?, ?, ?) ON CONFLICT DO NOTHING", listOf(user.id, id, now())) > 0
            }
            if (added) app.notify(listOf(App.Note(id, "New follower", "${user.displayName} started following you.", "follow", mapOf("userId" to user.id))))
            call.respond(HttpStatusCode.NoContent)
        }

        delete("/users/{id}/follow") {
            val user = call.user()
            val id = call.pathId()
            app.db.tx { c -> c.exec("DELETE FROM follows WHERE follower_id = ? AND followee_id = ?", listOf(user.id, id)) }
            call.respond(HttpStatusCode.NoContent)
        }

        post("/users/{id}/reviews") {
            val user = call.user()
            val id = call.pathId()
            val req = call.receive<ReviewRequest>()
            if (id == user.id) badRequest("You can't review yourself.")
            if (req.rating !in 1..5) badRequest("Choose a rating from 1 to 5 stars.")
            val comment = Validate.text(req.comment, "Review", 1000)
            val review = app.db.tx { c ->
                if (c.count("SELECT count(*) FROM users WHERE id = ? AND deleted_at IS NULL", listOf(id)) == 0) notFound("This user doesn't exist.")
                // Only people who dealt with the seller can review them: a chat, an accepted offer, a won auction or a swap.
                val dealt = c.count(
                    """SELECT count(*) FROM (
                         SELECT 1 FROM chats WHERE (user_a = ? AND user_b = ?) OR (user_a = ? AND user_b = ?)
                         UNION ALL SELECT 1 FROM offers o JOIN products p ON p.id = o.product_id WHERE o.buyer_id = ? AND p.seller_id = ?
                         UNION ALL SELECT 1 FROM swaps WHERE (proposer_id = ? AND target_id = ?) OR (proposer_id = ? AND target_id = ?)
                       ) t""",
                    listOf(user.id, id, id, user.id, user.id, id, user.id, id, id, user.id)
                )
                if (dealt == 0) forbidden("You can review a seller after you've chatted or traded with them.")
                c.exec(
                    """INSERT INTO reviews (id, seller_id, reviewer_id, rating, comment, created_at) VALUES (?, ?, ?, ?, ?, ?)
                       ON CONFLICT (seller_id, reviewer_id) DO UPDATE SET rating = EXCLUDED.rating, comment = EXCLUDED.comment, created_at = EXCLUDED.created_at""",
                    listOf(newId(), id, user.id, req.rating, comment, now())
                )
                c.exec(
                    """UPDATE users SET average_rating = coalesce((SELECT avg(rating) FROM reviews WHERE seller_id = ?), 0),
                       rating_count = (SELECT count(*) FROM reviews WHERE seller_id = ?) WHERE id = ?""",
                    listOf(id, id, id)
                )
                c.one(
                    """SELECT r.*, u.display_name AS reviewer_name, u.profile_pic_url AS reviewer_pic
                       FROM reviews r JOIN users u ON u.id = r.reviewer_id WHERE r.seller_id = ? AND r.reviewer_id = ?""",
                    listOf(id, user.id)
                ) { it.toReview() }!!
            }
            app.notify(listOf(App.Note(id, "New review", "${user.displayName} gave you ${req.rating} star${if (req.rating == 1) "" else "s"}.", "review", mapOf("userId" to id))))
            call.respond(review)
        }
    }
}

fun java.sql.ResultSet.toReview() = Review(
    id = str("id"),
    sellerId = str("seller_id"),
    reviewerId = str("reviewer_id"),
    reviewerName = str("reviewer_name"),
    reviewerPicUrl = strOrNull("reviewer_pic"),
    rating = getInt("rating"),
    comment = str("comment"),
    createdAt = getLong("created_at")
)
