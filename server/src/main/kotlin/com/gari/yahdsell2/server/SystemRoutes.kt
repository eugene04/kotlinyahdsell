package com.gari.yahdsell2.server

import com.gari.yahdsell2.shared.model.*
import com.gari.yahdsell2.shared.search.SearchParser
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.request.receiveMultipart
import io.ktor.server.response.respond
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray

fun ApplicationCall.pathId(name: String = "id"): String = parameters[name]?.takeIf { it.isNotBlank() } ?: notFound()

fun Route.systemRoutes(app: App) {
    get("/") { call.respondText("YahdSell server is running.") }

    get("/health") {
        app.db.read { it.count("SELECT 1") }
        call.respond(mapOf("status" to "ok"))
    }

    get("/config") {
        val fees = app.db.read { app.fees(it) }
        call.respond(
            AppConfig(
                fees = fees,
                currency = app.config.currency,
                paymentsEnabled = app.stripe.enabled,
                pushEnabled = app.push.enabled,
                passwordResetEnabled = app.mailer.enabled,
                listingDays = app.config.listingDays,
                maxImageBytes = MAX_IMAGE_BYTES,
                maxVideoBytes = MAX_VIDEO_BYTES
            )
        )
    }

    val local = app.storage as? LocalStorage
    if (local != null) {
        get("/media/{path...}") {
            val path = call.parameters.getAll("path")?.joinToString("/") ?: notFound()
            val file = local.file(path) ?: notFound()
            call.respondFile(file)
        }
    }

    authenticate("jwt") {
        post("/uploads") {
            val user = call.user()
            var kind: String? = null
            var bytes: ByteArray? = null
            call.receiveMultipart(formFieldLimit = MAX_VIDEO_BYTES + 1024 * 1024).forEachPart { part ->
                when (part) {
                    is PartData.FormItem -> if (part.name == "kind") kind = part.value
                    is PartData.FileItem -> if (part.name == "file") bytes = part.provider().readRemaining().readByteArray()
                    else -> {}
                }
                part.dispose()
            }
            val data = bytes ?: badRequest("No file was sent.")
            val k = kind ?: "image"
            if (k !in setOf("image", "video", "avatar", "chat")) badRequest("Unknown upload type.")
            val type = Media.detect(data) ?: badRequest("Only photos (JPEG, PNG, WEBP, HEIC) and videos (MP4, 3GP, WEBM) can be uploaded.")
            if (type.isVideo && k == "avatar") badRequest("Profile pictures must be photos.")
            if (!type.isVideo && data.size > MAX_IMAGE_BYTES) badRequest("Photos can be up to 5 MB.")
            if (type.isVideo && data.size > MAX_VIDEO_BYTES) badRequest("Videos can be up to 25 MB.")
            val url = app.storage.put("${k}s/${user.id}/${newId()}.${type.ext}", data, type.mime)
            call.respond(UploadResponse(url))
        }
    }

    authenticate("jwt", optional = true) {
        post("/assistant") {
            val req = call.receive<AssistantRequest>()
            val viewer = call.userOrNull()
            call.respond(Assistant.answer(app, req.message.take(500), viewer?.id))
        }
    }
}

const val MAX_IMAGE_BYTES = 5L * 1024 * 1024
const val MAX_VIDEO_BYTES = 25L * 1024 * 1024

/** Works out a file's real type from its first bytes, so a renamed file can't slip through. */
object Media {
    data class Type(val mime: String, val ext: String, val isVideo: Boolean)

    fun detect(b: ByteArray): Type? {
        fun at(offset: Int, vararg bytes: Int) = b.size >= offset + bytes.size && bytes.indices.all { (b[offset + it].toInt() and 0xFF) == bytes[it] }
        fun ascii(offset: Int, s: String) = at(offset, *s.map { it.code }.toIntArray())
        return when {
            at(0, 0xFF, 0xD8, 0xFF) -> Type("image/jpeg", "jpg", false)
            at(0, 0x89, 0x50, 0x4E, 0x47) -> Type("image/png", "png", false)
            ascii(0, "RIFF") && ascii(8, "WEBP") -> Type("image/webp", "webp", false)
            at(0, 0x1A, 0x45, 0xDF, 0xA3) -> Type("video/webm", "webm", true)
            ascii(4, "ftyp") -> {
                val brand = String(b.copyOfRange(8, minOf(12, b.size)), Charsets.US_ASCII)
                when {
                    brand.startsWith("hei") || brand.startsWith("hev") || brand == "mif1" || brand == "msf1" -> Type("image/heic", "heic", false)
                    brand.startsWith("3g") -> Type("video/3gpp", "3gp", true)
                    else -> Type("video/mp4", "mp4", true)
                }
            }
            else -> null
        }
    }
}

/** A free, rule-based helper. It answers common questions and turns everything else into a search. */
object Assistant {
    private data class Intent(val words: List<String>, val reply: (App, FeeConfig) -> String)

    private val intents = listOf(
        Intent(listOf("hello", "hi", "hey", "good morning", "good afternoon")) { _, _ ->
            "Hi! I can help you find things to buy or answer questions about selling, offers, swaps and auctions. Try \"phones under 200\"."
        },
        Intent(listOf("how do i sell", "how to sell", "post an item", "list an item", "create a listing", "start selling")) { _, _ ->
            "Tap the + button, add a few clear photos, a title, price, category and condition, then pick where the item is. Your listing goes live straight away."
        },
        Intent(listOf("fee", "fees", "cost to list", "is it free", "how much to list", "charge")) { _, f ->
            if (f.listingFeeCents == 0L && f.bumpFeeCents == 0L && f.featureFeeCents == 0L) "Listing, bumping and featuring are all free right now."
            else "Listing costs ${money(f.listingFeeCents)}, bumping ${money(f.bumpFeeCents)} and featuring ${money(f.featureFeeCents)}."
        },
        Intent(listOf("safe", "safety", "scam", "fraud", "trust")) { _, _ ->
            "Meet in a busy public place, check the item before paying, never send money in advance to someone you haven't met, and report listings that look wrong."
        },
        Intent(listOf("swap", "trade", "exchange")) { _, _ ->
            "Open an item you like and tap Propose swap. Pick one of your own listings and add cash if you like. The other person can accept or decline."
        },
        Intent(listOf("offer", "negotiate", "bargain", "lower price")) { _, _ ->
            "Open the item and tap Make offer. The seller gets a notification and can accept or decline. You'll see the answer under Offers."
        },
        Intent(listOf("auction", "bid", "bidding")) { _, _ ->
            "When selling, switch on Auction and choose how many days it runs. Buyers bid from the item page, and the highest bid wins when time runs out."
        },
        Intent(listOf("chat", "message the seller", "contact seller", "contact the seller")) { _, _ ->
            "Open the item and tap Message seller. You can send text, photos and your location."
        },
        Intent(listOf("verified", "verification", "verify my account", "badge")) { _, _ ->
            "Open your profile and tap Request verification. An admin will review it, and verified sellers get a badge."
        },
        Intent(listOf("delete my account", "close my account", "remove my account")) { _, _ ->
            "Go to Settings and tap Delete account. Your listings are removed and your details are erased."
        }
    )

    private fun money(cents: Long) = "$" + "%.2f".format(cents / 100.0)

    suspend fun answer(app: App, message: String, viewerId: String?): AssistantReply {
        val text = message.lowercase().trim()
        if (text.isEmpty()) return AssistantReply("Ask me anything, or tell me what you're looking for.")
        val padded = " " + text.replace(Regex("[^a-z0-9 ]"), " ") + " "
        val intent = intents.firstOrNull { i -> i.words.any { w -> padded.contains(" $w ") } }
        if (intent != null) {
            val fees = app.db.read { app.fees(it) }
            return AssistantReply(intent.reply(app, fees))
        }
        val criteria = SearchParser.parse(message)
        val page = app.db.read { Products.search(it, ProductQuery(criteria = criteria, pageSize = 5), viewerId) }
        val reply = if (page.items.isEmpty()) "I couldn't find anything matching that right now. Try other words, or save the search to hear when something comes in."
        else "Here ${if (page.total == 1) "is 1 item" else "are some of ${page.total} items"} that match."
        return AssistantReply(reply, criteria, page.items)
    }
}
