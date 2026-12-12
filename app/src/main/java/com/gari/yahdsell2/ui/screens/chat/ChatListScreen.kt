package com.gari.yahdsell2.ui.screens.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material3.Badge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.gari.yahdsell2.data.Session
import com.gari.yahdsell2.shared.api.YahdApi
import com.gari.yahdsell2.shared.model.ChatSummary
import com.gari.yahdsell2.ui.BaseViewModel
import com.gari.yahdsell2.ui.Format
import com.gari.yahdsell2.ui.components.Avatar
import com.gari.yahdsell2.ui.components.EmptyState
import com.gari.yahdsell2.ui.components.ErrorState
import com.gari.yahdsell2.ui.components.LoadingBox
import com.gari.yahdsell2.ui.components.ScreenScaffold
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject

data class ChatListState(
    val chats: List<ChatSummary> = emptyList(),
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val error: String? = null
)

@HiltViewModel
class ChatListViewModel @Inject constructor(private val api: YahdApi, private val session: Session) : BaseViewModel() {
    private val _state = MutableStateFlow(ChatListState())
    val state: StateFlow<ChatListState> = _state.asStateFlow()

    fun refresh(pulled: Boolean = false) {
        if (pulled) _state.update { it.copy(refreshing = true) }
        launchSafely(
            onError = { msg -> _state.update { it.copy(error = msg) } },
            finally = { _state.update { it.copy(loading = false, refreshing = false) } }
        ) {
            val chats = api.chats()
            _state.update { it.copy(chats = chats, error = null) }
            session.refreshCounts()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatListScreen(onOpenChat: (String) -> Unit, viewModel: ChatListViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                viewModel.refresh()
                delay(10_000)
            }
        }
    }
    ScreenScaffold(title = "Chats", onBack = null) { padding ->
        PullToRefreshBox(isRefreshing = state.refreshing, onRefresh = { viewModel.refresh(pulled = true) }, modifier = Modifier.padding(padding).fillMaxSize()) {
            when {
                state.loading -> LoadingBox()
                state.error != null && state.chats.isEmpty() -> ErrorState(state.error!!, { viewModel.refresh() })
                state.chats.isEmpty() -> EmptyState("No chats yet", "Message a seller from any listing to start a chat.", icon = Icons.AutoMirrored.Filled.Chat)
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(state.chats, key = { it.id }) { c ->
                        ChatRow(c) { onOpenChat(c.id) }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatRow(chat: ChatSummary, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(chat.otherUser.profilePicUrl, chat.otherUser.displayName, 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    chat.otherUser.displayName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f),
                    fontWeight = if (chat.unreadCount > 0) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(Format.timeAgo(chat.lastActivity), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            chat.productName?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    chat.lastMessage.ifBlank { "No messages yet" }, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                if (chat.unreadCount > 0) Badge { Text("${chat.unreadCount}") }
            }
        }
    }
}
