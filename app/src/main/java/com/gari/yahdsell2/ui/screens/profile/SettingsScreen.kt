package com.gari.yahdsell2.ui.screens.profile

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gari.yahdsell2.BuildConfig
import com.gari.yahdsell2.data.Session
import com.gari.yahdsell2.ui.BaseViewModel
import com.gari.yahdsell2.ui.components.ConfirmDialog
import com.gari.yahdsell2.ui.components.MessagesEffect
import com.gari.yahdsell2.ui.components.ScreenScaffold
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(private val session: Session) : BaseViewModel() {
    val user = session.user
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    fun changePassword(current: String, new: String) {
        if (new.length < 8) return say("Use at least 8 characters for your new password.")
        _busy.value = true
        launchSafely(finally = { _busy.value = false }) {
            session.changePassword(current, new)
            say("Password changed. Other phones signed in to your account have been signed out.")
        }
    }

    fun deleteAccount() {
        _busy.value = true
        launchSafely(finally = { _busy.value = false }) { session.deleteAccount() }
    }

    fun logout() = session.logout()
}

@Composable
fun SettingsScreen(onBack: () -> Unit, onSignedOut: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val user by viewModel.user.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessagesEffect(viewModel.messages, snackbar)
    LaunchedEffect(user) { if (user == null) onSignedOut() }
    var dialog by remember { mutableStateOf("") }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    ScreenScaffold(title = "Settings", onBack = onBack, snackbar = snackbar) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            if (Build.VERSION.SDK_INT >= 33) ListItem(
                headlineContent = { Text("Allow notifications") },
                supportingContent = { Text("Hear about offers, messages and saved-search matches.") },
                leadingContent = { Icon(Icons.Filled.Notifications, null) },
                modifier = Modifier.clickable { askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) }
            )
            ListItem(
                headlineContent = { Text("Change password") },
                leadingContent = { Icon(Icons.Filled.Lock, null) },
                modifier = Modifier.clickable { dialog = "password" }
            )
            ListItem(
                headlineContent = { Text("Sign out") },
                leadingContent = { Icon(Icons.AutoMirrored.Filled.Logout, null) },
                modifier = Modifier.clickable { dialog = "logout" }
            )
            HorizontalDivider()
            ListItem(
                headlineContent = { Text("Delete my account", color = MaterialTheme.colorScheme.error) },
                supportingContent = { Text("Removes your profile and listings for good.") },
                leadingContent = { Icon(Icons.Filled.DeleteForever, null, tint = MaterialTheme.colorScheme.error) },
                modifier = Modifier.clickable { dialog = "delete" }
            )
            HorizontalDivider()
            ListItem(
                headlineContent = { Text("About") },
                supportingContent = { Text("YahdSell ${BuildConfig.VERSION_NAME}") },
                leadingContent = { Icon(Icons.Filled.Info, null) }
            )
        }
    }
    when (dialog) {
        "password" -> ChangePasswordDialog(onSend = viewModel::changePassword, onDismiss = { dialog = "" })
        "logout" -> ConfirmDialog("Sign out?", "You can sign back in any time.", "Sign out", onConfirm = viewModel::logout, onDismiss = { dialog = "" })
        "delete" -> ConfirmDialog(
            "Delete your account?", "Your profile, listings, offers and saved searches will be removed. This can't be undone.",
            "Delete account", onConfirm = viewModel::deleteAccount, onDismiss = { dialog = "" }, dangerous = true
        )
    }
}

@Composable
private fun ChangePasswordDialog(onSend: (String, String) -> Unit, onDismiss: () -> Unit) {
    var current by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Change password") },
        text = {
            Column {
                OutlinedTextField(
                    value = current, onValueChange = { current = it }, label = { Text("Current password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                )
                OutlinedTextField(
                    value = new, onValueChange = { new = it }, label = { Text("New password (8+ characters)") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                )
            }
        },
        confirmButton = { TextButton(onClick = { onDismiss(); onSend(current, new) }, enabled = current.isNotEmpty() && new.isNotEmpty()) { Text("Change") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
