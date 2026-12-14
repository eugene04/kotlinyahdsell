package com.gari.yahdsell2.ui.screens.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gari.yahdsell2.data.Session
import com.gari.yahdsell2.shared.api.YahdApi
import com.gari.yahdsell2.ui.BaseViewModel
import com.gari.yahdsell2.ui.components.Avatar
import com.gari.yahdsell2.ui.components.ConfirmDialog
import com.gari.yahdsell2.ui.components.EmptyState
import com.gari.yahdsell2.ui.components.MessagesEffect
import com.gari.yahdsell2.ui.components.RatingRow
import com.gari.yahdsell2.ui.components.ScreenScaffold
import com.gari.yahdsell2.ui.components.VerifiedBadge
import com.gari.yahdsell2.ui.navigation.Routes
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class ProfileViewModel @Inject constructor(private val session: Session, private val api: YahdApi) : BaseViewModel() {
    val user = session.user
    val counts = session.counts

    fun refresh() = launchSafely { session.refresh(); session.refreshCounts() }

    fun requestVerification() = launchSafely {
        api.requestVerification()
        session.refresh()
        say("Request sent. An admin will review your profile.")
    }

    fun logout() = session.logout()
}

@Composable
fun ProfileScreen(
    onSignIn: () -> Unit,
    onEditProfile: () -> Unit,
    onMyListings: (String) -> Unit,
    onOpen: (String) -> Unit,
    viewModel: ProfileViewModel = hiltViewModel()
) {
    val user by viewModel.user.collectAsStateWithLifecycle()
    val counts by viewModel.counts.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessagesEffect(viewModel.messages, snackbar)
    var confirmLogout by remember { mutableStateOf(false) }

    ScreenScaffold(title = "Profile", onBack = null, snackbar = snackbar) { padding ->
        val me = user
        if (me == null) {
            EmptyState(
                "You're browsing as a guest", "Sign in to sell, chat, make offers and save items.",
                icon = Icons.Filled.Person, actionLabel = "Sign in or create account", onAction = onSignIn,
                modifier = Modifier.padding(padding).fillMaxSize()
            )
            return@ScreenScaffold
        }
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(me.profilePicUrl, me.displayName, 72.dp)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(me.displayName, style = MaterialTheme.typography.titleLarge)
                        if (me.isVerified) { Spacer(Modifier.width(6.dp)); VerifiedBadge(20.dp) }
                    }
                    Text(me.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    RatingRow(me.averageRating, me.ratingCount)
                }
            }
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onEditProfile, modifier = Modifier.weight(1f)) { Text("Edit profile") }
                Button(onClick = { onMyListings(me.id) }, modifier = Modifier.weight(1f)) { Text("My listings") }
            }
            if (!me.isVerified) {
                ListItem(
                    headlineContent = { Text(if (me.verificationRequested) "Verification requested" else "Get verified") },
                    supportingContent = { Text(if (me.verificationRequested) "An admin will review your profile." else "A badge on your profile helps buyers trust you.") },
                    leadingContent = { Icon(Icons.Filled.Verified, null) },
                    modifier = if (me.verificationRequested) Modifier else Modifier.clickable { viewModel.requestVerification() }
                )
            }
            Spacer(Modifier.height(8.dp))
            HorizontalDivider()
            MenuRow(Icons.Filled.Notifications, "Notifications", if (counts.unreadNotifications > 0) "${counts.unreadNotifications} new" else null) { onOpen(Routes.NOTIFICATIONS) }
            MenuRow(Icons.Filled.LocalOffer, "Offers", null) { onOpen(Routes.OFFERS) }
            MenuRow(Icons.Filled.SwapHoriz, "Swaps", null) { onOpen(Routes.SWAPS) }
            MenuRow(Icons.Filled.Favorite, "Wishlist", null) { onOpen(Routes.WISHLIST) }
            MenuRow(Icons.Filled.Bookmark, "Saved searches", null) { onOpen(Routes.SAVED) }
            MenuRow(Icons.Filled.BarChart, "Listing stats", null) { onOpen(Routes.ANALYTICS) }
            if (me.isAdmin) MenuRow(Icons.Filled.AdminPanelSettings, "Admin", null) { onOpen(Routes.ADMIN) }
            MenuRow(Icons.Filled.Settings, "Settings", null) { onOpen(Routes.SETTINGS) }
            MenuRow(Icons.AutoMirrored.Filled.Logout, "Sign out", null) { confirmLogout = true }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (confirmLogout) ConfirmDialog("Sign out?", "You can sign back in any time.", "Sign out", onConfirm = viewModel::logout, onDismiss = { confirmLogout = false })
}

@Composable
private fun MenuRow(icon: ImageVector, title: String, trailing: String?, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        leadingContent = { Icon(icon, null) },
        trailingContent = trailing?.let { t -> { Text(t, color = MaterialTheme.colorScheme.primary) } },
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    )
}
