package com.gari.yahdsell2.server

import com.gari.yahdsell2.shared.model.*
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.slf4j.LoggerFactory
import java.sql.Connection

private val log = LoggerFactory.getLogger("yahdsell.payments")

object Payments {
    private const val FEATURE_DAYS = 7

    fun fee(fees: FeeConfig, purpose: String) = when (purpose) {
        PaymentPurpose.LISTING -> fees.listingFeeCents
        PaymentPurpose.BUMP -> fees.bumpFeeCents
        PaymentPurpose.FEATURE -> fees.featureFeeCents
        else -> badRequest("Unknown payment type.")
    }

    /** Applies what was paid for. Safe to call twice: the second call does nothing. */
    fun applyEffect(c: Connection, app: App, productId: String, purpose: String): List<App.Note> {
        val t = now()
        return when (purpose) {
            PaymentPurpose.LISTING -> {
                val pending = c.count("SELECT count(*) FROM products WHERE id = ? AND status = 'pending_payment'", listOf(productId))
                if (pending > 0) Products.activate(c, app, productId) else emptyList()
            }
            PaymentPurpose.BUMP -> {
                c.exec("UPDATE products SET bumped_at = ?, updated_at = ? WHERE id = ? AND status = 'active'", listOf(t, t, productId)); emptyList()
            }
            PaymentPurpose.FEATURE -> {
                c.exec(
                    "UPDATE products SET is_featured = true, featured_until = greatest(coalesce(featured_until, 0), ?) + ?, updated_at = ? WHERE id = ? AND status = 'active'",
                    listOf(t, FEATURE_DAYS * Products.DAY, t, productId)
                ); emptyList()
            }
            else -> emptyList()
        }
    }

    /** Marks a payment paid and applies it, once. */
    fun markPaid(c: Connection, app: App, paymentId: String): List<App.Note> {
        val row = c.one("SELECT product_id, purpose, user_id FROM payments WHERE id = ? AND status <> 'paid' FOR UPDATE", listOf(paymentId)) {
            Triple(it.str("product_id"), it.str("purpose"), it.str("user_id"))
        } ?: return emptyList()
        c.exec("UPDATE payments SET status = 'paid', paid_at = ? WHERE id = ?", listOf(now(), paymentId))
        val notes = applyEffect(c, app, row.first, row.second)
        val name = c.one("SELECT name FROM products WHERE id = ?", listOf(row.first)) { it.str("name") } ?: "your listing"
        val what = when (row.second) { PaymentPurpose.LISTING -> "is now live"; PaymentPurpose.BUMP -> "was moved to the top"; else -> "is now featured" }
        return notes + App.Note(row.third, "Payment received", "Thanks! $name $what.", "payment", mapOf("productId" to row.first))
    }

    fun status(c: Connection, paymentId: String): Pair<PaymentStatus, String?>? =
        c.one("SELECT * FROM payments WHERE id = ?", listOf(paymentId)) {
            PaymentStatus(it.str("id"), it.str("product_id"), it.str("purpose"), it.getLong("amount_cents"), it.str("status")) to it.strOrNull("stripe_session_id")
        }

    /** Asks Stripe directly, so the app gets an answer even without a webhook. */
    suspend fun refresh(app: App, paymentId: String): PaymentStatus? {
        val (status, session) = app.db.read { status(it, paymentId) } ?: return null
        if (status.status == "pending" && session != null && app.stripe.isSessionPaid(session)) {
            val notes = app.db.tx { c -> markPaid(c, app, paymentId).also { app.storeNotes(c, it) } }
            app.pushNotes(notes)
            return app.db.read { status(it, paymentId) }?.first
        }
        return status
    }
}

fun Route.paymentRoutes(app: App) {
    authenticate("jwt") {
        post("/payments/checkout") {
            val user = call.user()
            val req = call.receive<CheckoutRequest>()
            val (product, amount) = app.db.read { c ->
                val p = Products.requireOwner(c, req.productId, user)
                val amount = Payments.fee(app.fees(c), req.purpose)
                if (req.purpose == PaymentPurpose.LISTING && p.status != ProductStatus.PENDING_PAYMENT) badRequest("This listing is already live.")
                if (req.purpose != PaymentPurpose.LISTING && p.status != ProductStatus.ACTIVE) badRequest("Only live listings can be promoted.")
                p to amount
            }
            if (amount == 0L) {
                val notes = app.db.tx { c -> Payments.applyEffect(c, app, product.id, req.purpose).also { app.storeNotes(c, it) } }
                app.pushNotes(notes)
                call.respond(CheckoutResponse(free = true))
                return@post
            }
            if (!app.stripe.enabled) throw ApiError(HttpStatusCode.ServiceUnavailable, "Payments aren't set up on this server yet.")
            val paymentId = newId()
            app.db.tx { c ->
                c.exec(
                    "INSERT INTO payments (id, user_id, product_id, purpose, amount_cents, currency, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                    listOf(paymentId, user.id, product.id, req.purpose, amount, app.config.currency, now())
                )
            }
            val label = when (req.purpose) { PaymentPurpose.LISTING -> "Listing"; PaymentPurpose.BUMP -> "Bump to top"; else -> "Featured for 7 days" }
            val base = app.config.publicBaseUrl
            val session = app.stripe.createCheckoutSession(
                amountCents = amount, currency = app.config.currency, productName = "$label: ${product.name}", paymentId = paymentId,
                successUrl = "$base/payments/return?payment_id=$paymentId&result=success",
                cancelUrl = "$base/payments/return?payment_id=$paymentId&result=cancel"
            )
            app.db.tx { c -> c.exec("UPDATE payments SET stripe_session_id = ? WHERE id = ?", listOf(session.id, paymentId)) }
            call.respond(CheckoutResponse(free = false, paymentId = paymentId, checkoutUrl = session.url, amountCents = amount))
        }

        get("/payments/{id}") {
            val user = call.user()
            val id = call.pathId()
            val owner = app.db.read { c -> c.one("SELECT user_id FROM payments WHERE id = ?", listOf(id)) { it.str("user_id") } }
            if (owner != user.id) notFound("This payment doesn't exist.")
            call.respond(Payments.refresh(app, id) ?: notFound())
        }
    }

    // Stripe sends the buyer here after paying; the page hands them back to the app.
    get("/payments/return") {
        val id = call.request.queryParameters["payment_id"].orEmpty().filter { it.isLetterOrDigit() || it == '-' }
        val cancelled = call.request.queryParameters["result"] == "cancel"
        val paid = !cancelled && id.isNotEmpty() && runCatching { Payments.refresh(app, id)?.status == "paid" }.getOrDefault(false)
        val title = when { cancelled -> "Payment cancelled"; paid -> "Payment received"; else -> "Payment processing" }
        val body = when { cancelled -> "Nothing was charged."; paid -> "Thank you. Your listing has been updated."; else -> "This can take a moment. The app will update shortly." }
        call.respondText(
            """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><title>$title</title>
               <style>body{font-family:sans-serif;text-align:center;padding:48px 24px;color:#123}a{display:inline-block;margin-top:24px;padding:14px 28px;background:#008080;color:#fff;border-radius:24px;text-decoration:none}</style>
               </head><body><h2>$title</h2><p>$body</p><a href="yahdsell://payment?payment_id=$id">Back to YahdSell</a></body></html>""".trimIndent(),
            ContentType.Text.Html
        )
    }

    post("/stripe/webhook") {
        val payload = call.receiveText()
        val event = app.stripe.verifyWebhook(payload, call.request.headers["Stripe-Signature"])
        if (event == null) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("Bad signature."))
            return@post
        }
        val type = event["type"]?.jsonPrimitive?.content
        if (type == "checkout.session.completed" || type == "checkout.session.async_payment_succeeded") {
            val obj = event["data"]?.jsonObject?.get("object")?.jsonObject
            val paid = obj?.get("payment_status")?.jsonPrimitive?.content == "paid"
            val paymentId = obj?.get("metadata")?.jsonObject?.get("payment_id")?.jsonPrimitive?.content
            if (paid && paymentId != null) {
                val notes = app.db.tx { c -> Payments.markPaid(c, app, paymentId).also { app.storeNotes(c, it) } }
                app.pushNotes(notes)
                log.info("Payment {} confirmed by webhook", paymentId)
            }
        }
        call.respond(HttpStatusCode.OK, mapOf("received" to "true"))
    }
}
