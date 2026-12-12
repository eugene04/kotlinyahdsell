package com.gari.yahdsell2.ui.screens.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gari.yahdsell2.data.Session
import com.gari.yahdsell2.shared.api.YahdApi
import com.gari.yahdsell2.ui.BaseViewModel
import com.gari.yahdsell2.ui.components.MessagesEffect
import com.gari.yahdsell2.ui.components.ScreenScaffold
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

@HiltViewModel
class AuthViewModel @Inject constructor(
    private val session: Session,
    private val api: YahdApi
) : BaseViewModel() {
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _done = MutableStateFlow(false)
    val done: StateFlow<Boolean> = _done.asStateFlow()
    private val _codeSent = MutableStateFlow(false)
    val codeSent: StateFlow<Boolean> = _codeSent.asStateFlow()

    val resetEnabled: Boolean get() = session.config.value.passwordResetEnabled

    fun signIn(email: String, password: String) {
        if (!email.contains("@") || password.isEmpty()) return say("Enter your email and password.")
        run { session.login(email, password); _done.value = true }
    }

    fun register(name: String, email: String, password: String) {
        when {
            name.isBlank() -> return say("Enter your name.")
            !email.contains("@") -> return say("Enter a valid email address.")
            password.length < 8 -> return say("Use at least 8 characters for your password.")
        }
        run { session.register(email, password, name); _done.value = true }
    }

    fun sendCode(email: String) {
        if (!email.contains("@")) return say("Enter a valid email address.")
        run {
            api.forgotPassword(email)
            _codeSent.value = true
            say("If that email has an account, a 6-digit code is on its way.")
        }
    }

    fun reset(email: String, code: String, newPassword: String) {
        if (code.length < 6) return say("Enter the 6-digit code from the email.")
        if (newPassword.length < 8) return say("Use at least 8 characters for your password.")
        run {
            api.resetPassword(email, code.trim(), newPassword)
            session.login(email, newPassword)
            _done.value = true
        }
    }

    private fun run(block: suspend () -> Unit) {
        if (_busy.value) return
        _busy.value = true
        launchSafely(finally = { _busy.value = false }) { block() }
    }
}

@Composable
private fun PasswordField(value: String, onChange: (String) -> Unit, label: String) {
    var visible by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, if (visible) "Hide password" else "Show password")
            }
        }
    )
}

@Composable
fun LoginScreen(onDone: () -> Unit, onForgot: () -> Unit, onBack: () -> Unit, viewModel: AuthViewModel = hiltViewModel()) {
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val done by viewModel.done.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessagesEffect(viewModel.messages, snackbar)
    LaunchedEffect(done) { if (done) onDone() }
    var creating by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }

    ScreenScaffold(title = if (creating) "Create account" else "Sign in", onBack = onBack, snackbar = snackbar) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("YahdSell", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Text(
                if (creating) "Buy, sell and swap with people near you." else "Welcome back.",
                style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(8.dp))
            if (creating) {
                OutlinedTextField(value = name, onValueChange = { name = it.take(60) }, label = { Text("Your name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            OutlinedTextField(
                value = email, onValueChange = { email = it.trim() }, label = { Text("Email") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
            )
            PasswordField(password, { password = it }, if (creating) "Password (8+ characters)" else "Password")
            Button(
                onClick = { if (creating) viewModel.register(name, email, password) else viewModel.signIn(email, password) },
                enabled = !busy, modifier = Modifier.fillMaxWidth().height(48.dp)
            ) {
                if (busy) CircularProgressIndicator(Modifier.height(20.dp), strokeWidth = 2.dp) else Text(if (creating) "Create account" else "Sign in")
            }
            TextButton(onClick = { creating = !creating }) {
                Text(if (creating) "Already have an account? Sign in" else "New here? Create an account")
            }
            if (!creating) TextButton(onClick = onForgot) { Text("Forgot password?") }
        }
    }
}

@Composable
fun ForgotPasswordScreen(onDone: () -> Unit, onBack: () -> Unit, viewModel: AuthViewModel = hiltViewModel()) {
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val done by viewModel.done.collectAsStateWithLifecycle()
    val codeSent by viewModel.codeSent.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessagesEffect(viewModel.messages, snackbar)
    LaunchedEffect(done) { if (done) onDone() }
    var email by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }

    ScreenScaffold(title = "Reset password", onBack = onBack, snackbar = snackbar) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!viewModel.resetEnabled) {
                Text(
                    "Password reset by email isn't switched on for this app yet. Ask the app's admin to reset it for you.",
                    style = MaterialTheme.typography.bodyLarge
                )
                return@Column
            }
            Text("We'll email you a 6-digit code.", style = MaterialTheme.typography.bodyLarge)
            OutlinedTextField(
                value = email, onValueChange = { email = it.trim() }, label = { Text("Email") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), enabled = !codeSent,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
            )
            if (!codeSent) {
                Button(onClick = { viewModel.sendCode(email) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Send code") }
            } else {
                OutlinedTextField(
                    value = code, onValueChange = { code = it.filter(Char::isDigit).take(6) }, label = { Text("6-digit code") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                )
                PasswordField(password, { password = it }, "New password (8+ characters)")
                Button(onClick = { viewModel.reset(email, code, password) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Set new password") }
                TextButton(onClick = { viewModel.sendCode(email) }, enabled = !busy) { Text("Send a new code") }
            }
        }
    }
}
