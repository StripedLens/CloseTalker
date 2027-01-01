package com.closetalker.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.closetalker.android.ui.theme.CloseTalkerColors
import com.closetalker.android.ui.theme.CloseTalkerSpacing

/** First launch: a name and Bluetooth access are all the app needs. */
@Composable
internal fun OnboardingScreen(state: AppUiState, actions: AppActions) {
    // The field keeps its own text. Sending it out and back can repeat letters while typing fast.
    var name by rememberSaveable { mutableStateOf(state.onboarding.displayNameDraft) }
    Scaffold(
        containerColor = CloseTalkerColors.Background,
        contentWindowInsets = CloseTalkerWindowInsets.scaffoldContentInsets,
        bottomBar = {
            Surface(color = CloseTalkerColors.Surface) {
                Column {
                    HorizontalDivider(color = CloseTalkerColors.Divider)
                    PrimaryButton(
                        text = "Continue",
                        onClick = actions::finishOnboarding,
                        enabled = name.isNotBlank(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .windowInsetsPadding(CloseTalkerWindowInsets.bottomBarWithImeInsets)
                            .padding(CloseTalkerSpacing.lg),
                    )
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = CloseTalkerSpacing.lg, vertical = CloseTalkerSpacing.xl),
            verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.xl),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.sm)) {
                Text(
                    "Chat with people nearby",
                    style = MaterialTheme.typography.headlineLarge,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    "Messages go straight from phone to phone. No account, internet or signal needed.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = CloseTalkerColors.OnSurfaceMuted,
                )
            }

            val prompt = state.invitePrompt
            if (prompt is InvitePrompt.Confirm) {
                Notice(
                    tone = NoticeTone.INFO,
                    message = "Finish setup to chat with ${prompt.invite.displayName}.",
                )
            }

            AppCard {
                SectionTitle("What should people call you?")
                NameField(
                    value = name,
                    onValueChange = {
                        name = it
                        actions.changeNameDraft(it)
                    },
                    error = state.onboarding.displayNameError,
                )
            }

            if (state.radio.problem != null) {
                RadioProblemNotice(state, actions)
            } else {
                Notice(tone = NoticeTone.GOOD, message = "Bluetooth is ready.")
            }
        }
    }
}
