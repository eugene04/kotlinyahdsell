package com.gari.yahdsell2.ui.screens.product

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gari.yahdsell2.shared.model.Offer
import com.gari.yahdsell2.shared.model.OfferStatus
import com.gari.yahdsell2.shared.model.PaymentPurpose
import com.gari.yahdsell2.shared.model.Product
import com.gari.yahdsell2.shared.model.ProductStatus
import com.gari.yahdsell2.ui.Format
import com.gari.yahdsell2.ui.UiEvent
import com.gari.yahdsell2.ui.components.AmountDialog
import com.gari.yahdsell2.ui.components.Avatar
import com.gari.yahdsell2.ui.components.ConfirmDialog
import com.gari.yahdsell2.ui.components.ErrorState
import com.gari.yahdsell2.ui.components.ImagePager
import com.gari.yahdsell2.ui.components.LoadingBox
import com.gari.yahdsell2.ui.components.MapPin
import com.gari.yahdsell2.ui.components.MessagesEffect
import com.gari.yahdsell2.ui.components.Pill
import com.gari.yahdsell2.ui.components.ProductMap
import com.gari.yahdsell2.ui.components.RatingRow
import com.gari.yahdsell2.ui.components.ScreenScaffold
import com.gari.yahdsell2.ui.components.SectionTitle
import com.gari.yahdsell2.ui.components.VerifiedBadge
import com.gari.yahdsell2.ui.components.VideoPlayer
import com.gari.yahdsell2.ui.components.statusLabel
import com.gari.yahdsell2.ui.openCheckout
import com.gari.yahdsell2.ui.openInMaps
import com.gari.yahdsell2.ui.shareText

private enum class Dialog { NONE, OFFER, BID, REPORT, DELETE, SOLD, VIDEO, PROMOTE }

@Composable
fun ProductDetailScreen(
    onBack: () -> Unit,
    onOpenChat: (String) -> Unit,
    onOpenUser: (String) -> Unit,
    onEdit: (String) -> Unit,
    onProposeSwap: (String) -> Unit,
    onSignIn: () -> Unit,
    viewModel: ProductDetailViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    MessagesEffect(viewModel.messages, snackbar)
    LaunchedEffect(viewModel) {
        viewModel.events.collect { e ->
            when (e) {
                is UiEvent.OpenChat -> onOpenChat(e.chatId)
                is UiEvent.OpenCheckout -> openCheckout(context, e.url)
                UiEvent.Back -> onBack()
                else -> Unit
            }
        }
    }
    var dialog by rememberSaveable { mutableStateOf(Dialog.NONE) }
    var menu by remember { mutableStateOf(false) }
    val product = state.product
    val isOwner = product != null && product.sellerId == viewModel.myId
    fun signedIn(action: () -> Unit) = if (viewModel.signedIn) action() else onSignIn()

    ScreenScaffold(
        title = product?.name ?: "Listing",
        onBack = onBack,
        snackbar = snackbar,
        actions = {
            if (product != null) {
                if (!isOwner) IconButton(onClick = { signedIn(viewModel::toggleWishlist) }) {
                    Icon(
                        if (product.isWishlisted) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        if (product.isWishlisted) "Remove from wishlist" else "Add to wishlist",
                        tint = if (product.isWishlisted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                    )
                }
                IconButton(onClick = {
                    shareText(context, "${product.name} for ${Format.money(product.displayPriceCents, product.currency)} on YahdSell")
                }) { Icon(Icons.Filled.Share, "Share") }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        if (isOwner) {
                            DropdownMenuItem(text = { Text("Edit") }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { menu = false; onEdit(product.id) })
                            DropdownMenuItem(text = { Text("Delete") }, leadingIcon = { Icon(Icons.Filled.Delete, null) }, onClick = { menu = false; dialog = Dialog.DELETE })
                        } else {
                            DropdownMenuItem(text = { Text("Report listing") }, leadingIcon = { Icon(Icons.Filled.Flag, null) }, onClick = { menu = false; signedIn { dialog = Dialog.REPORT } })
                        }
                    }
                }
            }
        },
        bottomBar = {
            if (product != null) ActionBar(
                product = product,
                isOwner = isOwner,
                busy = state.busy,
                onMessage = { signedIn(viewModel::message) },
                onOffer = { signedIn { dialog = Dialog.OFFER } },
                onBid = { signedIn { dialog = Dialog.BID } },
                onSwap = { signedIn { onProposeSwap(product.id) } },
                onSold = { dialog = Dialog.SOLD },
                onRelist = viewModel::relist,
                onPromote = { dialog = Dialog.PROMOTE }
            )
        }
    ) { padding ->
        when {
            state.loading -> LoadingBox(Modifier.padding(padding).fillMaxSize())
            product == null -> ErrorState(state.error ?: "This listing isn't available.", viewModel::load, Modifier.padding(padding).fillMaxSize())
            else -> Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
                Box {
                    ImagePager(product.imageUrls, Modifier.fillMaxWidth().aspectRatio(1f))
                    if (product.videoUrl != null) {
                        Button(onClick = { dialog = Dialog.VIDEO }, modifier = Modifier.align(Alignment.BottomStart).padding(12.dp)) {
                            Icon(Icons.Filled.PlayCircle, null); Spacer(Modifier.width(6.dp)); Text("Video")
                        }
                    }
                }
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        statusLabel(product.status)?.let { Pill(it, MaterialTheme.colorScheme.outline) }
                        if (product.isFeatured) Pill("Featured", MaterialTheme.colorScheme.secondary)
                        Text("${product.category} · ${product.condition}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(product.name, style = MaterialTheme.typography.headlineSmall)
                    Text(
                        Format.money(product.displayPriceCents, product.currency),
                        style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Visibility, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "${product.viewCount} views · ${product.wishlistCount} saved · listed ${Format.timeAgo(product.createdAt)}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    product.auction?.let { a ->
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                            Column(Modifier.padding(12.dp).fillMaxWidth()) {
                                Text("Auction · ${Format.timeLeft(a.endsAt)}", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    if (a.currentBidCents == null) "Starting bid ${Format.money(a.startingPriceCents, product.currency)} · no bids yet"
                                    else "${a.bidCount} bid${if (a.bidCount == 1) "" else "s"} · leading ${Format.money(a.currentBidCents!!, product.currency)}" +
                                        if (a.leadingBidderId == viewModel.myId) " (you)" else "",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                state.bids.take(5).forEach { b ->
                                    Text(
                                        "${b.bidderName}: ${Format.money(b.amountCents, product.currency)} · ${Format.timeAgo(b.createdAt)}",
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                            }
                        }
                    }
                    HorizontalDivider()
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpenUser(product.sellerId) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Avatar(product.sellerPicUrl, product.sellerName, 44.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(product.sellerName, style = MaterialTheme.typography.titleMedium)
                                if (product.sellerVerified) { Spacer(Modifier.width(4.dp)); VerifiedBadge() }
                            }
                            RatingRow(product.sellerRating, product.sellerRatingCount)
                        }
                        Text("View", color = MaterialTheme.colorScheme.primary)
                    }
                    HorizontalDivider()
                    if (product.description.isNotBlank()) {
                        SectionTitle("Description")
                        Text(product.description, style = MaterialTheme.typography.bodyLarge)
                    }
                    product.location?.let { loc ->
                        SectionTitle("Location")
                        if (!product.address.isNullOrBlank()) Text(product.address!!, style = MaterialTheme.typography.bodyMedium)
                        Format.distance(product.distanceKm)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        Surface(shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().height(180.dp)) {
                            ProductMap(
                                pins = listOf(MapPin(product.id, loc)), center = loc, zoom = 13.0, interactive = false,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        TextButton(onClick = { openInMaps(context, loc.lat, loc.lng, product.name) }) {
                            Icon(Icons.Filled.Map, null); Spacer(Modifier.width(6.dp)); Text("Open in maps")
                        }
                    }
                    if (isOwner && state.offers.isNotEmpty()) {
                        SectionTitle("Offers")
                        state.offers.forEach { o -> OfferRow(o, product, state.busy, viewModel::respond) }
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }

    if (product != null) when (dialog) {
        Dialog.OFFER -> AmountDialog(
            title = "Make an offer", confirmLabel = "Send offer", withMessage = true,
            hint = "Asking ${Format.money(product.priceCents, product.currency)}",
            onConfirm = { cents, msg -> viewModel.makeOffer(cents, msg) }, onDismiss = { dialog = Dialog.NONE }
        )
        Dialog.BID -> {
            val min = product.auction?.minimumNextBidCents ?: product.priceCents
            AmountDialog(
                title = "Place a bid", confirmLabel = "Bid", initial = Format.centsToInput(min),
                hint = "Your bid must be at least ${Format.money(min, product.currency)}.",
                onConfirm = { cents, _ -> viewModel.placeBid(cents) }, onDismiss = { dialog = Dialog.NONE }
            )
        }
        Dialog.REPORT -> ReportDialog(onSend = viewModel::report, onDismiss = { dialog = Dialog.NONE })
        Dialog.DELETE -> ConfirmDialog(
            "Delete this listing?", "It will be removed for everyone. This can't be undone.", "Delete",
            onConfirm = viewModel::delete, onDismiss = { dialog = Dialog.NONE }, dangerous = true
        )
        Dialog.SOLD -> ConfirmDialog(
            "Mark as sold?", "Buyers will see it's sold, and open offers will be closed.", "Mark sold",
            onConfirm = viewModel::markSold, onDismiss = { dialog = Dialog.NONE }
        )
        Dialog.VIDEO -> AlertDialog(
            onDismissRequest = { dialog = Dialog.NONE },
            confirmButton = { TextButton(onClick = { dialog = Dialog.NONE }) { Text("Close") } },
            text = { VideoPlayer(product.videoUrl ?: "", Modifier.fillMaxWidth().aspectRatio(9f / 16f)) }
        )
        Dialog.PROMOTE -> {
            val fees = viewModel.fees
            AlertDialog(
                onDismissRequest = { dialog = Dialog.NONE },
                title = { Text("Promote your listing") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { dialog = Dialog.NONE; viewModel.promote(PaymentPurpose.BUMP) }, modifier = Modifier.fillMaxWidth()) {
                            Text("Move to top · ${if (fees.bumpFeeCents == 0L) "Free" else Format.money(fees.bumpFeeCents)}")
                        }
                        OutlinedButton(onClick = { dialog = Dialog.NONE; viewModel.promote(PaymentPurpose.FEATURE) }, modifier = Modifier.fillMaxWidth()) {
                            Text("Feature for 7 days · ${if (fees.featureFeeCents == 0L) "Free" else Format.money(fees.featureFeeCents)}")
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { dialog = Dialog.NONE }) { Text("Cancel") } }
            )
        }
        Dialog.NONE -> Unit
    }
}

@Composable
private fun ActionBar(
    product: Product,
    isOwner: Boolean,
    busy: Boolean,
    onMessage: () -> Unit,
    onOffer: () -> Unit,
    onBid: () -> Unit,
    onSwap: () -> Unit,
    onSold: () -> Unit,
    onRelist: () -> Unit,
    onPromote: () -> Unit
) {
    Surface(tonalElevation = 3.dp) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (isOwner) {
                when (product.status) {
                    ProductStatus.ACTIVE -> {
                        OutlinedButton(onClick = onPromote, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Promote") }
                        if (!product.isAuction) Button(onClick = onSold, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Mark sold") }
                    }
                    ProductStatus.SOLD, ProductStatus.EXPIRED, ProductStatus.PENDING_PAYMENT ->
                        Button(onClick = onRelist, enabled = !busy, modifier = Modifier.weight(1f)) {
                            Text(if (product.status == ProductStatus.PENDING_PAYMENT) "Pay and publish" else "Relist")
                        }
                    else -> Text("This listing was removed by an admin.", modifier = Modifier.padding(8.dp))
                }
            } else if (product.isActive) {
                OutlinedButton(onClick = onMessage, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Icon(Icons.AutoMirrored.Filled.Chat, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Chat")
                }
                if (!product.isAuction) {
                    OutlinedButton(onClick = onSwap, enabled = !busy, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.SwapHoriz, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Swap")
                    }
                    Button(onClick = onOffer, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Offer") }
                } else {
                    Button(onClick = onBid, enabled = !busy && product.auction?.hasEnded() == false, modifier = Modifier.weight(1f)) { Text("Bid") }
                }
            } else {
                OutlinedButton(onClick = onMessage, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Message seller") }
            }
        }
    }
}

@Composable
private fun OfferRow(offer: Offer, product: Product, busy: Boolean, onRespond: (Offer, Boolean) -> Unit) {
    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text("${offer.buyerName} offered ${Format.money(offer.amountCents, product.currency)}", style = MaterialTheme.typography.titleSmall)
            if (offer.message.isNotBlank()) Text("“${offer.message}”", style = MaterialTheme.typography.bodyMedium)
            Text(Format.timeAgo(offer.createdAt), style = MaterialTheme.typography.bodySmall)
            if (offer.status == OfferStatus.PENDING && product.isActive) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { onRespond(offer, false) }, enabled = !busy) { Text("Decline") }
                    Button(onClick = { onRespond(offer, true) }, enabled = !busy) { Text("Accept") }
                }
            } else {
                Text(offer.status.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
fun ReportDialog(onSend: (String) -> Unit, onDismiss: () -> Unit) {
    val reasons = listOf("Looks like a scam", "Prohibited item", "Wrong category", "Offensive content", "Other")
    var reason by remember { mutableStateOf(reasons.first()) }
    var details by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Report listing") },
        text = {
            Column {
                reasons.forEach { r ->
                    Row(Modifier.fillMaxWidth().clickable { reason = r }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.RadioButton(selected = reason == r, onClick = { reason = r })
                        Text(r)
                    }
                }
                OutlinedTextField(value = details, onValueChange = { details = it.take(300) }, label = { Text("More details (optional)") })
            }
        },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onSend(if (details.isBlank()) reason else "$reason: ${details.trim()}") }) { Text("Send report") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
