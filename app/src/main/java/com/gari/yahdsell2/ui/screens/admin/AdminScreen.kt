package com.gari.yahdsell2.ui.screens.admin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gari.yahdsell2.data.Session
import com.gari.yahdsell2.shared.api.YahdApi
import com.gari.yahdsell2.shared.model.AdminStats
import com.gari.yahdsell2.shared.model.FeeConfig
import com.gari.yahdsell2.shared.model.Report
import com.gari.yahdsell2.shared.model.VerificationRequest
import com.gari.yahdsell2.ui.BaseViewModel
import com.gari.yahdsell2.ui.Format
import com.gari.yahdsell2.ui.components.Avatar
import com.gari.yahdsell2.ui.components.LoadingBox
import com.gari.yahdsell2.ui.components.MessagesEffect
import com.gari.yahdsell2.ui.components.ScreenScaffold
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject

data class AdminState(
    val stats: AdminStats? = null,
    val reports: List<Report> = emptyList(),
    val verifications: List<VerificationRequest> = emptyList(),
    val loading: Boolean = true,
    val busy: Boolean = false
)

/** Admin tools. The server checks the admin role on every call, so this screen can't be used to gain access. */
@HiltViewModel
class AdminViewModel @Inject constructor(private val api: YahdApi, private val session: Session) : BaseViewModel() {
    private val _state = MutableStateFlow(AdminState())
    val state: StateFlow<AdminState> = _state.asStateFlow()
    val config = session.config

    init { load() }

    fun load() = launchSafely(finally = { _state.update { it.copy(loading = false) } }) {
        _state.update {
            it.copy(stats = api.adminStats(), reports = api.reports(), verifications = api.verificationRequests())
        }
    }

    private fun act(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        launchSafely(finally = { _state.update { it.copy(busy = false) } }) { block(); load() }
    }

    fun resolve(report: Report, remove: Boolean) = act {
        api.resolveReport(report.id, remove)
        say(if (remove) "Listing removed." else "Report dismissed.")
    }

    fun decide(request: VerificationRequest, approve: Boolean) = act {
        api.decideVerification(request.userId, approve)
        say(if (approve) "${request.displayName} is now verified." else "Request declined.")
    }

    fun saveFees(listing: String, bump: String, feature: String) = act {
        api.updateFees(FeeConfig(Format.parseCents(listing) ?: 0, Format.parseCents(bump) ?: 0, Format.parseCents(feature) ?: 0))
        session.refresh()
        say("Fees saved.")
    }
}

@Composable
fun AdminScreen(onBack: () -> Unit, onProduct: (String) -> Unit, viewModel: AdminViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val config by viewModel.config.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessagesEffect(viewModel.messages, snackbar)
    var tab by rememberSaveable { mutableIntStateOf(0) }

    ScreenScaffold(title = "Admin", onBack = onBack, snackbar = snackbar) { padding ->
        if (state.loading) {
            LoadingBox(Modifier.padding(padding).fillMaxSize())
            return@ScreenScaffold
        }
        Column(Modifier.padding(padding).fillMaxSize()) {
            state.stats?.let { s ->
                Text(
                    "${s.users} users · ${s.activeListings} active · ${s.soldListings} sold",
                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp)
                )
            }
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Reports (${state.reports.size})") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Verify (${state.verifications.size})") })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Fees") })
            }
            when (tab) {
                0 -> LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.reports.isEmpty()) item { Text("No open reports.", modifier = Modifier.padding(16.dp)) }
                    items(state.reports, key = { it.id }) { r ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Text(r.productName, style = MaterialTheme.typography.titleSmall)
                                Text("${r.reporterName}: ${r.reason}", style = MaterialTheme.typography.bodyMedium)
                                Text(Format.timeAgo(r.createdAt), style = MaterialTheme.typography.labelSmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { onProduct(r.productId) }) { Text("View") }
                                    TextButton(onClick = { viewModel.resolve(r, false) }, enabled = !state.busy) { Text("Dismiss") }
                                    Button(onClick = { viewModel.resolve(r, true) }, enabled = !state.busy) { Text("Remove listing") }
                                }
                            }
                        }
                    }
                }
                1 -> LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.verifications.isEmpty()) item { Text("No verification requests.", modifier = Modifier.padding(16.dp)) }
                    items(state.verifications, key = { it.userId }) { v ->
                        Card(Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Avatar(v.profilePicUrl, v.displayName, 44.dp)
                                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                    Text(v.displayName, style = MaterialTheme.typography.titleSmall)
                                    Text(v.email, style = MaterialTheme.typography.bodySmall)
                                    Text("${v.activeListingCount} listings · asked ${Format.timeAgo(v.createdAt)}", style = MaterialTheme.typography.labelSmall)
                                }
                                Column {
                                    Button(onClick = { viewModel.decide(v, true) }, enabled = !state.busy) { Text("Approve") }
                                    TextButton(onClick = { viewModel.decide(v, false) }, enabled = !state.busy) { Text("Decline") }
                                }
                            }
                        }
                    }
                }
                else -> FeesTab(config.fees, config.paymentsEnabled, state.busy, viewModel::saveFees)
            }
        }
    }
}

@Composable
private fun FeesTab(fees: FeeConfig, paymentsEnabled: Boolean, busy: Boolean, onSave: (String, String, String) -> Unit) {
    var listing by remember(fees) { mutableStateOf(Format.centsToInput(fees.listingFeeCents)) }
    var bump by remember(fees) { mutableStateOf(Format.centsToInput(fees.bumpFeeCents)) }
    var feature by remember(fees) { mutableStateOf(Format.centsToInput(fees.featureFeeCents)) }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            if (paymentsEnabled) "Leave a fee at 0 to keep that feature free."
            else "Payments aren't set up on the server, so every fee must stay at 0 (everything is free).",
            style = MaterialTheme.typography.bodyMedium
        )
        listOf(
            Triple("Listing fee", listing) { v: String -> listing = v },
            Triple("Move-to-top fee", bump) { v: String -> bump = v },
            Triple("Feature fee", feature) { v: String -> feature = v }
        ).forEach { (label, value, set) ->
            OutlinedTextField(
                value = value, onValueChange = { set(it.filter { c -> c.isDigit() || c == '.' }) }, label = { Text(label) },
                prefix = { Text("$") }, singleLine = true, enabled = paymentsEnabled, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            )
        }
        Button(onClick = { onSave(listing, bump, feature) }, enabled = paymentsEnabled && !busy) { Text("Save fees") }
    }
}
