package com.gari.yahdsell2.ui.navigation

import android.net.Uri
import com.gari.yahdsell2.shared.api.ApiJson
import com.gari.yahdsell2.shared.model.SearchCriteria

/** Every screen in the app and how to build its address. */
object Routes {
    const val HOME = "home"
    const val MAP = "map"
    const val CHATS = "chats"
    const val PROFILE = "profile"

    const val LOGIN = "login"
    const val FORGOT = "forgot"
    const val SELL = "sell?productId={productId}"
    const val PRODUCT = "product/{id}"
    const val USER = "user/{id}"
    const val CHAT = "chat/{id}"
    const val SWAP_PROPOSE = "swap/{productId}"
    const val OFFERS = "offers"
    const val SWAPS = "swaps"
    const val NOTIFICATIONS = "notifications"
    const val SAVED = "saved"
    const val WISHLIST = "wishlist"
    const val ANALYTICS = "analytics"
    const val ADMIN = "admin"
    const val ASSISTANT = "assistant"
    const val SETTINGS = "settings"
    const val EDIT_PROFILE = "editProfile"
    const val NEAR_ME = "nearMe"
    const val SEARCH = "search?c={c}"

    fun sell(productId: String? = null) = if (productId == null) "sell" else "sell?productId=$productId"
    fun product(id: String) = "product/$id"
    fun user(id: String) = "user/$id"
    fun chat(id: String) = "chat/$id"
    fun proposeSwap(productId: String) = "swap/$productId"
    fun search(criteria: SearchCriteria) = "search?c=${Uri.encode(ApiJson.encodeToString(SearchCriteria.serializer(), criteria))}"

    val tabs = listOf(HOME, MAP, CHATS, PROFILE)

    /** Screens a guest may open without signing in. */
    private val open = setOf(HOME, MAP, LOGIN, FORGOT, PRODUCT, USER, NEAR_ME, ASSISTANT, SEARCH)
    fun needsSignIn(route: String?) = route != null && route !in open
}
