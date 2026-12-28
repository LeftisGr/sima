import CryptoKit
import Foundation
import Security
import SimaCore

struct Contact: Codable, Hashable, Identifiable {
    var name: String
    var number: String
    var id: String { number }
}

/// Our own open call for help.
struct ActiveSos: Codable, Equatable {
    var incidentId: UInt64?
    var category: UInt8
    var sharing: LocationSharing
    var startedAt: Int64
    var floor: Int?
    var people: Int?
}

/// Everything the person chose. Small, so it is written whole on every change.
struct Prefs: Codable, Equatable {
    var onboarded = false
    /// Exercise mode: every signal is marked as a test. On until the app leaves testing.
    var drill = true
    var language: String? = nil
    var meshOn = true
    var sharing: LocationSharing = .exact
    var contacts: [Contact] = []
    var sos: ActiveSos? = nil
    var safeId: UInt64? = nil
}

/// Files in the app's own folder, encrypted with a key that never leaves this iPhone's keychain and is not in
/// backups. "Until first unlock", so that Bluetooth can still relay after a restart in a locked pocket.
enum Store {
    private static var folder: URL {
        let url = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("sima")
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        var u = url
        try? u.setResourceValues(values)
        return url
    }

    static func loadPrefs() -> Prefs {
        guard let data = read("prefs"), let p = try? JSONDecoder().decode(Prefs.self, from: data) else { return Prefs() }
        return p
    }

    static func save(_ prefs: Prefs) {
        if let data = try? JSONEncoder().encode(prefs) { write("prefs", data) }
    }

    static func loadNode() -> [UInt8]? { read("node").map { [UInt8]($0) } }
    static func save(node bytes: [UInt8]) { write("node", Data(bytes)) }

    static func wipe() {
        try? FileManager.default.removeItem(at: folder)
        SecItemDelete(keyQuery as CFDictionary)
    }

    // MARK: encryption

    private static func write(_ name: String, _ plain: Data) {
        guard let key = key(), let sealed = try? AES.GCM.seal(plain, using: key).combined else { return }
        try? sealed.write(to: folder.appendingPathComponent(name), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    private static func read(_ name: String) -> Data? {
        guard let data = try? Data(contentsOf: folder.appendingPathComponent(name)), let key = key(),
              let box = try? AES.GCM.SealedBox(combined: data) else { return nil }
        return try? AES.GCM.open(box, using: key)
    }

    private static let keyQuery: [String: Any] = [
        kSecClass as String: kSecClassGenericPassword,
        kSecAttrService as String: "app.blacktree.sima",
        kSecAttrAccount as String: "storage",
    ]

    private static var cached: SymmetricKey?

    private static func key() -> SymmetricKey? {
        if let cached { return cached }
        var query = keyQuery
        query[kSecReturnData as String] = true
        var item: CFTypeRef?
        if SecItemCopyMatching(query as CFDictionary, &item) == errSecSuccess, let data = item as? Data {
            cached = SymmetricKey(data: data)
            return cached
        }
        let fresh = SymmetricKey(size: .bits256)
        var add = keyQuery
        add[kSecValueData as String] = fresh.withUnsafeBytes { Data($0) }
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        guard SecItemAdd(add as CFDictionary, nil) == errSecSuccess else { return nil }
        cached = fresh
        return fresh
    }
}
