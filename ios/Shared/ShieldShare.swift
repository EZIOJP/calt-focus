import Foundation

enum ShieldShare {
    static let suite = "group.com.calt.ios"
    static var defaults: UserDefaults { UserDefaults(suiteName: suite) ?? .standard }

    static var noteTitle: String {
        get { defaults.string(forKey: "noteTitle") ?? "Open notes" }
        set { defaults.set(newValue, forKey: "noteTitle") }
    }

    static var noteExcerpt: String {
        get { defaults.string(forKey: "noteExcerpt") ?? "Focus time. Open CALT notes and keep studying." }
        set { defaults.set(newValue, forKey: "noteExcerpt") }
    }

    static var pendingRoute: String {
        get { defaults.string(forKey: "pendingRoute") ?? "" }
        set { defaults.set(newValue, forKey: "pendingRoute") }
    }

    static var blocked: Bool {
        get { defaults.bool(forKey: "blocked") }
        set { defaults.set(newValue, forKey: "blocked") }
    }

    static var profile: String {
        get { defaults.string(forKey: "profile") ?? "focus" }
        set { defaults.set(newValue, forKey: "profile") }
    }
}
