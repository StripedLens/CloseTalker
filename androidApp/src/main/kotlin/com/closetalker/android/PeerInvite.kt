package com.closetalker.android

import com.closetalker.core.identity.PeerIdentityCodec

/** The result of reading a CloseTalker code from the scanner, the camera app or a pasted link. */
sealed interface PeerInvite {
    /** A valid code. Nothing is trusted until the user confirms. */
    class Ready(
        val peerId: String,
        val displayName: String,
        val peerCode: String,
        val chatPublicKey: ByteArray,
    ) : PeerInvite

    enum class Problem(val title: String, val message: String) : PeerInvite {
        NOT_CLOSETALKER("That's not a CloseTalker code", "Ask them to open My code in CloseTalker, then scan it."),
        DAMAGED("This code doesn't add up", "Its details don't match each other, so it can't be trusted. Ask them to show their code again."),
        OLD_VERSION("They need to update CloseTalker", "This code comes from an older version. Once they've updated, scan their new code."),
        OWN_CODE("That's your own code", "Ask the other person to show theirs."),
    }

    companion object {
        fun parse(raw: String, localDeviceId: String): PeerInvite {
            val payload = PeerIdentityCodec.parseAndVerifyQrPayload(raw) ?: return Problem.NOT_CLOSETALKER
            val chatKey = payload.chatPublicKey
            return when {
                !payload.isCodeVerified -> Problem.DAMAGED
                payload.deviceId == localDeviceId -> Problem.OWN_CODE
                chatKey == null -> Problem.OLD_VERSION
                else -> Ready(payload.deviceId, payload.displayName, payload.peerCode.uppercase(), chatKey)
            }
        }
    }
}
