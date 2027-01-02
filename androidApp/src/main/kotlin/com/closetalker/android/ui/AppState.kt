package com.closetalker.android.ui

import com.closetalker.android.BackgroundModeState
import com.closetalker.android.PeerInvite
import com.closetalker.android.RadioEnvironment
import com.closetalker.android.RadioFix
import com.closetalker.android.transport.BleDiagnostics
import com.closetalker.android.update.GitHubReleaseInfo
import com.closetalker.android.update.UpdateUiState
import com.closetalker.core.messaging.DirectChatUiSnapshot
import com.closetalker.core.onboarding.OnboardingUiState

/** A question or message about a scanned code. */
sealed interface InvitePrompt {
    data class Confirm(val invite: PeerInvite.Ready) : InvitePrompt

    /** This person was verified before with a different key. */
    data class KeyConflict(val invite: PeerInvite.Ready) : InvitePrompt
    data class Failed(val problem: PeerInvite.Problem) : InvitePrompt
}

data class AppUiState(
    val onboarding: OnboardingUiState,
    val chat: DirectChatUiSnapshot,
    val radio: RadioEnvironment,
    val bluetooth: BleDiagnostics,
    val update: UpdateUiState,
    val invitePrompt: InvitePrompt?,
    val background: BackgroundModeState,
)

interface AppActions {
    fun changeNameDraft(name: String)
    fun finishOnboarding()
    fun saveDisplayName(name: String)
    fun fixRadio(fix: RadioFix)
    fun openCode(raw: String)

    /** Returns a message when nobody could be found, or null once a chat is open. */
    fun findByCode(input: String): String?
    fun acceptInvite()
    fun dismissInvite()
    fun openChat(peerId: String)
    fun closeChat()
    fun sendMessage(body: String)
    fun retryMessage(messageId: String)
    fun resetIdentity()
    fun setBackgroundMode(enabled: Boolean)
    fun dismissBackgroundOffer()
    fun openNotificationSettings()
    fun allowBackgroundBattery()
    fun checkForUpdates()
    fun downloadUpdate(release: GitHubReleaseInfo)
    fun installUpdate()
    fun dismissUpdatePrompt()
}
