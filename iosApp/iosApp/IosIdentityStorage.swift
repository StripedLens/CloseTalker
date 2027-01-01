import Foundation
import Security
import Shared

/// iOS Keychain-backed `DeviceKeyStorage` storing Ed25519 and X25519 private keys locally
/// with `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly` (never synced to iCloud).
/// Private keys never leave Keychain or appear in logs, backups, or UI state.
final class IosKeychainDeviceKeyStorage: DeviceKeyStorage {
    private let service: String
    private let edSeedAccount = "closetalker.identity.ed25519.seed.v1"
    private let xPrivAccount = "closetalker.identity.x25519.private.v1"
    private var cachedPublicKeys: DevicePublicKeys?

    init(service: String = "com.closetalker.ios.identity") {
        self.service = service
    }

    func loadPublicKeys() -> DevicePublicKeys? {
        if let cached = cachedPublicKeys {
            return cached
        }
        guard
            var edSeedData = readKeychainData(account: edSeedAccount),
            var xPrivData = readKeychainData(account: xPrivAccount)
        else {
            return nil
        }
        defer {
            edSeedData.resetBytes(in: 0..<edSeedData.count)
            xPrivData.resetBytes(in: 0..<xPrivData.count)
        }
        let edPub = Ed25519.shared.publicFromSeed(seed: edSeedData.toKotlinByteArray())
        let xPub = X25519.shared.publicFromPrivate(privateKey: xPrivData.toKotlinByteArray())
        let keys = DevicePublicKeys(
            ed25519PublicKey: edPub,
            x25519PublicKey: xPub,
            hardwareBacked: true
        )
        cachedPublicKeys = keys
        return keys
    }

    func getOrCreateKeyPairs() -> DevicePublicKeys {
        if let existing = loadPublicKeys() {
            return existing
        }
        let edSeed = Ed25519.shared.generateSeed()
        let xPriv = X25519.shared.generatePrivateKey()
        var edSeedData = edSeed.toData()
        var xPrivData = xPriv.toData()
        defer {
            edSeedData.resetBytes(in: 0..<edSeedData.count)
            xPrivData.resetBytes(in: 0..<xPrivData.count)
        }
        saveKeychainData(edSeedData, account: edSeedAccount)
        saveKeychainData(xPrivData, account: xPrivAccount)

        let edPub = Ed25519.shared.publicFromSeed(seed: edSeed)
        let xPub = X25519.shared.publicFromPrivate(privateKey: xPriv)
        let keys = DevicePublicKeys(
            ed25519PublicKey: edPub,
            x25519PublicKey: xPub,
            hardwareBacked: true
        )
        cachedPublicKeys = keys
        return keys
    }

    func signWithEd25519(message: KotlinByteArray) -> KotlinByteArray {
        guard var edSeedData = readKeychainData(account: edSeedAccount) else {
            fatalError("Ed25519 keypair has not been initialized in iOS Keychain")
        }
        defer { edSeedData.resetBytes(in: 0..<edSeedData.count) }
        return Ed25519.shared.sign(seed: edSeedData.toKotlinByteArray(), message: message)
    }

    func agreeX25519(peerPublicKey: KotlinByteArray) -> KotlinByteArray {
        guard var xPrivData = readKeychainData(account: xPrivAccount) else {
            fatalError("X25519 keypair has not been initialized in iOS Keychain")
        }
        defer { xPrivData.resetBytes(in: 0..<xPrivData.count) }
        return X25519.shared.sharedSecret(
            privateKey: xPrivData.toKotlinByteArray(),
            peerPublicKey: peerPublicKey
        )
    }

    func deleteKeys() {
        cachedPublicKeys = nil
        deleteKeychainItem(account: edSeedAccount)
        deleteKeychainItem(account: xPrivAccount)
    }

    func hasKeys() -> Bool {
        loadPublicKeys() != nullOrNil
    }

    func isHardwareBacked() -> Bool {
        true
    }

    private var nullOrNil: DevicePublicKeys? { nil }

    private func saveKeychainData(_ data: Data, account: String) {
        deleteKeychainItem(account: account)
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
            kSecAttrSynchronizable as String: kCFBooleanFalse as Any,
            kSecValueData as String: data,
        ]
        SecItemAdd(query as CFDictionary, nil)
    }

    private func readKeychainData(account: String) -> Data? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: kCFBooleanTrue as Any,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var result: AnyObject?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        guard status == errSecSuccess, let data = result as? Data else {
            return nil
        }
        return data
    }

    private func deleteKeychainItem(account: String) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
        SecItemDelete(query as CFDictionary)
    }
}

/// Offline-only iOS `LocalIdentityStore` persisting public profile metadata and
/// onboarding completion state in local `UserDefaults`.
final class IosLocalIdentityStore: LocalIdentityStore {
    private let defaults: UserDefaults
    private let prefix: String

    init(defaults: UserDefaults = .standard, prefix: String = "closetalker.identity.") {
        self.defaults = defaults
        self.prefix = prefix
    }

    func getIdentity() -> LocalIdentity? {
        guard
            let deviceId = defaults.string(forKey: key("device_id")), !deviceId.isEmpty,
            let displayName = defaults.string(forKey: key("display_name")), !displayName.isEmpty,
            let fingerprint = defaults.string(forKey: key("fingerprint")), !fingerprint.isEmpty
        else {
            return nil
        }
        let createdAt = Int64(defaults.integer(forKey: key("created_at")))
        return LocalIdentity(
            deviceId: deviceId,
            displayName: displayName,
            publicKeyFingerprint: fingerprint,
            createdAtEpochMs: max(0, createdAt),
            ed25519PublicKeyHex: defaults.string(forKey: key("ed25519_pub_hex")) ?? "",
            x25519PublicKeyHex: defaults.string(forKey: key("x25519_pub_hex")) ?? "",
            peerCode: defaults.string(forKey: key("peer_code")) ?? "",
            hardwareBacked: defaults.bool(forKey: key("hardware_backed")),
            onboardingCompleted: defaults.bool(forKey: key("onboarding_completed"))
        )
    }

    func saveIdentity(identity: LocalIdentity) {
        defaults.set(identity.deviceId, forKey: key("device_id"))
        defaults.set(identity.displayName, forKey: key("display_name"))
        defaults.set(identity.publicKeyFingerprint, forKey: key("fingerprint"))
        defaults.set(Int(identity.createdAtEpochMs), forKey: key("created_at"))
        defaults.set(identity.ed25519PublicKeyHex, forKey: key("ed25519_pub_hex"))
        defaults.set(identity.x25519PublicKeyHex, forKey: key("x25519_pub_hex"))
        defaults.set(identity.peerCode, forKey: key("peer_code"))
        defaults.set(identity.hardwareBacked, forKey: key("hardware_backed"))
        defaults.set(identity.onboardingCompleted, forKey: key("onboarding_completed"))
    }

    func clearIdentity() {
        let keys = [
            "device_id", "display_name", "fingerprint", "created_at",
            "ed25519_pub_hex", "x25519_pub_hex", "peer_code",
            "hardware_backed", "onboarding_completed",
        ]
        keys.forEach { defaults.removeObject(forKey: key($0)) }
    }

    func hasIdentity() -> Bool {
        getIdentity() != nil
    }

    private func key(_ suffix: String) -> String {
        "\(prefix)\(suffix)"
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
