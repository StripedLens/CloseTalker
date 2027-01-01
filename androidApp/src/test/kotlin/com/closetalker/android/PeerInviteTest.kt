package com.closetalker.android

import com.closetalker.core.identity.InMemoryDeviceKeyStorage
import com.closetalker.core.identity.PeerIdentityCodec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs

class PeerInviteTest {

    private val keys = InMemoryDeviceKeyStorage().getOrCreateKeyPairs()
    private val chatKey = ByteArray(65) { if (it == 0) 4 else it.toByte() }
    private val link = PeerIdentityCodec.encodeQrPayload(keys, "Sam Lee", chatKey)

    @Test
    fun validCodeIsReady() {
        val invite = assertIs<PeerInvite.Ready>(PeerInvite.parse(link, localDeviceId = "ct-me"))
        assertEquals(keys.deviceId, invite.peerId)
        assertEquals("Sam Lee", invite.displayName)
        assertEquals(PeerIdentityCodec.derivePeerCode(keys), invite.peerCode)
        assertContentEquals(chatKey, invite.chatPublicKey)
    }

    @Test
    fun ownCodeIsRecognised() {
        assertEquals(PeerInvite.Problem.OWN_CODE, PeerInvite.parse(link, localDeviceId = keys.deviceId))
    }

    @Test
    fun codeFromAnOlderVersionAsksThemToUpdate() {
        val old = PeerIdentityCodec.encodeQrPayload(keys, "Sam Lee")
        assertEquals(PeerInvite.Problem.OLD_VERSION, PeerInvite.parse(old, localDeviceId = "ct-me"))
    }

    @Test
    fun codeWhosePartsDisagreeIsDamaged() {
        val otherCode = PeerIdentityCodec.derivePeerCode(InMemoryDeviceKeyStorage().getOrCreateKeyPairs())
        val tampered = link.replace(PeerIdentityCodec.derivePeerCode(keys), otherCode)
        assertEquals(PeerInvite.Problem.DAMAGED, PeerInvite.parse(tampered, localDeviceId = "ct-me"))
    }

    @Test
    fun unrelatedCodesAreRejected() {
        listOf("", "https://example.com", "closetalker://v1/peer", "closetalker://v1/peer?code=CT-1234-AB", "WIFI:S:home;;")
            .forEach { assertEquals(PeerInvite.Problem.NOT_CLOSETALKER, PeerInvite.parse(it, "ct-me"), it) }
    }
}
