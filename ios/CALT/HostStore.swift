import Foundation

enum HostStore {
    private static let key = "calt.ios.host"

    static var host: String {
        get { normalize(UserDefaults.standard.string(forKey: key) ?? bundledDefault) }
        set { UserDefaults.standard.set(normalize(newValue), forKey: key) }
    }

    static var isReady: Bool { !host.isEmpty }

    static var bundledDefault: String {
        guard
            let url = Bundle.main.url(forResource: "Host.default", withExtension: "json"),
            let data = try? Data(contentsOf: url),
            let json = try? JSONSerialization.jsonObject(with: data) as? [String: String]
        else { return "w3qpny.tail09c478.ts.net:8443" }
        return (json["host"] ?? "").isEmpty ? "w3qpny.tail09c478.ts.net:8443" : (json["host"] ?? "")
    }

    static func normalize(_ raw: String) -> String {
        var value = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if value.hasPrefix("https://") { value.removeFirst(8) }
        if value.hasPrefix("http://") { value.removeFirst(7) }
        while value.hasSuffix("/") { value.removeLast() }
        return value
    }
}
