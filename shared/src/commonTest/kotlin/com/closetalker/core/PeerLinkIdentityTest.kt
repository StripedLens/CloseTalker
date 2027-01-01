package com.closetalker.core

import com.closetalker.core.crypto.InMemoryNoiseKeyStorage
import com.closetalker.core.identity.InMemoryDeviceKeyStorage
import com.closetalker.core.identity.PeerIdentityCodec
import com.closetalker.core.identity.QrCodeMatrix
import com.closetalker.core.transport.BleAddressBook
import com.closetalker.core.transport.DuplicateLinkPolicy
import com.closetalker.core.transport.PeerHello
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PeerLinkIdentityTest {
    private val keys = InMemoryDeviceKeyStorage().getOrCreateKeyPairs()
    private val chatKey = InMemoryNoiseKeyStorage().getOrCreateStaticPublicKey()

    @Test
    fun helloRoundTripsIncludingEmojiNames() {
        val hello = PeerHello(keys.deviceId, "Zoë 🎒")
        assertEquals(hello, PeerHello.decode(hello.encode()))
        val longest = PeerHello("x".repeat(128), "🎒".repeat(64)).encode()
        assertTrue(longest.size <= PeerHello.MAX_ENCODED_BYTES)
        assertNotNull(PeerHello.decode(longest))
    }

    @Test
    fun malformedHellosAreRejected() {
        val good = PeerHello("ct-1", "Sam").encode()
        for (length in 0 until good.size) assertNull(PeerHello.decode(good.copyOf(length)))
        assertNull(PeerHello.decode(good.copyOf().also { it[2] = 9 }))
        assertNull(PeerHello.decode(good.copyOf().also { it[3] = 0 }))
        assertNull(PeerHello.decode(good.copyOf().also { it[3] = -1 }))
        assertNull(PeerHello.decode(good.copyOf().also { it[4] = ' '.code.toByte() }))
        assertNull(PeerHello.decode(ByteArray(PeerHello.MAX_ENCODED_BYTES + 1)))
    }

    @Test
    fun namesCannotHideControlOrDirectionCharacters() {
        assertEquals("Samevil", PeerHello.cleanDisplayName(" Sam\u202Eevil\n"))
        assertEquals("Nearby phone", PeerHello.cleanDisplayName("\u0000 \u2066"))
        assertEquals(64, PeerHello.cleanDisplayName("a".repeat(500)).length)
    }

    @Test
    fun qrCarriesTheChatKeyAndOldCodesStillParse() {
        val parsed = assertNotNull(
            PeerIdentityCodec.parseAndVerifyQrPayload(PeerIdentityCodec.encodeQrPayload(keys, "Sam Lee", chatKey)),
        )
        assertTrue(parsed.isCodeVerified)
        assertContentEquals(chatKey, parsed.chatPublicKey)
        assertEquals(keys.deviceId, parsed.deviceId)
        assertEquals("Sam Lee", parsed.displayName)

        val old = assertNotNull(PeerIdentityCodec.parseAndVerifyQrPayload(PeerIdentityCodec.encodeQrPayload(keys, "Sam")))
        assertNull(old.chatPublicKey)
    }

    @Test
    fun longNamesAreShortenedToFitTheQrCode() {
        for (name in listOf("a".repeat(64), "é".repeat(64), "🎒".repeat(32), "Sam ".repeat(16))) {
            for (key in listOf(chatKey, null)) {
                val payload = PeerIdentityCodec.encodeQrPayload(keys, name, key)
                QrCodeMatrix.encode(payload)
                val parsed = assertNotNull(PeerIdentityCodec.parseAndVerifyQrPayload(payload))
                assertTrue(name.startsWith(parsed.displayName), "Shortened name must not contain broken characters")
            }
        }
    }

    @Test
    fun hostileLinksAreRejected() {
        val good = PeerIdentityCodec.encodeQrPayload(keys, "Sam", chatKey)
        assertNull(PeerIdentityCodec.parseAndVerifyQrPayload(good + "a".repeat(2_000)))
        assertNull(PeerIdentityCodec.parseAndVerifyQrPayload(good.replace("closetalker://v1/peer", "https://evil.test/peer")))
        assertNull(PeerIdentityCodec.parseAndVerifyQrPayload(good.replace("&k=", "&k=AAAA")))
        assertNull(PeerIdentityCodec.parseAndVerifyQrPayload(good.replace(Regex("&k=[^&]*"), "&k=!!")))
        // Swapping in someone else's identity keys no longer matches the code.
        val other = InMemoryDeviceKeyStorage().getOrCreateKeyPairs()
        val mixed = good.replace(Regex("&ed=[^&]*"), Regex("&ed=[^&]*").find(PeerIdentityCodec.encodeQrPayload(other, "x"))!!.value)
        assertFalse(assertNotNull(PeerIdentityCodec.parseAndVerifyQrPayload(mixed)).isCodeVerified)
    }

    @Test
    fun typedCodeCanBeMatchedToANearbyDeviceId() {
        assertEquals(PeerIdentityCodec.derivePeerCode(keys), PeerIdentityCodec.peerCodeForDeviceId(keys.deviceId))
        assertNull(PeerIdentityCodec.peerCodeForDeviceId("android-local"))
        assertNull(PeerIdentityCodec.peerCodeForDeviceId("ct-zzzzzzzzzzzzzzzzzzzzzzzz"))
    }

    @Test
    fun addressBookFollowsAPhoneThatChangesAddress() {
        val book = BleAddressBook()
        val sam = PeerHello("ct-sam", "Sam")
        assertTrue(book.shouldProbe("AA", 0L))
        book.onIdentified("AA", sam)
        assertFalse(book.shouldProbe("AA", 0L))
        book.onIdentified("BB", sam)
        assertEquals("BB", book.addressFor("ct-sam"))
        book.forget("BB")
        assertEquals("AA", book.addressFor("ct-sam"))
    }

    @Test
    fun failedProbesBackOffAndTablesStayBounded() {
        val book = BleAddressBook(maxEntries = 3)
        book.onProbeFailed("AA", 0L)
        assertFalse(book.shouldProbe("AA", 2_999L))
        assertTrue(book.shouldProbe("AA", 3_000L))
        repeat(50) { book.onProbeFailed("AA", 0L) }
        assertTrue(book.shouldProbe("AA", 30_000L))
        repeat(10) { book.onIdentified("addr$it", PeerHello("ct-$it", "n")) }
        assertNull(book.identityFor("addr0"))
        assertNotNull(book.identityFor("addr9"))
    }

    @Test
    fun bothPhonesKeepTheSameLinkWhenTheyDialAtOnce() {
        // "a" and "b" dial each other; each phone sees one link it dialed and one it accepted.
        val ageMs = 200L
        val aKeepsOwn = !DuplicateLinkPolicy.shouldReplace("a", "b", newLinkDialedLocally = false, existingLinkAgeMs = ageMs)
        val bSwitchesToAs = DuplicateLinkPolicy.shouldReplace("b", "a", newLinkDialedLocally = false, existingLinkAgeMs = ageMs)
        assertTrue(aKeepsOwn)
        assertTrue(bSwitchesToAs)
        assertTrue(DuplicateLinkPolicy.shouldReplace("a", "b", newLinkDialedLocally = false, existingLinkAgeMs = 60_000L))
    }
}

class OrderedFrameTrackerBoundTest {
    @Test
    fun framesHeldBehindAGapAreCapped() {
        val tracker = com.closetalker.core.transport.OrderedFrameTracker()
        for (sequence in 1L..500L) {
            tracker.acceptInbound(
                com.closetalker.core.transport.OrderedTransportFrame(
                    frameType = com.closetalker.core.transport.FrameType.DATA,
                    sessionId = "s",
                    senderId = "a",
                    recipientId = "b",
                    sequenceNumber = sequence,
                    payload = byteArrayOf(1),
                    hopCount = 1,
                    maxHops = 1,
                ),
            )
        }
        assertEquals(com.closetalker.core.transport.OrderedFrameTracker.MAX_PENDING_OUT_OF_ORDER, tracker.pendingOutOfOrderCount())
    }
}
