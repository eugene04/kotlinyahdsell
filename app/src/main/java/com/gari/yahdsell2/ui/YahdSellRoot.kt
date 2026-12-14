package com.gari.yahdsell2.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.gari.yahdsell2.data.DeepLinks
import com.gari.yahdsell2.data.Prefs
import com.gari.yahdsell2.data.Session
import com.gari.yahdsell2.shared.api.YahdApi
import com.gari.yahdsell2.shared.model.PaymentPurpose
import com.gari.yahdsell2.ui.navigation.Routes
import com.gari.yahdsell2.ui.screens.activity.AnalyticsScreen
import com.gari.yahdsell2.ui.screens.activity.NotificationsScreen
import com.gari.yahdsell2.ui.screens.activity.OffersScreen
import com.gari.yahdsell2.ui.screens.activity.SavedSearchesScreen
import com.gari.yahdsell2.ui.screens.activity.SwapsScreen
import com.gari.yahdsell2.ui.screens.activity.WishlistScreen
import com.gari.yahdsell2.ui.screens.admin.AdminScreen
import com.gari.yahdsell2.ui.screens.assistant.AssistantScreen
import com.gari.yahdsell2.ui.screens.auth.ForgotPasswordScreen
import com.gari.yahdsell2.ui.screens.auth.LoginScreen
import com.gari.yahdsell2.ui.screens.chat.ChatListScreen
import com.gari.yahdsell2.ui.screens.chat.ChatScreen
import com.gari.yahdsell2.ui.screens.home.BrowseScreen
import com.gari.yahdsell2.ui.screens.map.MapScreen
import com.gari.yahdsell2.ui.screens.map.NearMeScreen
import com.gari.yahdsell2.ui.screens.product.ProductDetailScreen
import com.gari.yahdsell2.ui.screens.product.ProposeSwapScreen
import com.gari.yahdsell2.ui.screens.profile.EditProfileScreen
import com.gari.yahdsell2.ui.screens.profile.ProfileScreen
import com.gari.yahdsell2.ui.screens.profile.SettingsScreen
import com.gari.yahdsell2.ui.screens.profile.UserProfileScreen
import com.gari.yahdsell2.ui.screens.sell.SellScreen
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What the app knows about a payment the user just made on the payment page. */
sealed interface PaymentUi {
    data object Checking : PaymentUi
    data class Paid(val message: String, val productId: String) : PaymentUi
    data class NotYet(val message: String) : PaymentUi
}

@HiltViewModel
class RootViewModel @Inject constructor(
    val session: Session,
    val deepLinks: DeepLinks,
    private val api: YahdApi,
    private val prefs: Prefs
) : ViewModel() {
    private val _payment = MutableStateFlow<PaymentUi?>(null)
    val payment: StateFlow<PaymentUi?> = _payment.asStateFlow()
    private val _showWelcome = MutableStateFlow(!prefs.welcomeSeen)
    val showWelcome: StateFlow<Boolean> = _showWelcome.asStateFlow()

    init {
        viewModelScope.launch {
            deepLinks.payment.collect { id -> if (id != null) checkPayment(id) }
        }
    }

    suspend fun pollCounts() = session.refreshCounts()

    fun dismissWelcome() {
        prefs.welcomeSeen = true
        _showWelcome.value = false
    }

    /** Stripe tells the server about a payment a few seconds after the user pays, so ask a few times. */
    private suspend fun checkPayment(id: String) {
        deepLinks.consumePayment()
        _payment.value = PaymentUi.Checking
        repeat(15) {
            val status = runCatching { api.paymentStatus(id) }.getOrNull()
            when (status?.status) {
                "paid" -> {
                    val what = when (status.purpose) {
                        PaymentPurpose.BUMP -> "Your listing is at the top again."
                        PaymentPurpose.FEATURE -> "Your listing is featured."
                        else -> "Your listing is live."
                    }
                    _payment.value = PaymentUi.Paid("Payment received. $what", status.productId)
                    return
                }
                "failed" -> {
                    _payment.value = PaymentUi.NotYet("The payment didn't go through, so nothing was charged. You can try again from the listing.")
                    return
                }
            }
            delay(2_000)
        }
        _payment.value = PaymentUi.NotYet("We haven't heard back about the payment yet. If you paid, the listing will update in a few minutes.")
    }

    fun dismissPayment() { _payment.value = null }
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab(Routes.HOME, "Home", Icons.Filled.Home),
    Tab(Routes.MAP, "Map", Icons.Filled.Map),
    Tab(Routes.CHATS, "Chats", Icons.AutoMirrored.Filled.Chat),
    Tab(Routes.PROFILE, "Profile", Icons.Filled.Person)
)

private fun NavHostController.openTab(route: String) = navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

@Composable
fun YahdSellRoot(viewModel: RootViewModel = hiltViewModel()) {
    val nav = rememberNavController()
    val user by viewModel.session.user.collectAsStateWithLifecycle()
    val counts by viewModel.session.counts.collectAsStateWithLifecycle()
    val pending by viewModel.deepLinks.pending.collectAsStateWithLifecycle()
    val payment by viewModel.payment.collectAsStateWithLifecycle()
    val showWelcome by viewModel.showWelcome.collectAsStateWithLifecycle()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val signedIn = user != null
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    // Keep the unread badges fresh while the app is open.
    LaunchedEffect(lifecycle, signedIn) {
        if (!signedIn) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                viewModel.pollCounts()
                delay(20_000)
            }
        }
    }

    // Open the screen for a tapped notification.
    LaunchedEffect(pending, signedIn) {
        val target = pending ?: return@LaunchedEffect
        if (!signedIn) {
            nav.navigate(Routes.LOGIN)
            return@LaunchedEffect
        }
        viewModel.deepLinks.consume()
        when (target) {
            is DeepLinks.Target.Chat -> nav.navigate(Routes.chat(target.chatId))
            is DeepLinks.Target.Product -> nav.navigate(Routes.product(target.productId))
            is DeepLinks.Target.User -> nav.navigate(Routes.user(target.userId))
            DeepLinks.Target.Offers -> nav.navigate(Routes.OFFERS)
            DeepLinks.Target.Swaps -> nav.navigate(Routes.SWAPS)
            DeepLinks.Target.Notifications -> nav.navigate(Routes.NOTIFICATIONS)
            is DeepLinks.Target.Payment -> Unit
        }
    }

    // A screen that needs an account can't stay open after signing out.
    LaunchedEffect(signedIn, route) {
        if (!signedIn && Routes.needsSignIn(route) && route !in Routes.tabs) {
            nav.openTab(Routes.HOME)
        }
    }

    val signIn = { nav.navigate(Routes.LOGIN) }
    val openProduct = { id: String -> nav.navigate(Routes.product(id)) }
    val back: () -> Unit = { if (!nav.popBackStack()) nav.openTab(Routes.HOME) }

    Scaffold(
        bottomBar = {
            if (route in Routes.tabs) {
                NavigationBar {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            selected = route == tab.route,
                            onClick = { nav.openTab(tab.route) },
                            label = { Text(tab.label) },
                            icon = {
                                val badge = when (tab.route) {
                                    Routes.CHATS -> counts.unreadChats
                                    Routes.PROFILE -> counts.unreadNotifications
                                    else -> 0
                                }
                                BadgedBox(badge = { if (badge > 0) Badge { Text(if (badge > 99) "99+" else "$badge") } }) {
                                    Icon(tab.icon, contentDescription = tab.label)
                                }
                            }
                        )
                    }
                }
            }
        }
    ) { outer ->
        NavHost(
            navController = nav,
            startDestination = Routes.HOME,
            modifier = Modifier.padding(bottom = outer.calculateBottomPadding()).fillMaxSize()
        ) {
            composable(Routes.HOME) {
                BrowseScreen(
                    isHome = true, signedIn = signedIn, unreadNotifications = counts.unreadNotifications,
                    onProduct = { openProduct(it.id) },
                    onNotifications = { nav.navigate(Routes.NOTIFICATIONS) },
                    onAssistant = { nav.navigate(Routes.ASSISTANT) },
                    onSell = { nav.navigate(Routes.sell()) },
                    onSignIn = signIn
                )
            }
            composable(Routes.SEARCH, arguments = listOf(navArgument("c") { type = NavType.StringType; nullable = true; defaultValue = null })) {
                BrowseScreen(
                    isHome = false, signedIn = signedIn, unreadNotifications = 0,
                    onProduct = { openProduct(it.id) },
                    onNotifications = { nav.navigate(Routes.NOTIFICATIONS) },
                    onAssistant = { nav.navigate(Routes.ASSISTANT) },
                    onSell = { nav.navigate(Routes.sell()) },
                    onSignIn = signIn,
                    onBack = back
                )
            }
            composable(Routes.MAP) { MapScreen(onProduct = openProduct, onNearMe = { nav.navigate(Routes.NEAR_ME) }) }
            composable(Routes.NEAR_ME) { NearMeScreen(onBack = back, onProduct = openProduct) }
            composable(Routes.CHATS) {
                if (signedIn) ChatListScreen(onOpenChat = { nav.navigate(Routes.chat(it)) })
                else SignInPrompt("Sign in to chat with buyers and sellers.", signIn)
            }
            composable(Routes.PROFILE) {
                ProfileScreen(
                    onSignIn = signIn,
                    onEditProfile = { nav.navigate(Routes.EDIT_PROFILE) },
                    onMyListings = { nav.navigate(Routes.user(it)) },
                    onOpen = { nav.navigate(it) }
                )
            }
            composable(Routes.LOGIN) { LoginScreen(onDone = back, onForgot = { nav.navigate(Routes.FORGOT) }, onBack = back) }
            composable(Routes.FORGOT) {
                ForgotPasswordScreen(onDone = { nav.popBackStack(Routes.LOGIN, inclusive = true) }, onBack = back)
            }
            composable(Routes.SELL, arguments = listOf(navArgument("productId") { type = NavType.StringType; nullable = true; defaultValue = null })) {
                SellScreen(onBack = back, onCreated = { id ->
                    nav.navigate(Routes.product(id)) { popUpTo(Routes.SELL) { inclusive = true } }
                })
            }
            composable(Routes.PRODUCT, arguments = listOf(navArgument("id") { type = NavType.StringType })) {
                ProductDetailScreen(
                    onBack = back,
                    onOpenChat = { nav.navigate(Routes.chat(it)) },
                    onOpenUser = { nav.navigate(Routes.user(it)) },
                    onEdit = { nav.navigate(Routes.sell(it)) },
                    onProposeSwap = { nav.navigate(Routes.proposeSwap(it)) },
                    onSignIn = signIn
                )
            }
            composable(Routes.SWAP_PROPOSE, arguments = listOf(navArgument("productId") { type = NavType.StringType })) {
                ProposeSwapScreen(onBack = back, onSell = { nav.navigate(Routes.sell()) })
            }
            composable(Routes.USER, arguments = listOf(navArgument("id") { type = NavType.StringType })) {
                UserProfileScreen(onBack = back, onProduct = openProduct, onOpenChat = { nav.navigate(Routes.chat(it)) }, onSignIn = signIn)
            }
            composable(Routes.CHAT, arguments = listOf(navArgument("id") { type = NavType.StringType })) {
                ChatScreen(onBack = back, onOpenUser = { nav.navigate(Routes.user(it)) }, onOpenProduct = openProduct)
            }
            composable(Routes.OFFERS) { OffersScreen(onBack = back, onProduct = openProduct) }
            composable(Routes.SWAPS) { SwapsScreen(onBack = back, onProduct = openProduct) }
            composable(Routes.NOTIFICATIONS) { NotificationsScreen(onBack = back) }
            composable(Routes.SAVED) { SavedSearchesScreen(onBack = back, onRun = { nav.navigate(Routes.search(it)) }) }
            composable(Routes.WISHLIST) { WishlistScreen(onBack = back, onProduct = openProduct) }
            composable(Routes.ANALYTICS) { AnalyticsScreen(onBack = back, onProduct = openProduct) }
            composable(Routes.ADMIN) {
                if (user?.isAdmin == true) AdminScreen(onBack = back, onProduct = openProduct)
                else SignInPrompt("This page is for admins.", back)
            }
            composable(Routes.ASSISTANT) { AssistantScreen(onBack = back, onProduct = openProduct, onSeeAll = { nav.navigate(Routes.search(it)) }) }
            composable(Routes.SETTINGS) { SettingsScreen(onBack = back, onSignedOut = { nav.openTab(Routes.HOME) }) }
            composable(Routes.EDIT_PROFILE) { EditProfileScreen(onBack = back) }
        }
    }

    when (val p = payment) {
        PaymentUi.Checking -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Checking your payment") },
            text = { Column { CircularProgressIndicator() } },
            confirmButton = {}
        )
        is PaymentUi.Paid -> AlertDialog(
            onDismissRequest = viewModel::dismissPayment,
            title = { Text("Thank you") },
            text = { Text(p.message) },
            confirmButton = { TextButton(onClick = { viewModel.dismissPayment(); openProduct(p.productId) }) { Text("View listing") } },
            dismissButton = { TextButton(onClick = viewModel::dismissPayment) { Text("Close") } }
        )
        is PaymentUi.NotYet -> AlertDialog(
            onDismissRequest = viewModel::dismissPayment,
            title = { Text("Payment") },
            text = { Text(p.message) },
            confirmButton = { TextButton(onClick = viewModel::dismissPayment) { Text("OK") } }
        )
        null -> Unit
    }

    if (showWelcome) AlertDialog(
        onDismissRequest = viewModel::dismissWelcome,
        title = { Text("Welcome to YahdSell") },
        text = { Text("Buy, sell and swap with people near you. Browse freely; sign in when you want to list, chat or make an offer. Meet in a safe, public place when you trade.") },
        confirmButton = { TextButton(onClick = viewModel::dismissWelcome) { Text("Get started") } }
    )
}

@Composable
private fun SignInPrompt(message: String, onAction: () -> Unit) {
    com.gari.yahdsell2.ui.components.EmptyState(
        title = message, actionLabel = "Continue", onAction = onAction,
        icon = Icons.Filled.Person
    )
}
