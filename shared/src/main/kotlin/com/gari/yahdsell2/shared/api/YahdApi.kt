package com.gari.yahdsell2.shared.api

import com.gari.yahdsell2.shared.model.*
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.formData
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.post
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.isSuccess
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.io.readByteArray
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

/** Keeps the sign-in token between app launches. */
interface TokenStore {
    var token: String?
}

class InMemoryTokenStore(override var token: String? = null) : TokenStore

/** A request the server refused. [status] is the HTTP status code (0 when offline). */
class ApiException(val status: Int, message: String, cause: Throwable? = null) : Exception(message, cause) {
    val isUnauthorized: Boolean get() = status == 401
}

val ApiJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
    isLenient = true
}

/**
 * The one client the Android app uses to talk to the YahdSell server.
 * It replaces the Firebase Firestore, Storage and Functions calls.
 */
class YahdApi(
    baseUrl: String,
    engine: HttpClientEngine,
    private val tokenStore: TokenStore
) {
    private val root = baseUrl.trimEnd('/') + "/"

    /** Called when the server says the saved token is no longer valid. */
    var onUnauthorized: (() -> Unit)? = null

    val http = HttpClient(engine) {
        expectSuccess = false
        install(ContentNegotiation) { json(ApiJson) }
        install(HttpTimeout) {
            // The free server can take up to a minute to wake up after it sleeps.
            requestTimeoutMillis = 90_000
            connectTimeoutMillis = 60_000
            socketTimeoutMillis = 90_000
        }
        defaultRequest { url(root) }
    }

    val isSignedIn: Boolean get() = !tokenStore.token.isNullOrBlank()

    private suspend fun send(
        method: HttpMethod,
        path: String,
        block: HttpRequestBuilder.() -> Unit = {}
    ): HttpResponse {
        val response = try {
            http.request(path.trimStart('/')) {
                this.method = method
                tokenStore.token?.let { bearerAuth(it) }
                block()
            }
        } catch (e: ApiException) {
            throw e
        } catch (e: Exception) {
            throw ApiException(0, "Can't reach YahdSell right now. Check your connection and try again.", e)
        }
        if (!response.status.isSuccess()) {
            val text = runCatching { response.bodyAsText() }.getOrDefault("")
            val message = runCatching { ApiJson.decodeFromString(ErrorResponse.serializer(), text).error }
                .getOrNull() ?: "Something went wrong (${response.status.value})."
            if (response.status.value == 401 && tokenStore.token != null) {
                tokenStore.token = null
                onUnauthorized?.invoke()
            }
            throw ApiException(response.status.value, message)
        }
        return response
    }

    private suspend inline fun <reified T> get(path: String, noinline block: HttpRequestBuilder.() -> Unit = {}): T =
        send(HttpMethod.Get, path, block).body()

    private suspend inline fun <reified T> post(path: String, body: Any? = null): T =
        send(HttpMethod.Post, path) {
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        }.body()

    private suspend inline fun <reified T> put(path: String, body: Any? = null): T =
        send(HttpMethod.Put, path) {
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        }.body()

    private suspend fun postUnit(path: String, body: Any? = null) {
        send(HttpMethod.Post, path) {
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        }
    }

    private suspend fun putUnit(path: String, body: Any? = null) {
        send(HttpMethod.Put, path) {
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        }
    }

    private suspend fun delete(path: String) {
        send(HttpMethod.Delete, path)
    }

    // ---------- Config ----------

    suspend fun config(): AppConfig = get("config")
    suspend fun health(): Map<String, String> = get("health")

    // ---------- Auth ----------

    suspend fun register(email: String, password: String, displayName: String): Me {
        val res: AuthResponse = post("auth/register", RegisterRequest(email.trim(), password, displayName.trim()))
        tokenStore.token = res.token
        return res.user
    }

    suspend fun login(email: String, password: String): Me {
        val res: AuthResponse = post("auth/login", LoginRequest(email.trim(), password))
        tokenStore.token = res.token
        return res.user
    }

    fun logout() {
        tokenStore.token = null
    }

    suspend fun forgotPassword(email: String) = postUnit("auth/forgot", ForgotPasswordRequest(email.trim()))

    suspend fun resetPassword(email: String, code: String, newPassword: String) =
        postUnit("auth/reset", ResetPasswordRequest(email.trim(), code.trim(), newPassword))

    /** Changes the password. Other phones are signed out; this one keeps working with a fresh token. */
    suspend fun changePassword(current: String, new: String): Me {
        val res: AuthResponse = post("me/password", ChangePasswordRequest(current, new))
        tokenStore.token = res.token
        return res.user
    }

    suspend fun me(): Me = get("me")
    suspend fun updateMe(request: UpdateProfileRequest): Me = put("me", request)
    suspend fun deleteAccount() {
        delete("me")
        tokenStore.token = null
    }
    suspend fun counts(): Counts = get("me/counts")
    suspend fun registerPushToken(token: String) = postUnit("me/push-tokens", PushTokenRequest(token))
    suspend fun unregisterPushToken(token: String) = postUnit("me/push-tokens/remove", PushTokenRequest(token))
    suspend fun requestVerification() = postUnit("me/verification-request")

    // ---------- Users ----------

    suspend fun user(id: String): UserProfile = get("users/$id")
    suspend fun follow(id: String) = postUnit("users/$id/follow")
    suspend fun unfollow(id: String) = delete("users/$id/follow")
    suspend fun reviews(sellerId: String): List<Review> = get("users/$sellerId/reviews")
    suspend fun postReview(sellerId: String, rating: Int, comment: String): Review =
        post("users/$sellerId/reviews", ReviewRequest(rating, comment))

    // ---------- Uploads ----------

    /** Uploads a photo or video and returns its public web address. [kind] is "image" or "video". */
    suspend fun upload(bytes: ByteArray, fileName: String, contentType: String, kind: String): String {
        val response = try {
            val form = MultiPartFormDataContent(formData {
                append("kind", kind)
                append("file", bytes, Headers.build {
                    append(HttpHeaders.ContentType, contentType)
                    append(HttpHeaders.ContentDisposition, "filename=\"$fileName\"")
                })
            })
            // Sent as one finished block with a known length rather than streamed, so the
            // server always gets the whole upload and a rejected file can't cut the stream.
            val body = coroutineScope {
                val channel = ByteChannel()
                launch {
                    form.writeTo(channel)
                    channel.flushAndClose()
                }
                channel.readRemaining().readByteArray()
            }
            http.post("uploads") {
                tokenStore.token?.let { bearerAuth(it) }
                setBody(ByteArrayContent(body, form.contentType))
            }
        } catch (e: Exception) {
            throw ApiException(0, "Upload failed. Check your connection and try again.", e)
        }
        if (!response.status.isSuccess()) {
            val text = runCatching { response.bodyAsText() }.getOrDefault("")
            val message = runCatching { ApiJson.decodeFromString(ErrorResponse.serializer(), text).error }
                .getOrNull() ?: "Upload failed (${response.status.value})."
            throw ApiException(response.status.value, message)
        }
        return response.body<UploadResponse>().url
    }

    // ---------- Listings ----------

    suspend fun products(query: ProductQuery): ProductPage = get("products") {
        val c = query.criteria
        c.query?.takeIf { it.isNotBlank() }?.let { parameter("q", it) }
        c.category?.let { parameter("category", it) }
        c.condition?.let { parameter("condition", it) }
        c.minPriceCents?.let { parameter("minPrice", it) }
        c.maxPriceCents?.let { parameter("maxPrice", it) }
        query.near?.let { parameter("lat", it.lat); parameter("lng", it.lng) }
        query.radiusKm?.let { parameter("radiusKm", it) }
        query.bounds?.takeIf { it.size == 4 }?.let { parameter("bounds", it.joinToString(",")) }
        query.sellerId?.let { parameter("sellerId", it) }
        if (query.includeInactive) parameter("includeInactive", true)
        parameter("sort", query.sort)
        parameter("page", query.page)
        parameter("pageSize", query.pageSize)
    }

    suspend fun product(id: String): Product = get("products/$id")
    suspend fun createProduct(request: CreateProductRequest): CreateProductResponse = post("products", request)
    suspend fun updateProduct(id: String, request: UpdateProductRequest): Product = put("products/$id", request)
    suspend fun markSold(id: String): Product = post("products/$id/sold")
    suspend fun relist(id: String): CreateProductResponse = post("products/$id/relist")
    suspend fun deleteProduct(id: String) = delete("products/$id")
    suspend fun reportProduct(id: String, reason: String) = postUnit("products/$id/report", ReportRequest(reason))

    suspend fun bids(productId: String): List<Bid> = get("products/$productId/bids")
    suspend fun placeBid(productId: String, amountCents: Long): Product =
        post("products/$productId/bids", BidRequest(amountCents))

    suspend fun offersForProduct(productId: String): List<Offer> = get("products/$productId/offers")
    suspend fun makeOffer(productId: String, amountCents: Long, message: String): Offer =
        post("products/$productId/offers", OfferRequest(amountCents, message))
    suspend fun myOffers(role: String): List<Offer> = get("offers") { parameter("role", role) }
    suspend fun respondToOffer(offerId: String, accept: Boolean): Offer =
        post("offers/$offerId/respond", RespondRequest(accept))
    suspend fun withdrawOffer(offerId: String) = postUnit("offers/$offerId/withdraw")

    // ---------- Wishlist & saved searches ----------

    suspend fun wishlist(): List<Product> = get("me/wishlist")
    suspend fun addToWishlist(productId: String) = putUnit("me/wishlist/$productId")
    suspend fun removeFromWishlist(productId: String) = delete("me/wishlist/$productId")

    suspend fun savedSearches(): List<SavedSearch> = get("me/saved-searches")
    suspend fun saveSearch(criteria: SearchCriteria): SavedSearch = post("me/saved-searches", criteria)
    suspend fun deleteSavedSearch(id: String) = delete("me/saved-searches/$id")

    // ---------- Chat ----------

    suspend fun chats(): List<ChatSummary> = get("chats")
    suspend fun openChat(recipientId: String, productId: String? = null): ChatSummary =
        post("chats", OpenChatRequest(recipientId, productId))
    suspend fun chat(chatId: String): ChatSummary = get("chats/$chatId")
    suspend fun messages(chatId: String, afterMillis: Long? = null): List<ChatMessage> =
        get("chats/$chatId/messages") { afterMillis?.let { parameter("after", it) } }
    suspend fun sendMessage(chatId: String, request: SendMessageRequest): ChatMessage =
        post("chats/$chatId/messages", request)
    suspend fun markChatRead(chatId: String) = postUnit("chats/$chatId/read")

    // ---------- Swaps ----------

    suspend fun swaps(): List<Swap> = get("swaps")
    suspend fun proposeSwap(request: ProposeSwapRequest): Swap = post("swaps", request)
    suspend fun respondToSwap(swapId: String, accept: Boolean): Swap =
        post("swaps/$swapId/respond", RespondRequest(accept))

    // ---------- Notifications ----------

    suspend fun notifications(): List<AppNotification> = get("notifications")
    suspend fun markNotificationRead(id: String) = postUnit("notifications/$id/read")
    suspend fun markAllNotificationsRead() = postUnit("notifications/read-all")
    suspend fun clearNotifications() = delete("notifications")

    // ---------- Analytics ----------

    suspend fun myAnalytics(): List<ListingAnalytics> = get("me/analytics")

    // ---------- Payments ----------

    suspend fun checkout(productId: String, purpose: String): CheckoutResponse =
        post("payments/checkout", CheckoutRequest(productId, purpose))
    suspend fun paymentStatus(paymentId: String): PaymentStatus = get("payments/$paymentId")

    // ---------- Assistant ----------

    suspend fun askAssistant(message: String): AssistantReply = post("assistant", AssistantRequest(message))

    // ---------- Admin ----------

    suspend fun adminStats(): AdminStats = get("admin/stats")
    suspend fun verificationRequests(): List<VerificationRequest> = get("admin/verification-requests")
    suspend fun decideVerification(userId: String, approve: Boolean) =
        postUnit("admin/users/$userId/verification", RespondRequest(approve))
    suspend fun updateFees(fees: FeeConfig): FeeConfig = put("admin/fees", fees)
    suspend fun reports(): List<Report> = get("admin/reports")
    suspend fun resolveReport(reportId: String, removeListing: Boolean) =
        postUnit("admin/reports/$reportId/resolve", RespondRequest(removeListing))
}
