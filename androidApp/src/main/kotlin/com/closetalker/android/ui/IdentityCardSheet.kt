package com.closetalker.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import com.closetalker.android.R
import com.closetalker.android.ui.theme.CloseTalkerColors
import com.closetalker.android.ui.theme.CloseTalkerSizes
import com.closetalker.android.ui.theme.CloseTalkerSpacing
import com.closetalker.android.ui.theme.CloseTalkerText
import com.closetalker.core.CoreLimits
import com.closetalker.core.onboarding.OnboardingUiState

/** "My code": the QR code other people scan, plus the user's name and identity reset. */
@Composable
fun IdentityCardScreen(
    state: OnboardingUiState,
    onSaveName: (String) -> Unit,
    onScan: () -> Unit,
    onReset: () -> Unit,
    onClose: () -> Unit,
) {
    val savedName = state.identity?.displayName ?: state.displayNameDraft
    var name by remember(savedName) { mutableStateOf(savedName) }
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    KeepScreenOn()

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Reset your identity?") },
            text = {
                Text(
                    "You'll get a new code, and everyone you've verified will need to scan it again. Messages still waiting won't be sent. Your chat history stays on this phone. You can't undo this.",
                )
            },
            confirmButton = {
                PrimaryButton(
                    text = "Reset",
                    destructive = true,
                    onClick = {
                        confirmReset = false
                        onReset()
                    },
                )
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }

    Scaffold(
        containerColor = CloseTalkerColors.Background,
        contentWindowInsets = CloseTalkerWindowInsets.scaffoldContentInsets,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(CloseTalkerWindowInsets.topBarInsets)
                    .heightIn(min = CloseTalkerSizes.topBar)
                    .padding(horizontal = CloseTalkerSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BackButton(onClose)
                Text(
                    "My code",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(CloseTalkerSpacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.lg),
        ) {
            val card = Modifier.widthIn(max = CloseTalkerSizes.contentMaxWidth)
            AppCard(modifier = card) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.sm),
                ) {
                    QrCodeView(
                        payload = state.qrPayload,
                        quietZone = CloseTalkerSizes.qrQuietZone,
                        description = "Your QR code",
                        modifier = Modifier
                            .widthIn(max = CloseTalkerSizes.qrMax)
                            .fillMaxWidth()
                            .aspectRatio(1f),
                    )
                    Text(savedName, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                    Text(state.peerCode, style = CloseTalkerText.codeLarge)
                    Text(
                        "Have them scan this with CloseTalker or their camera. To verify each other, scan theirs too.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = CloseTalkerColors.OnSurfaceMuted,
                        textAlign = TextAlign.Center,
                    )
                }
                PrimaryButton(
                    text = "Scan their code",
                    onClick = onScan,
                    icon = painterResource(R.drawable.ic_scan_code),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            AppCard(modifier = card) {
                SectionTitle("Your name")
                NameField(value = name, onValueChange = { name = it }, error = state.displayNameError)
                PrimaryButton(
                    text = "Save",
                    enabled = name.isNotBlank() && name.trim() != savedName,
                    onClick = {
                        focusManager.clearFocus()
                        onSaveName(name)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            AppCard(modifier = card) {
                SectionTitle("About this code")
                Text(
                    "It holds your name and public keys, so showing it is safe. Nobody can read your chats with it. It always points to you, though, so share it in person rather than posting it online.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = CloseTalkerColors.OnSurfaceMuted,
                )
                SecondaryButton(
                    text = "Reset identity",
                    destructive = true,
                    onClick = { confirmReset = true },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
internal fun NameField(value: String, onValueChange: (String) -> Unit, error: String?) {
    OutlinedTextField(
        value = value,
        onValueChange = { text ->
            onValueChange(text.filterNot(Char::isISOControl).take(CoreLimits.MAX_DISPLAY_NAME_LENGTH))
        },
        label = { Text("Name") },
        singleLine = true,
        isError = error != null,
        supportingText = { Text(error ?: "People nearby see this name.") },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}
