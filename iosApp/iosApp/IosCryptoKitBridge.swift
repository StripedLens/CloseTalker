import CryptoKit
import Foundation
import Shared

/// Bridges Apple CryptoKit `AES.GCM` directly into the shared KMP `PlatformCrypto` layer
/// with zero third-party crypto dependencies.
final class IosCryptoKitAesGcmBridge: IosAesGcmBridge {

    static func register() {
        IosPlatformCryptoBridge.shared.aesGcmBridge = IosCryptoKitAesGcmBridge()
    }

    func encrypt(
        key: KotlinByteArray,
        nonce12: KotlinByteArray,
        associatedData: KotlinByteArray,
        plaintext: KotlinByteArray
    ) -> KotlinByteArray {
        let symKey = SymmetricKey(data: key.toData())
        let nonce = try! AES.GCM.Nonce(data: nonce12.toData())
        let sealed = try! AES.GCM.seal(
            plaintext.toData(),
            using: symKey,
            nonce: nonce,
            authenticating: associatedData.toData()
        )
        var out = Data()
        out.append(sealed.ciphertext)
        out.append(sealed.tag)
        return out.toKotlinByteArray()
    }

    func decrypt(
        key: KotlinByteArray,
        nonce12: KotlinByteArray,
        associatedData: KotlinByteArray,
        ciphertextAndTag: KotlinByteArray
    ) -> KotlinByteArray? {
        let raw = ciphertextAndTag.toData()
        guard raw.count >= 16 else { return nil }
        let ctLen = raw.count - 16
        let ciphertext = raw.prefix(ctLen)
        let tag = raw.suffix(16)

        let symKey = SymmetricKey(data: key.toData())
        guard let nonce = try? AES.GCM.Nonce(data: nonce12.toData()),
              let sealedBox = try? AES.GCM.SealedBox(nonce: nonce, ciphertext: ciphertext, tag: tag),
              let plaintext = try? AES.GCM.open(sealedBox, using: symKey, authenticating: associatedData.toData())
        else {
            return nil
        }
        return plaintext.toKotlinByteArray()
    }
}

private extension Data {
    func toKotlinByteArray() -> KotlinByteArray {
        let array = KotlinByteArray(size: Int32(count))
        for (idx, byte) in enumerated() {
            array.set(index: Int32(idx), value: Int8(bitPattern: byte))
        }
        return array
    }
}

private extension KotlinByteArray {
    func toData() -> Data {
        var data = Data(count: Int(size))
        for idx in 0..<Int(size) {
            data[idx] = UInt8(bitPattern: get(index: Int32(idx)))
        }
        return data
    }
}
