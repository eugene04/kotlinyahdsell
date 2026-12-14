package com.gari.yahdsell2.server

import com.gari.yahdsell2.shared.model.*
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory

/** Admin rights come only from the server (role in the database, or ADMIN_EMAILS). */
private fun ApplicationCall.admin(): AuthUser = user().also { if (!it.isAdmin) forbidden("Only admins can do that.") }

fun Route.adminRoutes(app: App) {
    authenticate("jwt") {
        route("/admin") {
            get("/stats") {
                call.admin()
                call.respond(app.db.read { c ->
                    AdminStats(
                        users = c.count("SELECT count(*) FROM users WHERE deleted_at IS NULL"),
                        activeListings = c.count("SELECT count(*) FROM products WHERE status = 'active'"),
                        soldListings = c.count("SELECT count(*) FROM products WHERE status = 'sold'"),
                        pendingReports = c.count("SELECT count(*) FROM reports WHERE status = 'open'"),
                        pendingVerifications = c.count("SELECT count(*) FROM users WHERE verification_requested = true AND is_verified = false AND deleted_at IS NULL")
                    )
                })
            }

            get("/verification-requests") {
                call.admin()
                call.respond(app.db.read { c ->
                    c.list(
                        """SELECT u.id, u.display_name, u.email, u.profile_pic_url, u.created_at,
                                  (SELECT count(*) FROM products p WHERE p.seller_id = u.id AND p.status = 'active') AS active_count
                           FROM users u WHERE u.verification_requested = true AND u.is_verified = false AND u.deleted_at IS NULL
                           ORDER BY u.created_at LIMIT 200""",
                    ) {
                        VerificationRequest(it.str("id"), it.str("display_name"), it.str("email"), it.strOrNull("profile_pic_url"), it.getInt("active_count"), it.getLong("created_at"))
                    }
                })
            }

            post("/users/{id}/verification") {
                call.admin()
                val id = call.pathId()
                val approve = call.receive<RespondRequest>().accept
                val notes = app.db.tx { c ->
                    val n = c.exec("UPDATE users SET is_verified = ?, verification_requested = false WHERE id = ? AND deleted_at IS NULL", listOf(approve, id))
                    if (n == 0) notFound("This user doesn't exist.")
                    val note = if (approve) App.Note(id, "You're verified", "Your profile now shows the verified badge.", "verification")
                    else App.Note(id, "Verification not approved", "Your verification request wasn't approved this time.", "verification")
                    listOf(note).also { app.storeNotes(c, it) }
                }
                app.pushNotes(notes)
                call.respond(HttpStatusCode.NoContent)
            }

            put("/fees") {
                call.admin()
                val fees = call.receive<FeeConfig>()
                listOf(fees.listingFeeCents, fees.bumpFeeCents, fees.featureFeeCents).forEach {
                    if (it < 0 || it > 100_000_000) badRequest("Fees must be between 0 and 1,000,000.")
                }
                if ((fees.listingFeeCents > 0 || fees.bumpFeeCents > 0 || fees.featureFeeCents > 0) && !app.stripe.enabled) {
                    badRequest("Set up Stripe on the server before charging fees.")
                }
                call.respond(app.db.tx { c -> app.saveFees(c, fees); app.fees(c) })
            }

            get("/reports") {
                call.admin()
                call.respond(app.db.read { c ->
                    c.list(
                        """SELECT r.*, p.name AS product_name, u.display_name AS reporter_name FROM reports r
                           JOIN products p ON p.id = r.product_id JOIN users u ON u.id = r.reporter_id
                           WHERE r.status = 'open' ORDER BY r.created_at LIMIT 200"""
                    ) {
                        Report(it.str("id"), it.str("product_id"), it.str("product_name"), it.str("reporter_id"), it.str("reporter_name"), it.str("reason"), it.str("status"), it.getLong("created_at"))
                    }
                })
            }

            post("/reports/{id}/resolve") {
                call.admin()
                val id = call.pathId()
                val removeListing = call.receive<RespondRequest>().accept
                val notes = app.db.tx { c ->
                    val productId = c.one("SELECT product_id FROM reports WHERE id = ?", listOf(id)) { it.str("product_id") } ?: notFound("This report doesn't exist.")
                    val t = now()
                    if (removeListing) {
                        c.exec("UPDATE products SET status = 'removed', updated_at = ? WHERE id = ?", listOf(t, productId))
                        c.exec("UPDATE reports SET status = 'resolved', resolved_at = ? WHERE product_id = ? AND status = 'open'", listOf(t, productId))
                        val p = c.one("SELECT seller_id, name FROM products WHERE id = ?", listOf(productId)) { it.str("seller_id") to it.str("name") }!!
                        listOf(App.Note(p.first, "Listing removed", "${p.second} was removed because it broke the listing rules.", "moderation", mapOf("productId" to productId)))
                    } else {
                        c.exec("UPDATE reports SET status = 'dismissed', resolved_at = ? WHERE id = ?", listOf(t, id))
                        emptyList()
                    }.also { app.storeNotes(c, it) }
                }
                app.pushNotes(notes)
                call.respond(HttpStatusCode.NoContent)
            }
        }
    }
}

/** Housekeeping that runs every few minutes: ends auctions, expires old listings, tidies up. */
class Jobs(private val app: App) {
    private val log = LoggerFactory.getLogger("yahdsell.jobs")
    private var job: Job? = null

    fun start() {
        job = app.background.launch {
            delay(10_000)
            while (isActive) {
                try {
                    runOnce()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.error("Background job failed", e)
                }
                delay(5 * 60_000L)
            }
        }
    }

    fun stop() {
        job?.cancel()
    }

    suspend fun runOnce() {
        val t = now()
        val notes = app.db.tx { c ->
            val notes = ArrayList<App.Note>()
            // Ended auctions.
            val ended = c.list(
                "SELECT id, seller_id, name, currency, auction_leader_id, auction_current_cents FROM products WHERE is_auction AND status = 'active' AND auction_closed = false AND auction_ends_at <= ? FOR UPDATE",
                listOf(t)
            ) { listOf(it.str("id"), it.str("seller_id"), it.str("name"), it.str("currency"), it.strOrNull("auction_leader_id"), it.longOrNull("auction_current_cents")?.toString()) }
            for ((id, seller, name, currency, winner, amountText) in ended.map { Six(it) }) {
                val data = mapOf("productId" to id)
                if (winner != null && amountText != null) {
                    val amount = Products.money(amountText.toLong(), currency)
                    c.exec("UPDATE products SET status = 'sold', auction_closed = true, updated_at = ? WHERE id = ?", listOf(t, id))
                    val chatId = Chats.ensure(c, seller, winner, id)
                    Chats.post(c, chatId, seller, SendMessageRequest(MessageType.SYSTEM, "Auction won at $amount for $name. Arrange where to meet here."))
                    notes += App.Note(winner, "You won the auction", "You won $name for $amount.", "auction", data + ("chatId" to chatId))
                    notes += App.Note(seller, "Your auction ended", "$name sold for $amount.", "auction", data + ("chatId" to chatId))
                } else {
                    c.exec("UPDATE products SET status = 'expired', auction_closed = true, updated_at = ? WHERE id = ?", listOf(t, id))
                    notes += App.Note(seller, "Your auction ended", "$name ended with no bids. You can relist it.", "auction", data)
                }
            }
            // Expired fixed-price listings.
            val expired = c.list(
                "UPDATE products SET status = 'expired', updated_at = ? WHERE status = 'active' AND is_auction = false AND expires_at IS NOT NULL AND expires_at <= ? RETURNING id, seller_id, name",
                listOf(t, t)
            ) { Triple(it.str("id"), it.str("seller_id"), it.str("name")) }
            expired.forEach { (id, seller, name) ->
                notes += App.Note(seller, "Listing expired", "$name has expired. Relist it to show it again.", "expired", mapOf("productId" to id))
            }
            c.exec("UPDATE offers SET status = 'rejected', responded_at = ? WHERE status = 'pending' AND product_id IN (SELECT id FROM products WHERE status = 'expired')", listOf(t))
            c.exec("UPDATE products SET is_featured = false WHERE is_featured AND featured_until IS NOT NULL AND featured_until <= ?", listOf(t))
            c.exec("DELETE FROM password_resets WHERE expires_at < ?", listOf(t - Products.DAY))
            c.exec("DELETE FROM notifications WHERE created_at < ?", listOf(t - 90 * Products.DAY))
            c.exec("DELETE FROM payments WHERE status = 'pending' AND created_at < ?", listOf(t - 2 * Products.DAY))
            app.storeNotes(c, notes)
            notes
        }
        app.pushNotes(notes)
        if (notes.isNotEmpty()) log.info("Background job sent {} notifications", notes.size)
    }

    private data class Six(val a: String, val b: String, val c: String, val d: String, val e: String?, val f: String?) {
        constructor(l: List<String?>) : this(l[0]!!, l[1]!!, l[2]!!, l[3]!!, l[4], l[5])
    }
}
