package com.gari.yahdsell2.ui.screens.product

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.gari.yahdsell2.data.Session
import com.gari.yahdsell2.shared.api.YahdApi
import com.gari.yahdsell2.shared.model.Product
import com.gari.yahdsell2.shared.model.ProductQuery
import com.gari.yahdsell2.shared.model.ProposeSwapRequest
import com.gari.yahdsell2.ui.BaseViewModel
import com.gari.yahdsell2.ui.Format
import com.gari.yahdsell2.ui.components.EmptyState
import com.gari.yahdsell2.ui.components.LoadingBox
import com.gari.yahdsell2.ui.components.MessagesEffect
import com.gari.yahdsell2.ui.components.ScreenScaffold
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject

data class SwapState(
    val target: Product? = null,
    val mine: List<Product> = emptyList(),
    val loading: Boolean = true,
    val sending: Boolean = false,
    val sent: Boolean = false
)

@HiltViewModel
class ProposeSwapViewModel @Inject constructor(
    private val api: YahdApi,
    private val session: Session,
    savedState: SavedStateHandle
) : BaseViewModel() {
    private val targetId: String = checkNotNull(savedState["productId"])
    private val _state = MutableStateFlow(SwapState())
    val state: StateFlow<SwapState> = _state.asStateFlow()

    init {
        launchSafely(finally = { _state.update { it.copy(loading = false) } }) {
            val me = session.user.value?.id ?: return@launchSafely
            val target = api.product(targetId)
            val mine = api.products(ProductQuery(sellerId = me, pageSize = 50)).items.filter { it.isActive && !it.isAuction }
            _state.update { it.copy(target = target, mine = mine) }
        }
    }

    fun send(offered: Product, cashCents: Long?) {
        if (_state.value.sending) return
        _state.update { it.copy(sending = true) }
        launchSafely(finally = { _state.update { it.copy(sending = false) } }) {
            api.proposeSwap(ProposeSwapRequest(targetId, offered.id, cashCents?.takeIf { it > 0 }))
            _state.update { it.copy(sent = true) }
        }
    }
}

@Composable
fun ProposeSwapScreen(onBack: () -> Unit, onSell: () -> Unit, viewModel: ProposeSwapViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessagesEffect(viewModel.messages, snackbar)
    LaunchedEffect(state.sent) { if (state.sent) onBack() }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var cash by rememberSaveable { mutableStateOf("") }

    ScreenScaffold(
        title = "Propose a swap", onBack = onBack, snackbar = snackbar,
        bottomBar = {
            if (state.mine.isNotEmpty()) Surface(tonalElevation = 3.dp) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = cash, onValueChange = { cash = it.filter { c -> c.isDigit() || c == '.' } },
                        label = { Text("Add cash on top (optional)") }, prefix = { Text("$") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                    )
                    Button(
                        onClick = { state.mine.firstOrNull { it.id == selected }?.let { viewModel.send(it, Format.parseCents(cash)) } },
                        enabled = selected != null && !state.sending, modifier = Modifier.fillMaxWidth()
                    ) { Text("Send swap proposal") }
                }
            }
        }
    ) { padding ->
        when {
            state.loading -> LoadingBox(Modifier.padding(padding).fillMaxSize())
            state.mine.isEmpty() -> EmptyState(
                "Nothing to swap yet", "List something first, then offer it in a swap.",
                actionLabel = "List an item", onAction = onSell, modifier = Modifier.padding(padding).fillMaxSize()
            )
            else -> LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.target?.let { t ->
                    item { Text("Choose what you'll offer for ${t.name}.", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(bottom = 8.dp)) }
                }
                items(state.mine, key = { it.id }) { p ->
                    val isSel = p.id == selected
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { selected = p.id },
                        border = if (isSel) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null
                    ) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            AsyncImage(
                                model = p.imageUrls.firstOrNull(), contentDescription = null, contentScale = ContentScale.Crop,
                                modifier = Modifier.size(64.dp).clip(RoundedCornerShape(8.dp))
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(p.name, style = MaterialTheme.typography.titleSmall)
                                Text(Format.money(p.priceCents, p.currency), color = MaterialTheme.colorScheme.primary)
                            }
                            androidx.compose.material3.RadioButton(selected = isSel, onClick = { selected = p.id })
                        }
                    }
                }
            }
        }
    }
}
