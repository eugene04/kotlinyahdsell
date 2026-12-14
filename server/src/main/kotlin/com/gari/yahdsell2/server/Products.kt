package com.gari.yahdsell2.server

import com.gari.yahdsell2.shared.model.*
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import java.sql.Connection
import kotlin.math.cos

/** Lower-case search words with simple plurals trimmed, so "phones" also finds "phone". */
fun searchWords(query: String?): List<String> =
    query?.lowercase()?.split(Regex("[^\\p{L}\\p{N}&']+"))?.filter { it.length >= 2 }?.map { w ->
        when {
            w.length > 4 && (w.endsWith("ches") || w.endsWith("shes") || w.endsWith("xes")) -> w.dropLast(2)
            w.length > 4 && w.endsWith("ies") -> w.dropLast(3)
            w.length > 3 && w.endsWith("s") && !w.endsWith("ss") -> w.dropLast(1)
            else -> w
        }
    }?.distinct() ?: emptyList()

object Products {
    private const val EARTH_KM = 6371.0
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** Great-circle distance in km from (?, ?) to the listing. Takes lat, lat, lng parameters. */
    private const val DISTANCE_SQL =
        "($EARTH_KM * 2 * asin(sqrt(power(sin(radians(p.lat - ?) / 2), 2) + cos(radians(?)) * cos(radians(p.lat)) * power(sin(radians(p.lng - ?) / 2), 2))))"

    private const val FEATURED_NOW_SQL = "(p.is_featured AND (p.featured_until IS NULL OR p.featured_until > ?))"

    /** Adds the WHERE conditions for a query. [skip] leaves one filter out (used for facet counts). */
    private fun filters(sql: Sql, q: ProductQuery, viewerId: String?, viewerIsAdmin: Boolean, skip: String? = null) {
        val c = q.criteria
        val ownOrAdmin = q.sellerId != null && (q.sellerId == viewerId || viewerIsAdmin)
        if (q.includeInactive && ownOrAdmin) sql.add("WHERE p.status <> 'removed'")
        else if (q.sellerId != null) sql.add("WHERE p.status IN ('active', 'sold')")
        else sql.add("WHERE p.status = 'active'")
        q.sellerId?.let { sql.add("AND p.seller_id = ?", it) }
        if (skip != "category") c.category?.takeIf { it.isNotBlank() && it != Catalog.ALL_CATEGORIES }?.let { sql.add("AND p.category = ?", it) }
        if (skip != "condition") c.condition?.takeIf { it.isNotBlank() && it != Catalog.ANY_CONDITION }?.let { sql.add("AND p.condition = ?", it) }
        c.minPriceCents?.let { sql.add("AND coalesce(p.auction_current_cents, p.price_cents) >= ?", it) }
        c.maxPriceCents?.let { sql.add("AND coalesce(p.auction_current_cents, p.price_cents) <= ?", it) }
        searchWords(c.query).take(8).forEach { word ->
            val like = "%" + likeEscape(word) + "%"
            sql.add("""AND (lower(p.name) LIKE ? ESCAPE '\' OR lower(p.description) LIKE ? ESCAPE '\' OR lower(p.category) LIKE ? ESCAPE '\')""", like, like, like)
        }
        q.bounds?.takeIf { it.size == 4 }?.let { (south, west, north, east) ->
            sql.add("AND p.lat BETWEEN ? AND ?", minOf(south, north), maxOf(south, north))
            if (west <= east) sql.add("AND p.lng BETWEEN ? AND ?", west, east)
            else sql.add("AND (p.lng >= ? OR p.lng <= ?)", west, east)
        }
        val near = q.near
        val radius = q.radiusKm
        if (near != null && radius != null && radius > 0) {
            // Cheap box first so the index helps, then the exact distance.
            val dLat = radius / 111.0
            val dLng = radius / (111.0 * maxOf(0.01, cos(Math.toRadians(near.lat))))
            sql.add("AND p.lat BETWEEN ? AND ? AND p.lng BETWEEN ? AND ?", near.lat - dLat, near.lat + dLat, near.lng - dLng, near.lng + dLng)
            sql.add("AND $DISTANCE_SQL <= ?", near.lat, near.lat, near.lng, radius)
        }
    }

    fun search(c: Connection, q: ProductQuery, viewerId: String?, viewerIsAdmin: Boolean = false): ProductPage {
        val pageSize = q.pageSize.coerceIn(1, 50)
        val page = q.page.coerceAtLeast(1)
        val near = q.near
        val sql = Sql().add(productSelect(), viewerId ?: "")
        if (near != null) sql.add(", $DISTANCE_SQL AS distance_km", near.lat, near.lat, near.lng)
        sql.add(", count(*) OVER () AS total_count FROM products p JOIN users u ON u.id = p.seller_id")
        filters(sql, q, viewerId, viewerIsAdmin)
        when {
            q.sort == SortOption.PRICE_ASC -> sql.add("ORDER BY coalesce(p.auction_current_cents, p.price_cents) ASC, p.bumped_at DESC")
            q.sort == SortOption.PRICE_DESC -> sql.add("ORDER BY coalesce(p.auction_current_cents, p.price_cents) DESC, p.bumped_at DESC")
            q.sort == SortOption.DISTANCE && near != null -> sql.add("ORDER BY distance_km ASC NULLS LAST, p.bumped_at DESC")
            else -> sql.add("ORDER BY $FEATURED_NOW_SQL DESC, p.bumped_at DESC", now())
        }
        sql.add("LIMIT ? OFFSET ?", pageSize, (page - 1) * pageSize)
        var total = 0
        val items = c.list(sql.toString(), sql.params) { rs -> total = rs.getInt("total_count"); rs.toProduct() }
        if (items.isEmpty() && page > 1) {
            total = c.count(Sql().add("SELECT count(*) FROM products p").also { filters(it, q, viewerId, viewerIsAdmin) }.let { s -> s.toString() }, countParams(q, viewerId, viewerIsAdmin))
        }
        val facets = if (q.sellerId == null) mapOf(
            "category" to facet(c, "category", q, viewerId, viewerIsAdmin),
            "condition" to facet(c, "condition", q, viewerId, viewerIsAdmin)
        ) else emptyMap()
        return ProductPage(items, facets, total, page, pageSize)
    }

    private fun countParams(q: ProductQuery, viewerId: String?, admin: Boolean) =
        Sql().also { filters(it, q, viewerId, admin) }.params

    private fun facet(c: Connection, column: String, q: ProductQuery, viewerId: String?, admin: Boolean): Map<String, Int> {
        val sql = Sql().add("SELECT p.$column AS k, count(*) AS n FROM products p")
        filters(sql, q, viewerId, admin, skip = column)
        sql.add("GROUP BY p.$column")
        return c.list(sql.toString(), sql.params) { it.str("k") to it.getInt("n") }.toMap()
    }

    data class Validated(
        val name: String, val description: String, val priceCents: Long, val category: String, val condition: String,
        val imageUrls: List<String>, val videoUrl: String?, val location: GeoLocation, val address: String?
    )

    fun validate(
        name: String, description: String, priceCents: Long, category: String, condition: String,
        imageUrls: List<String>, videoUrl: String?, location: GeoLocation, address: String?
    ): Validated {
        val n = Validate.text(name, "Title", 120, required = true)
        if (n.length < 2) badRequest("Please give the item a longer title.")
        val d = Validate.text(description, "Description", 5000)
        if (priceCents <= 0) badRequest("Please enter a price above zero.")
        if (priceCents > 10_000_000_000L) badRequest("That price is too high.")
        if (category !in Catalog.categories) badRequest("Please choose a category.")
        if (condition !in Catalog.conditions) badRequest("Please choose the item's condition.")
        if (imageUrls.isEmpty()) badRequest("Please add at least one photo.")
        if (imageUrls.size > 10) badRequest("You can add up to 10 photos.")
        val images = imageUrls.map { Validate.url(it, "Photo") ?: badRequest("Photo link is empty.") }
        val video = Validate.url(videoUrl, "Video")
        Validate.location(location.lat, location.lng)
        val addr = address?.trim()?.takeIf { it.isNotEmpty() }?.let { Validate.text(it, "Address", 300) }
        return Validated(n, d, priceCents, category, condition, images, video, location, addr)
    }

    /** Puts a listing live and returns the notifications that go with it (saved searches, followers). */
    fun activate(c: Connection, app: App, productId: String): List<App.Note> {
        val t = now()
        val listingEnd = t + app.config.listingDays * DAY_MS
        c.exec(
            """UPDATE products SET status = 'active', bumped_at = ?, updated_at = ?,
               expires_at = CASE WHEN is_auction THEN auction_ends_at ELSE ? END WHERE id = ?""",
            listOf(t, t, listingEnd, productId)
        )
        val p = c.productById(productId, null) ?: return emptyList()
        return newListingNotes(c, p)
    }

    private fun newListingNotes(c: Connection, p: Product): List<App.Note> {
        val notes = ArrayList<App.Note>()
        val data = mapOf("productId" to p.id)
        val searches = c.list("SELECT * FROM saved_searches WHERE user_id <> ?", listOf(p.sellerId)) { rs ->
            rs.str("user_id") to SearchCriteria(rs.strOrNull("query"), rs.strOrNull("category"), rs.strOrNull("condition"), rs.longOrNull("min_price_cents"), rs.longOrNull("max_price_cents"))
        }
        val matched = searches.filter { (_, s) -> matches(p, s) }.map { it.first }.distinct().take(500)
        matched.forEach { notes += App.Note(it, "New match for your saved search", "${p.name} · ${money(p.priceCents, p.currency)}", "saved_search", data) }
        val followers = c.list("SELECT follower_id FROM follows WHERE followee_id = ? LIMIT 500", listOf(p.sellerId)) { it.str("follower_id") }
        followers.filter { it !in matched }.forEach {
            notes += App.Note(it, "${p.sellerName} listed something new", p.name, "new_listing", data)
        }
        return notes
    }

    fun matches(p: Product, s: SearchCriteria): Boolean {
        if (s.isEmpty) return false
        if (!s.category.isNullOrBlank() && s.category != Catalog.ALL_CATEGORIES && s.category != p.category) return false
        if (!s.condition.isNullOrBlank() && s.condition != Catalog.ANY_CONDITION && s.condition != p.condition) return false
        s.minPriceCents?.let { if (p.priceCents < it) return false }
        s.maxPriceCents?.let { if (p.priceCents > it) return false }
        val hay = (p.name + " " + p.description + " " + p.category).lowercase()
        return searchWords(s.query).all { hay.contains(it) }
    }

    fun money(cents: Long, currency: String) = (if (currency == "USD") "$" else "$currency ") + "%,.2f".format(cents / 100.0)

    fun requireOwner(c: Connection, productId: String, user: AuthUser, allowAdmin: Boolean = false): Product {
        val p = c.productById(productId, user.id) ?: notFound("This listing doesn't exist.")
        if (p.sellerId != user.id && !(allowAdmin && user.isAdmin)) forbidden("Only the seller can do that.")
        return p
    }

    const val DAY = DAY_MS
}

private fun ApplicationCall.productQuery(): ProductQuery {
    val p = request.queryParameters
    fun long(name: String) = p[name]?.toLongOrNull()
    fun dbl(name: String) = p[name]?.toDoubleOrNull()
    val lat = dbl("lat")
    val lng = dbl("lng")
    return ProductQuery(
        criteria = SearchCriteria(
            query = p["q"]?.take(200),
            category = p["category"],
            condition = p["condition"],
            minPriceCents = long("minPrice"),
            maxPriceCents = long("maxPrice")
        ),
        near = if (lat != null && lng != null) GeoLocation(lat, lng) else null,
        radiusKm = dbl("radiusKm")?.coerceIn(0.1, 20_000.0),
        bounds = p["bounds"]?.split(',')?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 4 },
        sellerId = p["sellerId"],
        includeInactive = p["includeInactive"] == "true",
        sort = p["sort"] ?: SortOption.NEWEST,
        page = p["page"]?.toIntOrNull() ?: 1,
        pageSize = p["pageSize"]?.toIntOrNull() ?: 20
    )
}

fun Route.productRoutes(app: App) {
    authenticate("jwt", optional = true) {
        get("/products") {
            val viewer = call.userOrNull()
            val q = call.productQuery()
            call.respond(app.db.read { Products.search(it, q, viewer?.id, viewer?.isAdmin == true) })
        }

        get("/products/{id}") {
            val viewer = call.userOrNull()
            val id = call.pathId()
            val product = app.db.tx { c ->
                val p = c.productById(id, viewer?.id) ?: notFound("This listing doesn't exist.")
                val isOwner = viewer != null && viewer.id == p.sellerId
                if (p.status in setOf(ProductStatus.REMOVED, ProductStatus.PENDING_PAYMENT) && !isOwner && viewer?.isAdmin != true) {
                    notFound("This listing is no longer available.")
                }
                if (!isOwner) {
                    c.exec("UPDATE products SET view_count = view_count + 1 WHERE id = ?", listOf(id))
                    p.copy(viewCount = p.viewCount + 1)
                } else p
            }
            call.respond(product)
        }

        get("/products/{id}/bids") {
            val id = call.pathId()
            val bids = app.db.read { c ->
                c.list(
                    """SELECT b.*, u.display_name AS bidder_name FROM bids b JOIN users u ON u.id = b.bidder_id
                       WHERE b.product_id = ? ORDER BY b.amount_cents DESC LIMIT 100""",
                    listOf(id)
                ) { Bid(it.str("id"), it.str("bidder_id"), it.str("bidder_name"), it.getLong("amount_cents"), it.getLong("created_at")) }
            }
            call.respond(bids)
        }
    }

    authenticate("jwt") {
        post("/products") {
            val user = call.user()
            val req = call.receive<CreateProductRequest>()
            val v = Products.validate(req.name, req.description, req.priceCents, req.category, req.condition, req.imageUrls, req.videoUrl, req.location, req.address)
            if (req.isAuction && req.auctionDurationDays !in 1..14) badRequest("Auctions can run from 1 to 14 days.")
            val id = newId()
            val t = now()
            val (product, fee, notes) = app.db.tx { c ->
                val open = c.count("SELECT count(*) FROM products WHERE seller_id = ? AND status IN ('active', 'pending_payment')", listOf(user.id))
                if (open >= 200) badRequest("You have reached the limit of 200 open listings.")
                val fee = app.fees(c).listingFeeCents
                val endsAt = if (req.isAuction) t + req.auctionDurationDays * Products.DAY else null
                c.exec(
                    """INSERT INTO products (id, seller_id, name, description, price_cents, currency, category, condition, image_urls, video_url,
                       lat, lng, address, status, is_auction, auction_starting_cents, auction_ends_at, created_at, updated_at, bumped_at)
                       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'pending_payment', ?, ?, ?, ?, ?, ?)""",
                    listOf(
                        id, user.id, v.name, v.description, v.priceCents, app.config.currency, v.category, v.condition, v.imageUrls, v.videoUrl,
                        v.location.lat, v.location.lng, v.address, req.isAuction, if (req.isAuction) v.priceCents else null, endsAt, t, t, t
                    )
                )
                val notes = if (fee == 0L) Products.activate(c, app, id) else emptyList()
                if (notes.isNotEmpty()) app.storeNotes(c, notes)
                Triple(c.productById(id, user.id)!!, fee, notes)
            }
            app.pushNotes(notes)
            call.respond(HttpStatusCode.Created, CreateProductResponse(product, paymentRequired = fee > 0, amountCents = fee))
        }

        put("/products/{id}") {
            val user = call.user()
            val id = call.pathId()
            val req = call.receive<UpdateProductRequest>()
            val v = Products.validate(req.name, req.description, req.priceCents, req.category, req.condition, req.imageUrls, req.videoUrl, req.location, req.address)
            val product = app.db.tx { c ->
                val p = Products.requireOwner(c, id, user)
                if (p.status == ProductStatus.SOLD || p.status == ProductStatus.REMOVED) badRequest("This listing can no longer be edited.")
                val price = if (p.isAuction && (p.auction?.bidCount ?: 0) > 0) p.priceCents else v.priceCents
                if (p.isAuction && price != v.priceCents) badRequest("The starting price can't change after bids have been placed.")
                c.exec(
                    """UPDATE products SET name = ?, description = ?, price_cents = ?, category = ?, condition = ?, image_urls = ?, video_url = ?,
                       lat = ?, lng = ?, address = ?, updated_at = ?,
                       auction_starting_cents = CASE WHEN is_auction THEN ? ELSE auction_starting_cents END WHERE id = ?""",
                    listOf(v.name, v.description, price, v.category, v.condition, v.imageUrls, v.videoUrl, v.location.lat, v.location.lng, v.address, now(), price, id)
                )
                c.productById(id, user.id)!!
            }
            call.respond(product)
        }

        delete("/products/{id}") {
            val user = call.user()
            val id = call.pathId()
            app.db.tx { c ->
                Products.requireOwner(c, id, user, allowAdmin = true)
                c.exec("UPDATE products SET status = 'removed', updated_at = ? WHERE id = ?", listOf(now(), id))
                c.exec("UPDATE offers SET status = 'rejected' WHERE product_id = ? AND status = 'pending'", listOf(id))
                c.exec("UPDATE swaps SET status = 'rejected' WHERE (proposer_product_id = ? OR target_product_id = ?) AND status = 'pending'", listOf(id, id))
            }
            call.respond(HttpStatusCode.NoContent)
        }

        post("/products/{id}/sold") {
            val user = call.user()
            val id = call.pathId()
            val (product, notes) = app.db.tx { c ->
                val p = Products.requireOwner(c, id, user)
                if (p.status != ProductStatus.ACTIVE && p.status != ProductStatus.EXPIRED) badRequest("Only open listings can be marked as sold.")
                c.exec("UPDATE products SET status = 'sold', updated_at = ?, auction_closed = true WHERE id = ?", listOf(now(), id))
                val buyers = c.list("SELECT DISTINCT buyer_id FROM offers WHERE product_id = ? AND status = 'pending'", listOf(id)) { it.str("buyer_id") }
                c.exec("UPDATE offers SET status = 'rejected', responded_at = ? WHERE product_id = ? AND status = 'pending'", listOf(now(), id))
                c.exec("UPDATE swaps SET status = 'rejected', responded_at = ? WHERE (proposer_product_id = ? OR target_product_id = ?) AND status = 'pending'", listOf(now(), id, id))
                val notes = buyers.map { App.Note(it, "Item sold", "${p.name} has been sold.", "offer", mapOf("productId" to id)) }
                app.storeNotes(c, notes)
                c.productById(id, user.id)!! to notes
            }
            app.pushNotes(notes)
            call.respond(product)
        }

        post("/products/{id}/relist") {
            val user = call.user()
            val id = call.pathId()
            val (product, fee, notes) = app.db.tx { c ->
                val p = Products.requireOwner(c, id, user)
                if (p.status != ProductStatus.EXPIRED && p.status != ProductStatus.SOLD) badRequest("Only expired or sold listings can be relisted.")
                val fee = app.fees(c).listingFeeCents
                val t = now()
                if (p.isAuction) {
                    c.exec("DELETE FROM bids WHERE product_id = ?", listOf(id))
                    c.exec(
                        """UPDATE products SET auction_current_cents = NULL, auction_leader_id = NULL, auction_closed = false,
                           auction_ends_at = ? WHERE id = ?""",
                        listOf(t + 7 * Products.DAY, id)
                    )
                }
                c.exec("UPDATE products SET status = 'pending_payment', updated_at = ? WHERE id = ?", listOf(t, id))
                val notes = if (fee == 0L) Products.activate(c, app, id) else emptyList()
                app.storeNotes(c, notes)
                Triple(c.productById(id, user.id)!!, fee, notes)
            }
            app.pushNotes(notes)
            call.respond(CreateProductResponse(product, paymentRequired = fee > 0, amountCents = fee))
        }

        post("/products/{id}/report") {
            val user = call.user()
            val id = call.pathId()
            val reason = Validate.text(call.receive<ReportRequest>().reason, "Reason", 1000, required = true)
            app.db.tx { c ->
                val p = c.productById(id, user.id) ?: notFound("This listing doesn't exist.")
                if (p.sellerId == user.id) badRequest("You can't report your own listing.")
                val already = c.count("SELECT count(*) FROM reports WHERE product_id = ? AND reporter_id = ? AND status = 'open'", listOf(id, user.id))
                if (already == 0) {
                    c.exec("INSERT INTO reports (id, product_id, reporter_id, reason, created_at) VALUES (?, ?, ?, ?, ?)", listOf(newId(), id, user.id, reason, now()))
                }
            }
            call.respond(HttpStatusCode.NoContent)
        }
    }
}
