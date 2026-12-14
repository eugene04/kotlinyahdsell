package com.gari.yahdsell2.shared.model

import kotlinx.serialization.Serializable

// All money is in whole cents (minor units) to avoid rounding errors.
// All times are epoch milliseconds (UTC).

object Catalog {
    val categories = listOf(
        "Electronics", "Phones & Tablets", "Computers", "Clothing & Apparel", "Home & Garden",
        "Furniture", "Appliances", "Vehicles", "Property", "Books, Movies & Music",
        "Collectibles & Art", "Sports & Outdoors", "Toys & Hobbies", "Baby & Kids",
        "Health & Beauty", "Tools & Equipment", "Services", "Other"
    )
    val conditions = listOf("New", "Used - Like New", "Used - Good", "Used - Fair")
    const val ALL_CATEGORIES = "All"
    const val ANY_CONDITION = "Any Condition"
}

object ProductStatus {
    const val PENDING_PAYMENT = "pending_payment"
    const val ACTIVE = "active"
    const val SOLD = "sold"
    const val EXPIRED = "expired"
    const val REMOVED = "removed"
}

object OfferStatus {
    const val PENDING = "pending"
    const val ACCEPTED = "accepted"
    const val REJECTED = "rejected"
    const val WITHDRAWN = "withdrawn"
}

object PaymentPurpose {
    const val LISTING = "listing"
    const val BUMP = "bump"
    const val FEATURE = "feature"
}

object MessageType {
    const val TEXT = "text"
    const val IMAGE = "image"
    const val VIDEO = "video"
    const val LOCATION = "location"
    const val SYSTEM = "system"
}

object SortOption {
    const val NEWEST = "newest"
    const val PRICE_ASC = "price_asc"
    const val PRICE_DESC = "price_desc"
    const val DISTANCE = "distance"
}

@Serializable
data class GeoLocation(val lat: Double, val lng: Double)

@Serializable
data class ErrorResponse(val error: String)

// ---------- Auth & users ----------

@Serializable
data class RegisterRequest(val email: String, val password: String, val displayName: String)

@Serializable
data class LoginRequest(val email: String, val password: String)

@Serializable
data class ForgotPasswordRequest(val email: String)

@Serializable
data class ResetPasswordRequest(val email: String, val code: String, val newPassword: String)

@Serializable
data class ChangePasswordRequest(val currentPassword: String, val newPassword: String)

@Serializable
data class AuthResponse(val token: String, val user: Me)

/** The signed-in user's own account. `isAdmin` is decided by the server only. */
@Serializable
data class Me(
    val id: String,
    val email: String,
    val displayName: String,
    val bio: String = "",
    val profilePicUrl: String? = null,
    val phone: String? = null,
    val isVerified: Boolean = false,
    val verificationRequested: Boolean = false,
    val isAdmin: Boolean = false,
    val averageRating: Double = 0.0,
    val ratingCount: Int = 0,
    val createdAt: Long = 0
)

/** What anyone can see about a user. No email address. */
@Serializable
data class UserProfile(
    val id: String,
    val displayName: String,
    val bio: String = "",
    val profilePicUrl: String? = null,
    val isVerified: Boolean = false,
    val averageRating: Double = 0.0,
    val ratingCount: Int = 0,
    val followerCount: Int = 0,
    val followingCount: Int = 0,
    val activeListingCount: Int = 0,
    val isFollowing: Boolean = false,
    val createdAt: Long = 0
)

@Serializable
data class UpdateProfileRequest(
    val displayName: String,
    val bio: String = "",
    val profilePicUrl: String? = null,
    val phone: String? = null
)

@Serializable
data class PushTokenRequest(val token: String)

// ---------- Listings ----------

@Serializable
data class AuctionInfo(
    val startingPriceCents: Long,
    val currentBidCents: Long? = null,
    val leadingBidderId: String? = null,
    val bidCount: Int = 0,
    val endsAt: Long
) {
    val minimumNextBidCents: Long
        get() = currentBidCents?.let { it + maxOf(100L, it / 20) } ?: startingPriceCents
    fun hasEnded(now: Long = System.currentTimeMillis()) = now >= endsAt
}

@Serializable
data class Product(
    val id: String,
    val sellerId: String,
    val sellerName: String,
    val sellerPicUrl: String? = null,
    val sellerVerified: Boolean = false,
    val sellerRating: Double = 0.0,
    val sellerRatingCount: Int = 0,
    val name: String,
    val description: String = "",
    val priceCents: Long,
    val currency: String = "USD",
    val category: String,
    val condition: String,
    val imageUrls: List<String> = emptyList(),
    val videoUrl: String? = null,
    val location: GeoLocation? = null,
    val address: String? = null,
    val status: String = ProductStatus.ACTIVE,
    val isAuction: Boolean = false,
    val auction: AuctionInfo? = null,
    val isFeatured: Boolean = false,
    val viewCount: Int = 0,
    val wishlistCount: Int = 0,
    val createdAt: Long = 0,
    val bumpedAt: Long = 0,
    val expiresAt: Long? = null,
    val distanceKm: Double? = null,
    val isWishlisted: Boolean = false
) {
    /** The price a buyer sees now: the leading bid for an auction, else the asking price. */
    val displayPriceCents: Long
        get() = auction?.currentBidCents ?: auction?.startingPriceCents ?: priceCents
    val isActive: Boolean get() = status == ProductStatus.ACTIVE
}

@Serializable
data class ProductPage(
    val items: List<Product>,
    val facets: Map<String, Map<String, Int>> = emptyMap(),
    val total: Int = 0,
    val page: Int = 1,
    val pageSize: Int = 20
)

/** Search and filter options for listings. Prices in cents. */
@Serializable
data class SearchCriteria(
    val query: String? = null,
    val category: String? = null,
    val condition: String? = null,
    val minPriceCents: Long? = null,
    val maxPriceCents: Long? = null
) {
    val isEmpty: Boolean
        get() = query.isNullOrBlank() && category == null && condition == null &&
            minPriceCents == null && maxPriceCents == null
}

@Serializable
data class ProductQuery(
    val criteria: SearchCriteria = SearchCriteria(),
    val near: GeoLocation? = null,
    val radiusKm: Double? = null,
    /** Map area: minLat, minLng, maxLat, maxLng */
    val bounds: List<Double>? = null,
    val sellerId: String? = null,
    val includeInactive: Boolean = false,
    val sort: String = SortOption.NEWEST,
    val page: Int = 1,
    val pageSize: Int = 20
)

@Serializable
data class CreateProductRequest(
    val name: String,
    val description: String,
    val priceCents: Long,
    val category: String,
    val condition: String,
    val imageUrls: List<String>,
    val videoUrl: String? = null,
    val location: GeoLocation,
    val address: String? = null,
    val isAuction: Boolean = false,
    val auctionDurationDays: Int = 7
)

@Serializable
data class UpdateProductRequest(
    val name: String,
    val description: String,
    val priceCents: Long,
    val category: String,
    val condition: String,
    val imageUrls: List<String>,
    val videoUrl: String? = null,
    val location: GeoLocation,
    val address: String? = null
)

@Serializable
data class CreateProductResponse(
    val product: Product,
    /** True when a listing fee must be paid before the listing goes live. */
    val paymentRequired: Boolean,
    val amountCents: Long = 0
)

@Serializable
data class Bid(
    val id: String,
    val bidderId: String,
    val bidderName: String,
    val amountCents: Long,
    val createdAt: Long
)

@Serializable
data class BidRequest(val amountCents: Long)

@Serializable
data class Offer(
    val id: String,
    val productId: String,
    val productName: String,
    val productImageUrl: String? = null,
    val buyerId: String,
    val buyerName: String,
    val sellerId: String,
    val amountCents: Long,
    val message: String = "",
    val status: String = OfferStatus.PENDING,
    val createdAt: Long = 0
)

@Serializable
data class OfferRequest(val amountCents: Long, val message: String = "")

@Serializable
data class RespondRequest(val accept: Boolean)

@Serializable
data class ReportRequest(val reason: String)

// ---------- Chat ----------

@Serializable
data class ChatSummary(
    val id: String,
    val otherUser: UserProfile,
    val productId: String? = null,
    val productName: String? = null,
    val productImageUrl: String? = null,
    val lastMessage: String = "",
    val lastActivity: Long = 0,
    val unreadCount: Int = 0
)

@Serializable
data class OpenChatRequest(val recipientId: String, val productId: String? = null)

@Serializable
data class ChatMessage(
    val id: String,
    val chatId: String,
    val senderId: String,
    val type: String = MessageType.TEXT,
    val text: String = "",
    val imageUrl: String? = null,
    val videoUrl: String? = null,
    val location: GeoLocation? = null,
    val createdAt: Long = 0
)

@Serializable
data class SendMessageRequest(
    val type: String = MessageType.TEXT,
    val text: String = "",
    val imageUrl: String? = null,
    val videoUrl: String? = null,
    val location: GeoLocation? = null
)

// ---------- Swaps ----------

@Serializable
data class Swap(
    val id: String,
    val proposerId: String,
    val proposerName: String,
    val proposerProductId: String,
    val proposerProductName: String,
    val proposerProductImageUrl: String? = null,
    val targetId: String,
    val targetName: String,
    val targetProductId: String,
    val targetProductName: String,
    val targetProductImageUrl: String? = null,
    val cashTopUpCents: Long? = null,
    val status: String = OfferStatus.PENDING,
    val createdAt: Long = 0
)

@Serializable
data class ProposeSwapRequest(
    val targetProductId: String,
    val offeredProductId: String,
    val cashTopUpCents: Long? = null
)

// ---------- Saved searches, reviews, notifications ----------

@Serializable
data class SavedSearch(
    val id: String,
    val criteria: SearchCriteria,
    val createdAt: Long = 0
)

@Serializable
data class Review(
    val id: String,
    val sellerId: String,
    val reviewerId: String,
    val reviewerName: String,
    val reviewerPicUrl: String? = null,
    val rating: Int,
    val comment: String = "",
    val createdAt: Long = 0
)

@Serializable
data class ReviewRequest(val rating: Int, val comment: String = "")

@Serializable
data class AppNotification(
    val id: String,
    val title: String,
    val body: String,
    val type: String,
    val data: Map<String, String> = emptyMap(),
    val isRead: Boolean = false,
    val createdAt: Long = 0
)

@Serializable
data class Counts(val unreadNotifications: Int = 0, val unreadChats: Int = 0)

@Serializable
data class ListingAnalytics(
    val productId: String,
    val name: String,
    val imageUrl: String? = null,
    val status: String,
    val viewCount: Int,
    val offerCount: Int,
    val wishlistCount: Int,
    val chatCount: Int,
    val createdAt: Long
)

// ---------- Config, fees, payments ----------

@Serializable
data class FeeConfig(
    val listingFeeCents: Long = 0,
    val bumpFeeCents: Long = 0,
    val featureFeeCents: Long = 0
)

@Serializable
data class AppConfig(
    val fees: FeeConfig = FeeConfig(),
    val currency: String = "USD",
    val paymentsEnabled: Boolean = false,
    val pushEnabled: Boolean = false,
    val passwordResetEnabled: Boolean = false,
    val listingDays: Int = 30,
    val maxImageBytes: Long = 5L * 1024 * 1024,
    val maxVideoBytes: Long = 25L * 1024 * 1024,
    val categories: List<String> = Catalog.categories,
    val conditions: List<String> = Catalog.conditions
)

@Serializable
data class CheckoutRequest(val productId: String, val purpose: String)

@Serializable
data class CheckoutResponse(
    /** True when nothing had to be paid and the change is already applied. */
    val free: Boolean,
    val paymentId: String? = null,
    /** Stripe Checkout page to open in the browser when a payment is needed. */
    val checkoutUrl: String? = null,
    val amountCents: Long = 0
)

@Serializable
data class PaymentStatus(
    val paymentId: String,
    val productId: String,
    val purpose: String,
    val amountCents: Long,
    /** pending, paid, failed */
    val status: String
)

@Serializable
data class UploadResponse(val url: String)

// ---------- Admin ----------

@Serializable
data class AdminStats(
    val users: Int,
    val activeListings: Int,
    val soldListings: Int,
    val pendingReports: Int,
    val pendingVerifications: Int
)

@Serializable
data class Report(
    val id: String,
    val productId: String,
    val productName: String,
    val reporterId: String,
    val reporterName: String,
    val reason: String,
    val status: String,
    val createdAt: Long
)

@Serializable
data class VerificationRequest(
    val userId: String,
    val displayName: String,
    val email: String,
    val profilePicUrl: String? = null,
    val activeListingCount: Int = 0,
    val createdAt: Long = 0
)

// ---------- Assistant (free, rule-based help bot) ----------

@Serializable
data class AssistantRequest(val message: String)

@Serializable
data class AssistantReply(
    val reply: String,
    val search: SearchCriteria? = null,
    val products: List<Product> = emptyList()
)
