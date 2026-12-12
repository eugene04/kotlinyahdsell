package com.gari.yahdsell2.server

import com.gari.yahdsell2.shared.model.*
import io.ktor.http.HttpStatusCode
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put

fun Route.tradeRoutes(app: App) {
    authenticate("jwt") {
        // ---------- Auctions ----------
        post("/products/{id}/bids") {
            val user = call.user()
            val id = call.pathId()
            val amount = call.receive<BidRequest>().amountCents
            val (product, notes) = app.db.tx { c ->
                // Lock the row so two bids at the same moment can't both win.
                c.one("SELECT id FROM products WHERE id = ? FOR UPDATE", listOf(id)) { it.str("id") } ?: notFound("This listing doesn't exist.")
                val p = c.productById(id, user.id)!!
                val a = p.auction
                if (!p.isAuction || a == null) badRequest("This item isn't an auction.")
                if (p.status != ProductStatus.ACTIVE || a.hasEnded()) badRequest("This auction has ended.")
                if (p.sellerId == user.id) badRequest("You can't bid on your own item.")
                if (a.leadingBidderId == user.id) badRequest("You already have the highest bid.")
                if (amount < a.minimumNextBidCents) badRequest("Your bid must be at least ${Products.money(a.minimumNextBidCents, p.currency)}.")
                if (amount > 10_000_000_000L) badRequest("That bid is too high.")
                val t = now()
                c.exec("INSERT INTO bids (id, product_id, bidder_id, amount_cents, created_at) VALUES (?, ?, ?, ?, ?)", listOf(newId(), id, user.id, amount, t))
                // A bid in the last 2 minutes adds 2 minutes, so nobody wins by sniping.
                val newEnd = if (a.endsAt - t < 120_000) t + 120_000 else a.endsAt
                c.exec(
                    "UPDATE products SET auction_current_cents = ?, auction_leader_id = ?, auction_ends_at = ?, expires_at = ?, updated_at = ? WHERE id = ?",
                    listOf(amount, user.id, newEnd, newEnd, t, id)
                )
                val data = mapOf("productId" to id)
                val notes = buildList {
                    add(App.Note(p.sellerId, "New bid", "${user.displayName} bid ${Products.money(amount, p.currency)} on ${p.name}.", "bid", data))
                    a.leadingBidderId?.let { add(App.Note(it, "You've been outbid", "Someone bid ${Products.money(amount, p.currency)} on ${p.name}.", "outbid", data)) }
                }
                app.storeNotes(c, notes)
                c.productById(id, user.id)!! to notes
            }
            app.pushNotes(notes)
            call.respond(product)
        }

        // ---------- Offers ----------
        post("/products/{id}/offers") {
            val user = call.user()
            val id = call.pathId()
            val req = call.receive<OfferRequest>()
            val message = Validate.text(req.message, "Message", 500)
            if (req.amountCents <= 0) badRequest("Please enter an offer above zero.")
            val (offer, notes) = app.db.tx { c ->
                val p = c.productById(id, user.id) ?: notFound("This listing doesn't exist.")
                if (p.sellerId == user.id) badRequest("You can't make an offer on your own item.")
                if (p.status != ProductStatus.ACTIVE) badRequest("This item is no longer available.")
                if (p.isAuction) badRequest("This item is an auction. Place a bid instead.")
                val existing = c.one("SELECT id FROM offers WHERE product_id = ? AND buyer_id = ? AND status = 'pending'", listOf(id, user.id)) { it.str("id") }
                val offerId = existing ?: newId()
                if (existing != null) {
                    c.exec("UPDATE offers SET amount_cents = ?, message = ?, created_at = ? WHERE id = ?", listOf(req.amountCents, message, now(), offerId))
                } else {
                    c.exec(
                        "INSERT INTO offers (id, product_id, buyer_id, amount_cents, message, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                        listOf(offerId, id, user.id, req.amountCents, message, now())
                    )
                }
                val notes = listOf(App.Note(p.sellerId, "New offer", "${user.displayName} offered ${Products.money(req.amountCents, p.currency)} for ${p.name}.", "offer", mapOf("productId" to id, "offerId" to offerId)))
                app.storeNotes(c, notes)
                c.one("$OFFER_SELECT WHERE o.id = ?", listOf(offerId)) { it.toOffer() }!! to notes
            }
            app.pushNotes(notes)
            call.respond(offer)
        }

        get("/products/{id}/offers") {
            val user = call.user()
            val id = call.pathId()
            val offers = app.db.read { c ->
                val sellerId = c.one("SELECT seller_id FROM products WHERE id = ?", listOf(id)) { it.str("seller_id") } ?: notFound()
                if (sellerId == user.id) c.list("$OFFER_SELECT WHERE o.product_id = ? ORDER BY o.created_at DESC", listOf(id)) { it.toOffer() }
                else c.list("$OFFER_SELECT WHERE o.product_id = ? AND o.buyer_id = ? ORDER BY o.created_at DESC", listOf(id, user.id)) { it.toOffer() }
            }
            call.respond(offers)
        }

        get("/offers") {
            val user = call.user()
            val asSeller = call.request.queryParameters["role"] == "seller"
            val offers = app.db.read { c ->
                if (asSeller) c.list("$OFFER_SELECT WHERE p.seller_id = ? ORDER BY o.created_at DESC LIMIT 200", listOf(user.id)) { it.toOffer() }
                else c.list("$OFFER_SELECT WHERE o.buyer_id = ? ORDER BY o.created_at DESC LIMIT 200", listOf(user.id)) { it.toOffer() }
            }
            call.respond(offers)
        }

        post("/offers/{id}/respond") {
            val user = call.user()
            val id = call.pathId()
            val accept = call.receive<RespondRequest>().accept
            val (offer, notes) = app.db.tx { c ->
                val o = c.one("$OFFER_SELECT WHERE o.id = ?", listOf(id)) { it.toOffer() } ?: notFound("This offer doesn't exist.")
                if (o.sellerId != user.id) forbidden("Only the seller can answer this offer.")
                if (o.status != OfferStatus.PENDING) badRequest("This offer has already been answered.")
                val status = if (accept) OfferStatus.ACCEPTED else OfferStatus.REJECTED
                c.exec("UPDATE offers SET status = ?, responded_at = ? WHERE id = ?", listOf(status, now(), id))
                val currency = c.one("SELECT currency FROM products WHERE id = ?", listOf(o.productId)) { it.str("currency") } ?: "USD"
                val amount = Products.money(o.amountCents, currency)
                val data = mapOf("productId" to o.productId, "offerId" to id)
                val notes = if (accept) {
                    val chatId = Chats.ensure(c, user.id, o.buyerId, o.productId)
                    Chats.post(c, chatId, user.id, SendMessageRequest(MessageType.SYSTEM, "Offer of $amount for ${o.productName} accepted. Arrange where to meet here."))
                    listOf(App.Note(o.buyerId, "Offer accepted", "Your offer of $amount for ${o.productName} was accepted.", "offer", data + ("chatId" to chatId)))
                } else {
                    listOf(App.Note(o.buyerId, "Offer declined", "Your offer of $amount for ${o.productName} was declined.", "offer", data))
                }
                app.storeNotes(c, notes)
                c.one("$OFFER_SELECT WHERE o.id = ?", listOf(id)) { it.toOffer() }!! to notes
            }
            app.pushNotes(notes)
            call.respond(offer)
        }

        post("/offers/{id}/withdraw") {
            val user = call.user()
            val id = call.pathId()
            app.db.tx { c ->
                val n = c.exec("UPDATE offers SET status = 'withdrawn', responded_at = ? WHERE id = ? AND buyer_id = ? AND status = 'pending'", listOf(now(), id, user.id))
                if (n == 0) badRequest("This offer can't be withdrawn.")
            }
            call.respond(HttpStatusCode.NoContent)
        }

        // ---------- Wishlist ----------
        get("/me/wishlist") {
            val user = call.user()
            val items = app.db.read { c ->
                c.list(
                    "${productSelect()} FROM wishlist wl JOIN products p ON p.id = wl.product_id JOIN users u ON u.id = p.seller_id " +
                        "WHERE wl.user_id = ? AND p.status <> 'removed' ORDER BY wl.created_at DESC LIMIT 200",
                    listOf(user.id, user.id)
                ) { it.toProduct() }
            }
            call.respond(items)
        }

        put("/me/wishlist/{id}") {
            val user = call.user()
            val id = call.pathId()
            app.db.tx { c ->
                if (c.count("SELECT count(*) FROM products WHERE id = ? AND status <> 'removed'", listOf(id)) == 0) notFound("This listing doesn't exist.")
                c.exec("INSERT INTO wishlist (user_id, product_id, created_at) VALUES (?, ?, ?) ON CONFLICT DO NOTHING", listOf(user.id, id, now()))
            }
            call.respond(HttpStatusCode.NoContent)
        }

        delete("/me/wishlist/{id}") {
            val user = call.user()
            val id = call.pathId()
            app.db.tx { c -> c.exec("DELETE FROM wishlist WHERE user_id = ? AND product_id = ?", listOf(user.id, id)) }
            call.respond(HttpStatusCode.NoContent)
        }

        // ---------- Saved searches ----------
        get("/me/saved-searches") {
            val user = call.user()
            call.respond(app.db.read { c -> c.list("SELECT * FROM saved_searches WHERE user_id = ? ORDER BY created_at DESC", listOf(user.id)) { it.toSavedSearch() } })
        }

        post("/me/saved-searches") {
            val user = call.user()
            val s = call.receive<SearchCriteria>()
            if (s.isEmpty) badRequest("Add some words or a filter before saving the search.")
            val q = s.query?.trim()?.takeIf { it.isNotEmpty() }?.let { Validate.text(it, "Search", 200) }
            val saved = app.db.tx { c ->
                if (c.count("SELECT count(*) FROM saved_searches WHERE user_id = ?", listOf(user.id)) >= 20) badRequest("You can save up to 20 searches. Delete one first.")
                val id = newId()
                c.exec(
                    "INSERT INTO saved_searches (id, user_id, query, category, condition, min_price_cents, max_price_cents, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    listOf(
                        id, user.id, q,
                        s.category?.takeIf { it != Catalog.ALL_CATEGORIES && it.isNotBlank() },
                        s.condition?.takeIf { it != Catalog.ANY_CONDITION && it.isNotBlank() },
                        s.minPriceCents, s.maxPriceCents, now()
                    )
                )
                c.one("SELECT * FROM saved_searches WHERE id = ?", listOf(id)) { it.toSavedSearch() }!!
            }
            call.respond(saved)
        }

        delete("/me/saved-searches/{id}") {
            val user = call.user()
            val id = call.pathId()
            app.db.tx { c -> c.exec("DELETE FROM saved_searches WHERE id = ? AND user_id = ?", listOf(id, user.id)) }
            call.respond(HttpStatusCode.NoContent)
        }

        // ---------- Swaps ----------
        get("/swaps") {
            val user = call.user()
            call.respond(app.db.read { c ->
                c.list("$SWAP_SELECT WHERE s.proposer_id = ? OR s.target_id = ? ORDER BY s.created_at DESC LIMIT 200", listOf(user.id, user.id)) { it.toSwap() }
            })
        }

        post("/swaps") {
            val user = call.user()
            val req = call.receive<ProposeSwapRequest>()
            if (req.cashTopUpCents != null && req.cashTopUpCents !in 0..10_000_000_000L) badRequest("Please enter a valid cash amount.")
            val (swap, notes) = app.db.tx { c ->
                val target = c.productById(req.targetProductId, user.id) ?: notFound("That listing doesn't exist.")
                val offered = c.productById(req.offeredProductId, user.id) ?: notFound("Your listing doesn't exist.")
                if (offered.sellerId != user.id) forbidden("You can only offer your own items.")
                if (target.sellerId == user.id) badRequest("You can't swap with yourself.")
                if (!target.isActive || !offered.isActive) badRequest("Both items need to be open listings.")
                if (target.isAuction) badRequest("Auction items can't be swapped.")
                val dup = c.count(
                    "SELECT count(*) FROM swaps WHERE proposer_product_id = ? AND target_product_id = ? AND status = 'pending'",
                    listOf(offered.id, target.id)
                )
                if (dup > 0) badRequest("You've already proposed this swap.")
                val id = newId()
                c.exec(
                    "INSERT INTO swaps (id, proposer_id, proposer_product_id, target_id, target_product_id, cash_top_up_cents, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                    listOf(id, user.id, offered.id, target.sellerId, target.id, req.cashTopUpCents?.takeIf { it > 0 }, now())
                )
                val extra = req.cashTopUpCents?.takeIf { it > 0 }?.let { " plus ${Products.money(it, target.currency)}" } ?: ""
                val notes = listOf(App.Note(target.sellerId, "Swap proposal", "${user.displayName} offered ${offered.name}$extra for your ${target.name}.", "swap", mapOf("swapId" to id, "productId" to target.id)))
                app.storeNotes(c, notes)
                c.one("$SWAP_SELECT WHERE s.id = ?", listOf(id)) { it.toSwap() }!! to notes
            }
            app.pushNotes(notes)
            call.respond(swap)
        }

        post("/swaps/{id}/respond") {
            val user = call.user()
            val id = call.pathId()
            val accept = call.receive<RespondRequest>().accept
            val (swap, notes) = app.db.tx { c ->
                val s = c.one("$SWAP_SELECT WHERE s.id = ?", listOf(id)) { it.toSwap() } ?: notFound("This swap doesn't exist.")
                if (s.targetId != user.id) forbidden("Only the owner of the requested item can answer.")
                if (s.status != OfferStatus.PENDING) badRequest("This swap has already been answered.")
                val t = now()
                val notes = ArrayList<App.Note>()
                if (accept) {
                    val open = c.count("SELECT count(*) FROM products WHERE id IN (?, ?) AND status = 'active'", listOf(s.proposerProductId, s.targetProductId))
                    if (open < 2) badRequest("One of the items is no longer available.")
                    c.exec("UPDATE swaps SET status = 'accepted', responded_at = ? WHERE id = ?", listOf(t, id))
                    c.exec("UPDATE products SET status = 'sold', updated_at = ? WHERE id IN (?, ?)", listOf(t, s.proposerProductId, s.targetProductId))
                    val others = c.list(
                        "SELECT id, proposer_id FROM swaps WHERE status = 'pending' AND id <> ? AND (proposer_product_id IN (?, ?) OR target_product_id IN (?, ?))",
                        listOf(id, s.proposerProductId, s.targetProductId, s.proposerProductId, s.targetProductId)
                    ) { it.str("id") to it.str("proposer_id") }
                    others.forEach { (otherId, proposer) ->
                        c.exec("UPDATE swaps SET status = 'rejected', responded_at = ? WHERE id = ?", listOf(t, otherId))
                        notes += App.Note(proposer, "Swap declined", "An item in your swap proposal is no longer available.", "swap", mapOf("swapId" to otherId))
                    }
                    c.exec("UPDATE offers SET status = 'rejected', responded_at = ? WHERE product_id IN (?, ?) AND status = 'pending'", listOf(t, s.proposerProductId, s.targetProductId))
                    val chatId = Chats.ensure(c, user.id, s.proposerId, s.targetProductId)
                    Chats.post(c, chatId, user.id, SendMessageRequest(MessageType.SYSTEM, "Swap accepted: ${s.proposerProductName} for ${s.targetProductName}. Arrange where to meet here."))
                    notes += App.Note(s.proposerId, "Swap accepted", "${user.displayName} accepted your swap for ${s.targetProductName}.", "swap", mapOf("swapId" to id, "chatId" to chatId))
                } else {
                    c.exec("UPDATE swaps SET status = 'rejected', responded_at = ? WHERE id = ?", listOf(t, id))
                    notes += App.Note(s.proposerId, "Swap declined", "${user.displayName} declined your swap for ${s.targetProductName}.", "swap", mapOf("swapId" to id))
                }
                app.storeNotes(c, notes)
                c.one("$SWAP_SELECT WHERE s.id = ?", listOf(id)) { it.toSwap() }!! to notes
            }
            app.pushNotes(notes)
            call.respond(swap)
        }

        // ---------- Seller analytics ----------
        get("/me/analytics") {
            val user = call.user()
            val rows = app.db.read { c ->
                c.list(
                    """SELECT p.id, p.name, p.image_urls, p.status, p.view_count, p.created_at,
                              (SELECT count(*) FROM offers o WHERE o.product_id = p.id) AS offer_count,
                              (SELECT count(*) FROM wishlist w WHERE w.product_id = p.id) AS wishlist_count,
                              (SELECT count(*) FROM chats ch WHERE ch.product_id = p.id) AS chat_count
                       FROM products p WHERE p.seller_id = ? AND p.status <> 'removed' ORDER BY p.created_at DESC LIMIT 200""",
                    listOf(user.id)
                ) {
                    ListingAnalytics(
                        productId = it.str("id"), name = it.str("name"), imageUrl = it.stringList("image_urls").firstOrNull(),
                        status = it.str("status"), viewCount = it.getInt("view_count"), offerCount = it.getInt("offer_count"),
                        wishlistCount = it.getInt("wishlist_count"), chatCount = it.getInt("chat_count"), createdAt = it.getLong("created_at")
                    )
                }
            }
            call.respond(rows)
        }
    }
}

fun java.sql.ResultSet.toSavedSearch() = SavedSearch(
    id = str("id"),
    criteria = SearchCriteria(strOrNull("query"), strOrNull("category"), strOrNull("condition"), longOrNull("min_price_cents"), longOrNull("max_price_cents")),
    createdAt = getLong("created_at")
)
