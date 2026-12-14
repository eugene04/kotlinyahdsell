package com.gari.yahdsell2.ui.screens.profile

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.gari.yahdsell2.data.MediaUploader
import com.gari.yahdsell2.data.Session
import com.gari.yahdsell2.shared.api.YahdApi
import com.gari.yahdsell2.shared.model.UpdateProfileRequest
import com.gari.yahdsell2.ui.BaseViewModel
import com.gari.yahdsell2.ui.components.Avatar
import com.gari.yahdsell2.ui.components.MessagesEffect
import com.gari.yahdsell2.ui.components.ScreenScaffold
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject

data class EditProfileState(
    val name: String = "",
    val bio: String = "",
    val phone: String = "",
    val picUrl: String? = null,
    val newPic: Uri? = null,
    val saving: Boolean = false,
    val saved: Boolean = false
)

@HiltViewModel
class EditProfileViewModel @Inject constructor(
    private val api: YahdApi,
    private val session: Session,
    private val uploader: MediaUploader
) : BaseViewModel() {
    private val _state = MutableStateFlow(
        session.user.value.let { EditProfileState(it?.displayName.orEmpty(), it?.bio.orEmpty(), it?.phone.orEmpty(), it?.profilePicUrl) }
    )
    val state: StateFlow<EditProfileState> = _state.asStateFlow()

    fun setName(v: String) = _state.update { it.copy(name = v.take(60)) }
    fun setBio(v: String) = _state.update { it.copy(bio = v.take(500)) }
    fun setPhone(v: String) = _state.update { it.copy(phone = v.filter { c -> c.isDigit() || c in "+ -()" }.take(20)) }
    fun setPic(uri: Uri) = _state.update { it.copy(newPic = uri) }

    fun save() {
        val s = _state.value
        if (s.name.trim().length < 2) return say("Enter your name.")
        _state.update { it.copy(saving = true) }
        launchSafely(finally = { _state.update { it.copy(saving = false) } }) {
            val pic = s.newPic?.let { uploader.uploadImage(it, "avatar") } ?: s.picUrl
            val me = api.updateMe(UpdateProfileRequest(s.name.trim(), s.bio.trim(), pic, s.phone.trim().ifEmpty { null }))
            session.setUser(me)
            _state.update { it.copy(saved = true) }
        }
    }
}

@Composable
fun EditProfileScreen(onBack: () -> Unit, viewModel: EditProfileViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessagesEffect(viewModel.messages, snackbar)
    LaunchedEffect(state.saved) { if (state.saved) onBack() }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) viewModel.setPic(uri) }

    ScreenScaffold(title = "Edit profile", onBack = onBack, snackbar = snackbar) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(Modifier.clickable { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                if (state.newPic != null) {
                    AsyncImage(state.newPic, "Profile photo", contentScale = ContentScale.Crop, modifier = Modifier.size(96.dp).clip(CircleShape))
                } else {
                    Avatar(state.picUrl, state.name, 96.dp)
                }
            }
            Text("Tap the photo to change it", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(value = state.name, onValueChange = viewModel::setName, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = state.bio, onValueChange = viewModel::setBio, label = { Text("About you") }, modifier = Modifier.fillMaxWidth().height(120.dp))
            OutlinedTextField(
                value = state.phone, onValueChange = viewModel::setPhone, label = { Text("Phone (only you see this)") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone)
            )
            Button(onClick = viewModel::save, enabled = !state.saving, modifier = Modifier.fillMaxWidth()) { Text(if (state.saving) "Saving…" else "Save") }
        }
    }
}
