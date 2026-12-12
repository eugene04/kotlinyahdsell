package com.gari.yahdsell2.ui.screens.assistant

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.gari.yahdsell2.shared.api.YahdApi
import com.gari.yahdsell2.shared.model.Product
import com.gari.yahdsell2.shared.model.SearchCriteria
import com.gari.yahdsell2.ui.BaseViewModel
import com.gari.yahdsell2.ui.Format
import com.gari.yahdsell2.ui.components.ScreenScaffold
import com.gari.yahdsell2.ui.userMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject

data class AssistantMessage(
    val fromUser: Boolean,
    val text: String,
    val products: List<Product> = emptyList(),
    val search: SearchCriteria? = null
)

/** A free help bot that runs on the app's own server: answers how-to questions and finds listings. */
@HiltViewModel
class AssistantViewModel @Inject constructor(private val api: YahdApi) : BaseViewModel() {
    private val _messages = MutableStateFlow(
        listOf(AssistantMessage(false, "Hi! Ask me how YahdSell works, or tell me what you're looking for, like \"a fridge under 300\"."))
    )
    val chat: StateFlow<List<AssistantMessage>> = _messages.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    fun ask(text: String) {
        val q = text.trim()
        if (q.isEmpty() || _busy.value) return
        _messages.update { it + AssistantMessage(true, q) }
        _busy.value = true
        launchSafely(
            onError = { msg -> _messages.update { it + AssistantMessage(false, msg) } },
            finally = { _busy.value = false }
        ) {
            val reply = api.askAssistant(q)
            _messages.update { it + AssistantMessage(false, reply.reply, reply.products, reply.search) }
        }
    }
}

@Composable
fun AssistantScreen(
    onBack: () -> Unit,
    onProduct: (String) -> Unit,
    onSeeAll: (SearchCriteria) -> Unit,
    viewModel: AssistantViewModel = hiltViewModel()
) {
    val messages by viewModel.chat.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    LaunchedEffect(messages.size) { listState.animateScrollToItem(messages.size - 1) }
    val suggestions = listOf("How do I sell?", "How do swaps work?", "Is it free?", "Phones under 150")

    ScreenScaffold(title = "Assistant", onBack = onBack) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().imePadding()) {
            LazyColumn(
                state = listState, modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(messages) { m ->
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (m.fromUser) Alignment.End else Alignment.Start) {
                        Surface(
                            color = if (m.fromUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = if (m.fromUser) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            shape = RoundedCornerShape(16.dp), modifier = Modifier.widthIn(max = 300.dp)
                        ) { Text(m.text, Modifier.padding(10.dp)) }
                        if (m.products.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                                items(m.products, key = { it.id }) { p ->
                                    Card(Modifier.width(140.dp).clickable { onProduct(p.id) }) {
                                        AsyncImage(p.imageUrls.firstOrNull(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().size(110.dp).clip(RoundedCornerShape(8.dp)))
                                        Column(Modifier.padding(6.dp)) {
                                            Text(Format.money(p.displayPriceCents, p.currency), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
                                            Text(p.name, maxLines = 1, style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                        }
                        m.search?.let { s -> TextButton(onClick = { onSeeAll(s) }) { Text("See all results") } }
                    }
                }
            }
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(suggestions) { s -> AssistChip(onClick = { viewModel.ask(s) }, label = { Text(s) }) }
            }
            Surface(tonalElevation = 3.dp) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = text, onValueChange = { text = it.take(500) }, placeholder = { Text("Ask something") },
                        modifier = Modifier.weight(1f), maxLines = 3, shape = RoundedCornerShape(24.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    IconButton(onClick = { viewModel.ask(text); text = "" }, enabled = text.isNotBlank() && !busy) {
                        Icon(Icons.AutoMirrored.Filled.Send, "Send", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}
