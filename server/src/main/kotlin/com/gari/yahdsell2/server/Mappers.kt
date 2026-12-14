package com.gari.yahdsell2.server

import com.gari.yahdsell2.shared.model.*
import java.sql.Connection
import java.sql.ResultSet

/** Columns for a listing plus its seller, wishlist count, bid count and (for [viewerId]) whether it's saved. */
fun productSelect(viewerParamFirst: Boolean = true) = """
    SELECT p.*,
           u.display_name AS seller_name, u.profile_pic_url AS seller_pic, u.is_verified AS seller_verified,
           u.average_rating AS seller_rating, u.rating_count AS seller_rating_count,
           (SELECT count(*) FROM wishlist w WHERE w.product_id = p.id) AS wishlist_count,
           (SELECT count(*) FROM bids b WHERE b.product_id = p.id) AS bid_count,
           EXISTS (SELECT 1 FROM wishlist w2 WHERE w2.product_id = p.id AND w2.user_id = ?) AS is_wishlisted
""".trimIndent()

fun ResultSet.toProduct(): Product {
    val lat = doubleOrNull("lat")
    val lng = doubleOrNull("lng")
    val isAuction = getBoolean("is_auction")
    val featuredUntil = longOrNull("featured_until")
    val hasDistance = runCatching { findColumn("distance_km") }.isSuccess
    return Product(
        id = str("id"),
        sellerId = str("seller_id"),
        sellerName = str("seller_name"),
        sellerPicUrl = strOrNull("seller_pic"),
        sellerVerified = getBoolean("seller_verified"),
        sellerRating = getDouble("seller_rating"),
        sellerRatingCount = getInt("seller_rating_count"),
        name = str("name"),
        description = str("description"),
        priceCents = getLong("price_cents"),
        currency = str("currency"),
        category = str("category"),
        condition = str("condition"),
        imageUrls = stringList("image_urls"),
        videoUrl = strOrNull("video_url"),
        location = if (lat != null && lng != null) GeoLocation(lat, lng) else null,
        address = strOrNull("address"),
        status = str("status"),
        isAuction = isAuction,
        auction = if (isAuction) AuctionInfo(
            startingPriceCents = longOrNull("auction_starting_cents") ?: getLong("price_cents"),
            currentBidCents = longOrNull("auction_current_cents"),
            leadingBidderId = strOrNull("auction_leader_id"),
            bidCount = getInt("bid_count"),
            endsAt = longOrNull("auction_ends_at") ?: 0
        ) else null,
        isFeatured = getBoolean("is_featured") && (featuredUntil == null || featuredUntil > now()),
        viewCount = getInt("view_count"),
        wishlistCount = getInt("wishlist_count"),
        createdAt = getLong("created_at"),
        bumpedAt = getLong("bumped_at"),
        expiresAt = longOrNull("expires_at"),
        distanceKm = if (hasDistance) doubleOrNull("distance_km")?.let { Math.round(it * 10) / 10.0 } else null,
        isWishlisted = getBoolean("is_wishlisted")
    )
}

fun Connection.productById(id: String, viewerId: String?): Product? =
    one("${productSelect()} FROM products p JOIN users u ON u.id = p.seller_id WHERE p.id = ?", listOf(viewerId ?: "", id)) { it.toProduct() }

const val USER_PROFILE_SELECT = """
    SELECT u.id, u.display_name, u.bio, u.profile_pic_url, u.is_verified, u.average_rating, u.rating_count, u.created_at,
           (SELECT count(*) FROM follows f WHERE f.followee_id = u.id) AS follower_count,
           (SELECT count(*) FROM follows f WHERE f.follower_id = u.id) AS following_count,
           (SELECT count(*) FROM products p WHERE p.seller_id = u.id AND p.status = 'active') AS active_count,
           EXISTS (SELECT 1 FROM follows f WHERE f.followee_id = u.id AND f.follower_id = ?) AS is_following
    FROM users u
"""

fun ResultSet.toUserProfile() = UserProfile(
    id = str("id"),
    displayName = str("display_name"),
    bio = str("bio"),
    profilePicUrl = strOrNull("profile_pic_url"),
    isVerified = getBoolean("is_verified"),
    averageRating = getDouble("average_rating"),
    ratingCount = getInt("rating_count"),
    followerCount = getInt("follower_count"),
    followingCount = getInt("following_count"),
    activeListingCount = getInt("active_count"),
    isFollowing = getBoolean("is_following"),
    createdAt = getLong("created_at")
)

fun Connection.userProfile(id: String, viewerId: String?): UserProfile? =
    one("$USER_PROFILE_SELECT WHERE u.id = ? AND u.deleted_at IS NULL", listOf(viewerId ?: "", id)) { it.toUserProfile() }

/** A light profile for lists (chat partners), without counts. */
fun ResultSet.toLiteProfile(prefix: String) = UserProfile(
    id = str("${prefix}id"),
    displayName = str("${prefix}name"),
    profilePicUrl = strOrNull("${prefix}pic"),
    isVerified = getBoolean("${prefix}verified")
)

fun Connection.me(id: String, adminEmails: Set<String>): Me? =
    one("SELECT * FROM users WHERE id = ? AND deleted_at IS NULL", listOf(id)) { rs ->
        Me(
            id = rs.str("id"),
            email = rs.str("email"),
            displayName = rs.str("display_name"),
            bio = rs.str("bio"),
            profilePicUrl = rs.strOrNull("profile_pic_url"),
            phone = rs.strOrNull("phone"),
            isVerified = rs.getBoolean("is_verified"),
            verificationRequested = rs.getBoolean("verification_requested"),
            isAdmin = rs.str("role") == "admin" || rs.str("email").lowercase() in adminEmails,
            averageRating = rs.getDouble("average_rating"),
            ratingCount = rs.getInt("rating_count"),
            createdAt = rs.getLong("created_at")
        )
    }

fun ResultSet.toOffer() = Offer(
    id = str("id"),
    productId = str("product_id"),
    productName = str("product_name"),
    productImageUrl = stringList("product_images").firstOrNull(),
    buyerId = str("buyer_id"),
    buyerName = str("buyer_name"),
    sellerId = str("seller_id"),
    amountCents = getLong("amount_cents"),
    message = str("message"),
    status = str("status"),
    createdAt = getLong("created_at")
)

const val OFFER_SELECT = """
    SELECT o.*, p.name AS product_name, p.image_urls AS product_images, p.seller_id, b.display_name AS buyer_name
    FROM offers o JOIN products p ON p.id = o.product_id JOIN users b ON b.id = o.buyer_id
"""

const val SWAP_SELECT = """
    SELECT s.*, pu.display_name AS proposer_name, tu.display_name AS target_name,
           pp.name AS proposer_product_name, pp.image_urls AS proposer_product_images,
           tp.name AS target_product_name, tp.image_urls AS target_product_images
    FROM swaps s
    JOIN users pu ON pu.id = s.proposer_id
    JOIN users tu ON tu.id = s.target_id
    JOIN products pp ON pp.id = s.proposer_product_id
    JOIN products tp ON tp.id = s.target_product_id
"""

fun ResultSet.toSwap() = Swap(
    id = str("id"),
    proposerId = str("proposer_id"),
    proposerName = str("proposer_name"),
    proposerProductId = str("proposer_product_id"),
    proposerProductName = str("proposer_product_name"),
    proposerProductImageUrl = stringList("proposer_product_images").firstOrNull(),
    targetId = str("target_id"),
    targetName = str("target_name"),
    targetProductId = str("target_product_id"),
    targetProductName = str("target_product_name"),
    targetProductImageUrl = stringList("target_product_images").firstOrNull(),
    cashTopUpCents = longOrNull("cash_top_up_cents"),
    status = str("status"),
    createdAt = getLong("created_at")
)

fun ResultSet.toMessage() = ChatMessage(
    id = str("id"),
    chatId = str("chat_id"),
    senderId = str("sender_id"),
    type = str("type"),
    text = str("text"),
    imageUrl = strOrNull("image_url"),
    videoUrl = strOrNull("video_url"),
    location = doubleOrNull("lat")?.let { lat -> doubleOrNull("lng")?.let { GeoLocation(lat, it) } },
    createdAt = getLong("created_at")
)
