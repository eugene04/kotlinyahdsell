package com.gari.yahdsell2.ui.screens.chat

import android.Manifest
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import coil.compose.AsyncImage
import com.gari.yahdsell2.data.Locator
import com.gari.yahdsell2.data.MediaUploader
import com.gari.yahdsell2.data.Session
import com.gari.yahdsell2.shared.api.YahdApi
import com.gari.yahdsell2.shared.model.ChatMessage
import com.gari.yahdsell2.shared.model.ChatSummary
import com.gari.yahdsell2.shared.model.MessageType
import com.gari.yahdsell2.shared.model.SendMessageRequest
import com.gari.yahdsell2.ui.BaseViewModel
import com.gari.yahdsell2.ui.Format
import com.gari.yahdsell2.ui.components.LoadingBox
import com.gari.yahdsell2.ui.components.MessagesEffect
import com.gari.yahdsell2.ui.components.ScreenScaffold
import com.gari.yahdsell2.ui.openInMaps
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject

data class ChatState(
    val chat: ChatSummary? = null,
    val messages: List<ChatMessage> = emptyList(),
    val loading: Boolean = true,
    val sending: Boolean = false
)

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val api: YahdApi,
    private val session: Session,
    private val uploader: MediaUploader,
    private val locator: Locator,
    savedState: SavedStateHandle
) : BaseViewModel() {
    val chatId: String = checkNotNull(savedState["id"])
    private val _state = MutableStateFlow(ChatState())
    val state: StateFlow<ChatState> = _state.asStateFlow()
    val myId: String? get() = session.user.value?.id

    init {
        launchSafely(finally = { _state.update { it.copy(loading = false) } }) {
            val chat = api.chat(chatId)
            val messages = api.messages(chatId)
            _state.update { it.copy(chat = chat, messages = messages) }
            api.markChatRead(chatId)
            session.refreshCounts()
        }
    }

    /** Fetches only messages newer than the last one shown. */
    suspend fun poll() {
        val last = _state.value.messages.lastOrNull()?.createdAt
        val fresh = runCatching { api.messages(chatId, last) }.getOrNull().orEmpty()
        if (fresh.isNotEmpty()) {
            merge(fresh)
            if (fresh.any { it.senderId != myId }) runCatching { api.markChatRead(chatId) }
        }
    }

    private fun merge(fresh: List<ChatMessage>) = _state.update { s ->
        val known = s.messages.map { it.id }.toSet()
        s.copy(messages = (s.messages + fresh.filter { it.id !in known }).sortedBy { it.createdAt })
    }

    private fun send(request: SendMessageRequest, before: suspend () -> SendMessageRequest = { request }) {
        if (_state.value.sending) return
        _state.update { it.copy(sending = true) }
        launchSafely(finally = { _state.update { it.copy(sending = false) } }) {
            val msg = api.sendMessage(chatId, before())
            merge(listOf(msg))
        }
    }

    fun sendText(text: String) {
        val clean = text.trim()
        if (clean.isNotEmpty()) send(SendMessageRequest(type = MessageType.TEXT, text = clean.take(2000)))
    }

    fun sendPhoto(uri: Uri) = send(SendMessageRequest(type = MessageType.IMAGE)) {
        SendMessageRequest(type = MessageType.IMAGE, imageUrl = uploader.uploadImage(uri, "chat"))
    }

    fun sendLocation() = send(SendMessageRequest(type = MessageType.LOCATION)) {
        val here = locator.current() ?: throw IllegalStateException("no location")
        SendMessageRequest(type = MessageType.LOCATION, text = locator.addressFor(here).orEmpty(), location = here)
    }
}

@Composable
fun ChatScreen(
    onBack: () -> Unit,
    onOpenUser: (String) -> Unit,
    onOpenProduct: (String) -> Unit,
    viewModel: ChatViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    MessagesEffect(viewModel.messages, snackbar)
    var text by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(3_000)
                viewModel.poll()
            }
        }
    }
    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) listState.animateScrollToItem(state.messages.size - 1)
    }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) viewModel.sendPhoto(uri) }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) viewModel.sendLocation()
    }
    val chat = state.chat

    ScreenScaffold(
        title = chat?.otherUser?.displayName ?: "Chat",
        onBack = onBack,
        snackbar = snackbar,
        actions = { chat?.let { c -> androidx.compose.material3.TextButton(onClick = { onOpenUser(c.otherUser.id) }) { Text("Profile") } } }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().imePadding()) {
            chat?.productId?.let { pid ->
                Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth().clickable { onOpenProduct(pid) }) {
                    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(chat.productImageUrl, null, contentScale = ContentScale.Crop, modifier = Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)))
                        Spacer(Modifier.size(8.dp))
                        Text(chat.productName ?: "Listing", style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
            if (state.loading) {
                LoadingBox(Modifier.weight(1f).fillMaxWidth())
            } else {
                LazyColumn(
                    state = listState, modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (state.messages.isEmpty()) item {
                        Text("Say hello. Agree on a safe, public place to meet.", style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(24.dp))
                    }
                    items(state.messages, key = { it.id }) { m ->
                        Bubble(m, mine = m.senderId == viewModel.myId, onOpenLocation = { lat, lng -> openInMaps(context, lat, lng, "Meeting place") })
                    }
                }
            }
            Surface(tonalElevation = 3.dp) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Icon(Icons.Filled.Image, "Send a photo") }
                    IconButton(onClick = { askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }) {
                        Icon(Icons.Filled.LocationOn, "Share my location")
                    }
                    OutlinedTextField(
                        value = text, onValueChange = { text = it }, placeholder = { Text("Message") },
                        modifier = Modifier.weight(1f), maxLines = 4, shape = RoundedCornerShape(24.dp)
                    )
                    if (state.sending) {
                        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
                    } else {
                        IconButton(onClick = { viewModel.sendText(text); text = "" }, enabled = text.isNotBlank()) {
                            Icon(Icons.AutoMirrored.Filled.Send, "Send", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Bubble(m: ChatMessage, mine: Boolean, onOpenLocation: (Double, Double) -> Unit) {
    if (m.type == MessageType.SYSTEM) {
        Text(
            m.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
        )
        return
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Surface(
            color = if (mine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = if (mine) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.widthIn(max = 280.dp)
        ) {
            Column(Modifier.padding(10.dp)) {
                when (m.type) {
                    MessageType.IMAGE -> AsyncImage(
                        m.imageUrl, "Photo", contentScale = ContentScale.Crop,
                        modifier = Modifier.size(220.dp).clip(RoundedCornerShape(10.dp))
                    )
                    MessageType.LOCATION -> m.location?.let { loc ->
                        Row(Modifier.clickable { onOpenLocation(loc.lat, loc.lng) }, verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.LocationOn, null)
                            Text(m.text.ifBlank { "Shared a location" } + " (open in maps)")
                        }
                    }
                    MessageType.VIDEO -> m.videoUrl?.let { com.gari.yahdsell2.ui.components.VideoPlayer(it, Modifier.size(220.dp)) } ?: Text("Sent a video")
                    else -> Text(m.text)
                }
                Text(Format.clock(m.createdAt), style = MaterialTheme.typography.labelSmall, modifier = Modifier.align(Alignment.End))
            }
        }
    }
}
