package com.gari.yahdsell2.server

import com.gari.yahdsell2.shared.api.ApiException
import com.gari.yahdsell2.shared.api.InMemoryTokenStore
import com.gari.yahdsell2.shared.api.YahdApi
import com.gari.yahdsell2.shared.model.*
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * End-to-end tests: the real server, a real PostgreSQL database and the same API client the Android app uses.
 * Needs a local PostgreSQL (see server/README in the repo root README).
 */
class ServerTest {
    private val env = System.getenv()
    private val mediaDir = Files.createTempDirectory("yahdsell-media").toFile()

    private fun resetDatabase() {
        DriverManager.getConnection(env["DATABASE_URL"], env["DATABASE_USER"], env["DATABASE_PASSWORD"]).use { c ->
            c.createStatement().use { it.execute("DROP SCHEMA public CASCADE; CREATE SCHEMA public;") }
        }
    }

    private fun config() = ServerConfig.fromEnv(
        env + mapOf(
            "JWT_SECRET" to "test-secret-test-secret-test-secret-123",
            "ADMIN_EMAILS" to "boss@example.com",
            "MEDIA_DIR" to mediaDir.absolutePath,
            "PUBLIC_BASE_URL" to "http://localhost",
            "RUN_JOBS" to "false"
        )
    )

    private fun withServer(block: suspend ApplicationTestBuilder.(App) -> Unit) {
        resetDatabase()
        val app = App.create(config())
        try {
            testApplication {
                application { module(app) }
                startApplication()
                block(app)
            }
        } finally {
            app.db.close()
        }
    }

    private fun ApplicationTestBuilder.api() = YahdApi("http://localhost/", client.engine, InMemoryTokenStore())

    private val harare = GeoLocation(-17.8292, 31.0522)
    private val bulawayo = GeoLocation(-20.1325, 28.6265)

    private fun listing(name: String, price: Long, category: String = "Electronics", location: GeoLocation = harare, auction: Boolean = false) =
        CreateProductRequest(
            name = name, description = "Good working $name", priceCents = price, category = category, condition = "Used - Good",
            imageUrls = listOf("http://localhost/media/images/x.jpg"), location = location, address = "Harare", isAuction = auction, auctionDurationDays = 3
        )

    @Test
    fun `sign up, sign in, profile and password change`() = withServer {
        val a = api()
        val me = a.register("ann@example.com", "password1", "Ann")
        assertEquals("Ann", me.displayName)
        assertFalse(me.isAdmin)
        assertFailsWith<ApiException> { api().register("ANN@example.com", "password2", "Ann Two") }
        assertFailsWith<ApiException> { api().login("ann@example.com", "wrong-pass") }

        val b = api()
        b.login("ann@example.com", "password1")
        val updated = b.updateMe(UpdateProfileRequest("Ann M", "I sell phones", null, "+263 77 000 0000"))
        assertEquals("Ann M", updated.displayName)

        // Changing the password keeps this phone signed in and signs the other one out.
        b.changePassword("password1", "password2")
        assertEquals("Ann M", b.me().displayName)
        val e = assertFailsWith<ApiException> { a.me() }
        assertTrue(e.isUnauthorized)
        api().login("ann@example.com", "password2")

        // Admin comes only from the server's list, not from anything the app sends.
        val boss = api()
        assertTrue(boss.register("boss@example.com", "password1", "Boss").isAdmin)
        assertFailsWith<ApiException> { b.adminStats() }
        assertEquals(2, boss.adminStats().users)
    }

    @Test
    fun `listings, search, filters, distance and wishlist`() = withServer {
        val seller = api().apply { register("sel@example.com", "password1", "Seller") }
        val buyer = api().apply { register("buy@example.com", "password1", "Buyer") }
        val created = seller.createProduct(listing("Samsung phone", 15_000))
        assertFalse(created.paymentRequired)
        assertEquals(ProductStatus.ACTIVE, created.product.status)
        seller.createProduct(listing("Wooden table", 8_000, "Furniture", bulawayo))
        seller.createProduct(listing("iPhone 12", 40_000))

        val all = buyer.products(ProductQuery())
        assertEquals(3, all.total)
        assertEquals(2, all.facets["category"]?.get("Electronics"))

        val phones = buyer.products(ProductQuery(SearchCriteria(query = "phone")))
        assertEquals(setOf("Samsung phone", "iPhone 12"), phones.items.map { it.name }.toSet())

        val cheap = buyer.products(ProductQuery(SearchCriteria(maxPriceCents = 20_000), sort = SortOption.PRICE_ASC))
        assertEquals(listOf("Wooden table", "Samsung phone"), cheap.items.map { it.name })

        val near = buyer.products(ProductQuery(near = harare, radiusKm = 50.0, sort = SortOption.DISTANCE))
        assertEquals(2, near.total)
        assertEquals(0.0, near.items.first().distanceKm)

        val furniture = buyer.products(ProductQuery(SearchCriteria(category = "Furniture")))
        assertEquals(1, furniture.total)
        // Facets ignore their own filter, so the app can still show other categories.
        assertEquals(2, furniture.facets["category"]?.get("Electronics"))

        val inBox = buyer.products(ProductQuery(bounds = listOf(-21.0, 28.0, -19.0, 29.0)))
        assertEquals(listOf("Wooden table"), inBox.items.map { it.name })

        val id = created.product.id
        assertEquals(1, buyer.product(id).viewCount)
        assertEquals(1, seller.product(id).viewCount) // the seller's own views don't count

        buyer.addToWishlist(id)
        assertTrue(buyer.product(id).isWishlisted)
        assertEquals(1, buyer.wishlist().size)
        buyer.removeFromWishlist(id)
        assertTrue(buyer.wishlist().isEmpty())

        assertFailsWith<ApiException> { buyer.updateProduct(id, UpdateProductRequest("Hack", "", 1, "Electronics", "New", listOf("http://x/y.jpg"), null, harare)) }
        val edited = seller.updateProduct(id, UpdateProductRequest("Samsung A52 phone", "Clean", 14_000, "Phones & Tablets", "Used - Like New", listOf("http://x/y.jpg"), null, harare))
        assertEquals(14_000, edited.priceCents)

        seller.markSold(id)
        assertEquals(2, buyer.products(ProductQuery()).total)
        seller.deleteProduct(edited.id)
        assertFailsWith<ApiException> { buyer.product(edited.id) }
    }

    @Test
    fun `saved searches and followers get notified of new listings`() = withServer {
        val seller = api().apply { register("sel@example.com", "password1", "Seller") }
        val buyer = api().apply { register("buy@example.com", "password1", "Buyer") }
        val fan = api().apply { register("fan@example.com", "password1", "Fan") }
        buyer.saveSearch(SearchCriteria(query = "bike", maxPriceCents = 30_000))
        assertFailsWith<ApiException> { buyer.saveSearch(SearchCriteria()) }
        fan.follow(seller.me().id)
        assertTrue(fan.user(seller.me().id).isFollowing)

        seller.createProduct(listing("Mountain bike", 25_000, "Sports & Outdoors"))
        seller.createProduct(listing("Racing bike", 90_000, "Sports & Outdoors"))

        val notes = buyer.notifications()
        assertEquals(1, notes.size)
        assertEquals("saved_search", notes.first().type)
        assertEquals(2, fan.notifications().size)
        assertEquals(2, fan.counts().unreadNotifications)
        fan.markAllNotificationsRead()
        assertEquals(0, fan.counts().unreadNotifications)
    }

    @Test
    fun `offers, chat and reviews`() = withServer {
        val seller = api().apply { register("sel@example.com", "password1", "Seller") }
        val buyer = api().apply { register("buy@example.com", "password1", "Buyer") }
        val sellerId = seller.me().id
        val product = seller.createProduct(listing("Laptop", 50_000)).product

        assertFailsWith<ApiException> { seller.makeOffer(product.id, 40_000, "") }
        assertFailsWith<ApiException> { buyer.postReview(sellerId, 5, "Great") } // no dealings yet
        val offer = buyer.makeOffer(product.id, 40_000, "Cash today?")
        assertEquals(1, seller.myOffers("seller").size)
        assertFailsWith<ApiException> { buyer.respondToOffer(offer.id, true) }
        val accepted = seller.respondToOffer(offer.id, true)
        assertEquals(OfferStatus.ACCEPTED, accepted.status)

        // Accepting opens a chat with a note in it.
        val chats = buyer.chats()
        assertEquals(1, chats.size)
        assertEquals(1, buyer.counts().unreadChats)
        val chatId = chats.first().id
        buyer.markChatRead(chatId)
        assertEquals(0, buyer.counts().unreadChats)
        val sent = buyer.sendMessage(chatId, SendMessageRequest(text = "Where can we meet?"))
        assertEquals(1, seller.counts().unreadChats)
        val newer = seller.messages(chatId, afterMillis = sent.createdAt - 1)
        assertEquals("Where can we meet?", newer.single().text)
        seller.sendMessage(chatId, SendMessageRequest(type = MessageType.LOCATION, location = harare))
        assertEquals(3, buyer.messages(chatId).size)
        assertEquals("Location", buyer.chat(chatId).lastMessage)

        val outsider = api().apply { register("out@example.com", "password1", "Out") }
        assertFailsWith<ApiException> { outsider.messages(chatId) }

        buyer.postReview(sellerId, 4, "Good seller")
        buyer.postReview(sellerId, 5, "Changed my mind, great")
        val profile = buyer.user(sellerId)
        assertEquals(5.0, profile.averageRating)
        assertEquals(1, profile.ratingCount)
        assertEquals(1, buyer.reviews(sellerId).size)
    }

    @Test
    fun `auctions, bidding and closing`() = withServer { app ->
        val seller = api().apply { register("sel@example.com", "password1", "Seller") }
        val b1 = api().apply { register("b1@example.com", "password1", "Bidder One") }
        val b2 = api().apply { register("b2@example.com", "password1", "Bidder Two") }
        val product = seller.createProduct(listing("Old guitar", 10_000, "Collectibles & Art", auction = true)).product
        assertNotNull(product.auction)

        assertFailsWith<ApiException> { b1.placeBid(product.id, 5_000) } // below the start
        b1.placeBid(product.id, 10_000)
        assertFailsWith<ApiException> { b2.placeBid(product.id, 10_050) } // below the minimum step
        val after = b2.placeBid(product.id, 11_000)
        assertEquals(11_000, after.auction?.currentBidCents)
        assertEquals(2, b1.bids(product.id).size)
        assertTrue(b1.notifications().any { it.type == "outbid" })

        // Make the auction end and run the background job.
        app.db.tx { it.exec("UPDATE products SET auction_ends_at = ? WHERE id = ?", listOf(now() - 1000, product.id)) }
        Jobs(app).runOnce()
        assertEquals(ProductStatus.SOLD, seller.product(product.id).status)
        assertTrue(b2.notifications().any { it.title == "You won the auction" })
        assertEquals(1, b2.chats().size)
    }

    @Test
    fun `swaps`() = withServer {
        val ann = api().apply { register("ann@example.com", "password1", "Ann") }
        val bob = api().apply { register("bob@example.com", "password1", "Bob") }
        val cat = api().apply { register("cat@example.com", "password1", "Cat") }
        val annBike = ann.createProduct(listing("Bike", 20_000)).product
        val bobTv = bob.createProduct(listing("TV", 25_000)).product
        val catRadio = cat.createProduct(listing("Radio", 5_000)).product

        assertFailsWith<ApiException> { ann.proposeSwap(ProposeSwapRequest(bobTv.id, catRadio.id)) }
        val swap = ann.proposeSwap(ProposeSwapRequest(bobTv.id, annBike.id, 5_000))
        val other = cat.proposeSwap(ProposeSwapRequest(bobTv.id, catRadio.id))
        assertEquals(2, bob.swaps().size)
        assertFailsWith<ApiException> { ann.respondToSwap(swap.id, true) }
        val accepted = bob.respondToSwap(swap.id, true)
        assertEquals(OfferStatus.ACCEPTED, accepted.status)
        assertEquals(ProductStatus.SOLD, ann.product(annBike.id).status)
        assertEquals(OfferStatus.REJECTED, cat.swaps().first { it.id == other.id }.status)
        assertEquals(1, ann.chats().size)
    }

    @Test
    fun `uploads, reports, verification and fees`() = withServer {
        val user = api().apply { register("ann@example.com", "password1", "Ann") }
        val boss = api().apply { register("boss@example.com", "password1", "Boss") }

        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(100)
        val url = user.upload(jpeg, "photo.jpg", "image/jpeg", "image")
        assertTrue(url.startsWith("http://localhost/media/images/") && url.endsWith(".jpg"))
        assertFailsWith<ApiException> { user.upload("not an image".toByteArray(), "x.jpg", "image/jpeg", "image") }

        val product = user.createProduct(listing("Watch", 3_000)).product
        boss.reportProduct(product.id, "Looks fake")
        assertEquals(1, boss.reports().size)
        boss.resolveReport(boss.reports().first().id, true)
        assertEquals(ProductStatus.REMOVED, user.product(product.id).status)

        user.requestVerification()
        assertEquals(1, boss.verificationRequests().size)
        boss.decideVerification(user.me().id, true)
        assertTrue(user.me().isVerified)

        // Charging fees needs Stripe, which isn't set up in tests.
        assertFailsWith<ApiException> { boss.updateFees(FeeConfig(listingFeeCents = 100)) }
        assertEquals(0, user.config().fees.listingFeeCents)
        assertEquals(CheckoutResponse(free = true), user.checkout(user.createProduct(listing("Pen", 100)).product.id, PaymentPurpose.FEATURE))

        val reply = user.askAssistant("is it free to sell?")
        assertTrue(reply.reply.contains("free"))
        val search = user.askAssistant("pens under 5")
        assertEquals(500, search.search?.maxPriceCents)
        assertEquals(1, search.products.size)

        user.deleteAccount()
        assertFailsWith<ApiException> { api().login("ann@example.com", "password1") }
        assertNull(boss.products(ProductQuery()).items.firstOrNull())
    }
}
