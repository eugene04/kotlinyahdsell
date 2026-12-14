package com.gari.yahdsell2.ui.screens.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gari.yahdsell2.data.Session
import com.gari.yahdsell2.shared.api.YahdApi
import com.gari.yahdsell2.shared.model.Product
import com.gari.yahdsell2.shared.model.ProductQuery
import com.gari.yahdsell2.shared.model.Review
import com.gari.yahdsell2.shared.model.UserProfile
import com.gari.yahdsell2.ui.BaseViewModel
import com.gari.yahdsell2.ui.Format
import com.gari.yahdsell2.ui.UiEvent
import com.gari.yahdsell2.ui.components.Avatar
import com.gari.yahdsell2.ui.components.ErrorState
import com.gari.yahdsell2.ui.components.LoadingBox
import com.gari.yahdsell2.ui.components.MessagesEffect
import com.gari.yahdsell2.ui.components.ProductGrid
import com.gari.yahdsell2.ui.components.RatingRow
import com.gari.yahdsell2.ui.components.ScreenScaffold
import com.gari.yahdsell2.ui.components.StarPicker
import com.gari.yahdsell2.ui.components.VerifiedBadge
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject

data class UserProfileState(
    val profile: UserProfile? = null,
    val listings: List<Product> = emptyList(),
    val reviews: List<Review> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    val busy: Boolean = false
)

@HiltViewModel
class UserProfileViewModel @Inject constructor(
    private val api: YahdApi,
    private val session: Session,
    savedState: SavedStateHandle
) : BaseViewModel() {
    val userId: String = checkNotNull(savedState["id"])
    private val _state = MutableStateFlow(UserProfileState())
    val state: StateFlow<UserProfileState> = _state.asStateFlow()
    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 2)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    val isMe: Boolean get() = session.user.value?.id == userId
    val signedIn: Boolean get() = session.user.value != null

    init { load() }

    fun load() {
        _state.update { it.copy(loading = it.profile == null, error = null) }
        launchSafely(onError = { msg -> _state.update { it.copy(error = msg) } }, finally = { _state.update { it.copy(loading = false) } }) {
            val profile = api.user(userId)
            val listings = api.products(ProductQuery(sellerId = userId, includeInactive = isMe, pageSize = 50)).items
            val reviews = api.reviews(userId)
            _state.update { it.copy(profile = profile, listings = listings, reviews = reviews) }
        }
    }

    private fun act(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        launchSafely(finally = { _state.update { it.copy(busy = false) } }) { block() }
    }

    fun toggleFollow() = act {
        val p = _state.value.profile ?: return@act
        if (p.isFollowing) api.unfollow(userId) else api.follow(userId)
        _state.update { it.copy(profile = api.user(userId)) }
    }

    fun message() = act {
        val chat = api.openChat(userId)
        _events.emit(UiEvent.OpenChat(chat.id))
    }

    fun review(rating: Int, comment: String) = act {
        api.postReview(userId, rating, comment)
        _state.update { it.copy(reviews = api.reviews(userId), profile = api.user(userId)) }
        say("Thanks for your review.")
    }
}

@Composable
fun UserProfileScreen(
    onBack: () -> Unit,
    onProduct: (String) -> Unit,
    onOpenChat: (String) -> Unit,
    onSignIn: () -> Unit,
    viewModel: UserProfileViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessagesEffect(viewModel.messages, snackbar)
    LaunchedEffect(viewModel) { viewModel.events.collect { if (it is UiEvent.OpenChat) onOpenChat(it.chatId) } }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var reviewing by remember { mutableStateOf(false) }
    val profile = state.profile

    ScreenScaffold(title = profile?.displayName ?: "Profile", onBack = onBack, snackbar = snackbar) { padding ->
        when {
            state.loading -> LoadingBox(Modifier.padding(padding).fillMaxSize())
            profile == null -> ErrorState(state.error ?: "This profile isn't available.", viewModel::load, Modifier.padding(padding).fillMaxSize())
            else -> ProductGrid(
                products = if (tab == 0) state.listings else emptyList(),
                onClick = { onProduct(it.id) },
                modifier = Modifier.padding(padding).fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                header = {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Avatar(profile.profilePicUrl, profile.displayName, 72.dp)
                                Spacer(Modifier.width(16.dp))
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(profile.displayName, style = MaterialTheme.typography.titleLarge)
                                        if (profile.isVerified) { Spacer(Modifier.width(6.dp)); VerifiedBadge(20.dp) }
                                    }
                                    RatingRow(profile.averageRating, profile.ratingCount)
                                    Text(
                                        "${profile.followerCount} followers · ${profile.activeListingCount} for sale · joined ${Format.timeAgo(profile.createdAt)}",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                            if (profile.bio.isNotBlank()) Text(profile.bio, style = MaterialTheme.typography.bodyMedium)
                            if (!viewModel.isMe) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { if (viewModel.signedIn) viewModel.toggleFollow() else onSignIn() },
                                    enabled = !state.busy, modifier = Modifier.weight(1f)
                                ) { Text(if (profile.isFollowing) "Following" else "Follow") }
                                Button(onClick = { if (viewModel.signedIn) viewModel.message() else onSignIn() }, enabled = !state.busy, modifier = Modifier.weight(1f)) { Text("Message") }
                            }
                            TabRow(selectedTabIndex = tab) {
                                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(if (viewModel.isMe) "My listings (${state.listings.size})" else "Listings (${state.listings.size})") })
                                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Reviews (${state.reviews.size})") })
                            }
                        }
                    }
                    if (tab == 0 && state.listings.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                        Text("No listings yet.", modifier = Modifier.padding(24.dp))
                    }
                    if (tab == 1) {
                        if (!viewModel.isMe && viewModel.signedIn) item(span = { GridItemSpan(maxLineSpan) }) {
                            TextButton(onClick = { reviewing = true }) { Text("Write a review") }
                        }
                        if (state.reviews.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                            Text("No reviews yet.", modifier = Modifier.padding(24.dp))
                        }
                        state.reviews.forEach { r ->
                            item(key = "review-${r.id}", span = { GridItemSpan(maxLineSpan) }) { ReviewRow(r) }
                        }
                    }
                }
            )
        }
    }
    if (reviewing) ReviewDialog(onSend = viewModel::review, onDismiss = { reviewing = false })
}

@Composable
private fun ReviewRow(r: Review) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(r.reviewerPicUrl, r.reviewerName, 32.dp)
            Spacer(Modifier.width(8.dp))
            Text(r.reviewerName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text("★".repeat(r.rating) + "☆".repeat(5 - r.rating), color = MaterialTheme.colorScheme.primary)
        }
        if (r.comment.isNotBlank()) Text(r.comment, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
        Text(Format.timeAgo(r.createdAt), style = MaterialTheme.typography.bodySmall)
        HorizontalDivider(Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun ReviewDialog(onSend: (Int, String) -> Unit, onDismiss: () -> Unit) {
    var rating by remember { mutableIntStateOf(5) }
    var comment by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Review this seller") },
        text = {
            Column {
                Text("You can review someone after you've traded or chatted about a listing.", style = MaterialTheme.typography.bodySmall)
                StarPicker(rating) { rating = it }
                OutlinedTextField(value = comment, onValueChange = { comment = it.take(1000) }, label = { Text("Comment (optional)") })
            }
        },
        confirmButton = { TextButton(onClick = { onDismiss(); onSend(rating, comment.trim()) }) { Text("Post review") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
