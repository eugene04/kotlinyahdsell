package com.gari.yahdsell2.ui.screens.sell

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.gari.yahdsell2.shared.model.Catalog
import com.gari.yahdsell2.ui.Format
import com.gari.yahdsell2.ui.UiEvent
import com.gari.yahdsell2.ui.components.LoadingBox
import com.gari.yahdsell2.ui.components.MessagesEffect
import com.gari.yahdsell2.ui.components.ScreenScaffold
import com.gari.yahdsell2.ui.openCheckout

@Composable
fun SellScreen(
    onBack: () -> Unit,
    onCreated: (String) -> Unit,
    viewModel: SellViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    MessagesEffect(viewModel.messages, snackbar)
    LaunchedEffect(viewModel) {
        viewModel.events.collect { e ->
            when (e) {
                is UiEvent.OpenCheckout -> openCheckout(context, e.url)
                is UiEvent.OpenProduct -> onCreated(e.productId)
                UiEvent.Back -> onBack()
                else -> Unit
            }
        }
    }
    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(SellViewModel.MAX_PHOTOS)) { uris ->
        if (uris.isNotEmpty()) viewModel.addPhotos(uris)
    }
    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) viewModel.setVideo(uri)
    }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) viewModel.useMyLocation()
    }

    ScreenScaffold(
        title = if (state.editing) "Edit listing" else "Sell an item",
        onBack = onBack,
        snackbar = snackbar,
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
                    state.progress?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 6.dp)) }
                    Button(onClick = viewModel::submit, enabled = !state.saving && !state.loading, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                        if (state.saving) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else Text(
                            when {
                                state.editing -> "Save changes"
                                viewModel.listingFeeCents > 0 -> "Continue to pay ${Format.money(viewModel.listingFeeCents, viewModel.currency)}"
                                else -> "Publish listing"
                            }
                        )
                    }
                }
            }
        }
    ) { padding ->
        if (state.loading) {
            LoadingBox(Modifier.padding(padding).fillMaxSize())
            return@ScreenScaffold
        }
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Photos (${state.photos.size}/${SellViewModel.MAX_PHOTOS}). The first one is the cover; tap another to make it the cover.", style = MaterialTheme.typography.bodySmall)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.photos.size < SellViewModel.MAX_PHOTOS) item {
                    Box(
                        Modifier.size(96.dp).clip(RoundedCornerShape(12.dp))
                            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline), RoundedCornerShape(12.dp))
                            .clickable { pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.Filled.AddAPhoto, "Add photos", tint = MaterialTheme.colorScheme.primary) }
                }
                itemsIndexed(state.photos) { index, photo ->
                    Box(Modifier.size(96.dp)) {
                        AsyncImage(
                            model = photo.model, contentDescription = "Photo ${index + 1}", contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).clickable { viewModel.makeCover(index) }
                                .let { if (index == 0) it.border(BorderStroke(2.dp, MaterialTheme.colorScheme.primary), RoundedCornerShape(12.dp)) else it }
                        )
                        IconButton(
                            onClick = { viewModel.removePhoto(index) },
                            modifier = Modifier.align(Alignment.TopEnd).padding(2.dp).size(26.dp).background(Color.Black.copy(alpha = 0.5f), CircleShape)
                        ) { Icon(Icons.Filled.Close, "Remove photo", tint = Color.White, modifier = Modifier.size(16.dp)) }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state.hasVideo) {
                    Icon(Icons.Filled.Videocam, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(6.dp))
                    Text("Video added", modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { viewModel.setVideo(null) }) { Text("Remove") }
                } else {
                    OutlinedButton(onClick = { pickVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }) {
                        Icon(Icons.Filled.Videocam, null); Spacer(Modifier.width(6.dp)); Text("Add a short video (optional, 25 MB max)")
                    }
                }
            }
            OutlinedTextField(value = state.name, onValueChange = viewModel::setName, label = { Text("What are you selling?") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                value = state.price, onValueChange = viewModel::setPrice,
                label = { Text(if (state.isAuction) "Starting bid" else "Price") }, prefix = { Text("$") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                supportingText = state.priceHint?.let { hint -> { Text(hint) } }
            )
            Picker("Category", state.category.ifEmpty { "Choose a category" }, Catalog.categories, viewModel::setCategory)
            Text("Condition", style = MaterialTheme.typography.titleSmall)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(Catalog.conditions) { _, c -> FilterChip(selected = state.condition == c, onClick = { viewModel.setCondition(c) }, label = { Text(c) }) }
            }
            OutlinedTextField(
                value = state.description, onValueChange = viewModel::setDescription, label = { Text("Description") },
                modifier = Modifier.fillMaxWidth().height(140.dp), placeholder = { Text("Size, age, any faults, how to collect…") }
            )
            if (!state.editing) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Sell as an auction", style = MaterialTheme.typography.titleSmall)
                        Text("Buyers bid; the highest bid wins when time runs out.", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = state.isAuction, onCheckedChange = viewModel::setAuction)
                }
                if (state.isAuction) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(listOf(1, 3, 5, 7, 10)) { _, d ->
                            FilterChip(selected = state.auctionDays == d, onClick = { viewModel.setAuctionDays(d) }, label = { Text("$d day${if (d == 1) "" else "s"}") })
                        }
                    }
                }
            }
            Text("Where is it?", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = state.address, onValueChange = viewModel::setAddress, label = { Text("Town, suburb or street") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                trailingIcon = { IconButton(onClick = viewModel::findAddress) { Icon(Icons.Filled.Search, "Find this place") } },
                supportingText = { Text(if (state.location != null) "Location set" else "Not set yet") }
            )
            OutlinedButton(
                onClick = {
                    askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                },
                enabled = !state.locating
            ) {
                if (state.locating) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Filled.MyLocation, null)
                Spacer(Modifier.width(6.dp)); Text("Use my current location")
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Picker(label: String, value: String, options: List<String>, onPick: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = value, onValueChange = {}, readOnly = true, label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable)
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { o -> DropdownMenuItem(text = { Text(o) }, onClick = { onPick(o); expanded = false }) }
        }
    }
}
