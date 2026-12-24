import CryptoKit
import Foundation
import HermodPhone
import Security

/// This phone's key. The guarded chip of an iPhone makes no key of the kind that a house uses, so the key is kept in
/// the keychain: on this device alone, readable while it is unlocked, and in no backup.
enum Keys {
    private static let kept: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: "org.wyrdsekai.hermod.phone", kSecAttrAccount as String: "key"]
    private static let travelsAs = Data([0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00])
    /// The 32 bytes of the key that was made last and is not kept yet: it is kept once the house has taken the answer.
    private(set) static var made: Data?

    private static func held(_ key: Curve25519.Signing.PrivateKey) -> PhoneKey {
        HeldKey(spki: travelsAs + key.publicKey.rawRepresentation) { message in (try? key.signature(for: message)) ?? Data() }
    }

    /// Whatever makes keys here, for the library: a new one, or the one that follows from somebody's words.
    static let maker = HeldKeys(makes: {
        let key = Curve25519.Signing.PrivateKey()
        made = key.rawRepresentation
        return held(key)
    }, follows: { seed in
        made = seed
        return held(try! Curve25519.Signing.PrivateKey(rawRepresentation: seed))
    })

    /// Whether a signature is good, for the library, which reads by it whom a name of the house stands for.
    static let checks = HeldChecks { spki, message, signature in
        guard spki.count == 44, spki.prefix(12) == travelsAs, let key = try? Curve25519.Signing.PublicKey(rawRepresentation: Data(spki.suffix(32))) else { return false }
        return KotlinBoolean(bool: key.isValidSignature(signature, for: message))
    }

    /// Keep the key that was made last.
    static func keep() {
        guard let made else { return }
        SecItemDelete(kept as CFDictionary)
        var item = kept
        item[kSecValueData as String] = made
        item[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        SecItemAdd(item as CFDictionary, nil)
        self.made = nil
    }

    static func held() -> PhoneKey? {
        var query = kept
        query[kSecReturnData as String] = true
        var found: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &found) == errSecSuccess, let raw = found as? Data, let key = try? Curve25519.Signing.PrivateKey(rawRepresentation: raw) else { return nil }
        return held(key)
    }

    static func forget() {
        SecItemDelete(kept as CFDictionary)
        made = nil
    }
}
