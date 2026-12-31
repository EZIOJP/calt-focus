import FamilyControls
import Foundation
import ManagedSettings
import UserNotifications

@MainActor
final class BlockStore: ObservableObject {
    static let shared = BlockStore()

    @Published var authorized = false
    @Published var picking = false
    @Published var profile = "focus"
    @Published var shieldsOn = false
    @Published var selection = FamilyActivitySelection()

    private var store: ManagedSettingsStore?
    private let defaults = UserDefaults.standard

    private init() {}

    private func settingsStore() -> ManagedSettingsStore {
        if let store { return store }
        let created = ManagedSettingsStore()
        store = created
        return created
    }

    func refreshAuth() {
        authorized = AuthorizationCenter.shared.authorizationStatus == .approved
    }

    func authorize() async {
        do {
            try await AuthorizationCenter.shared.requestAuthorization(for: .individual)
        } catch {
            authorized = false
            return
        }
        refreshAuth()
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
    }

    func rememberNote(title: String, excerpt: String) {
        if !title.isEmpty { ShieldShare.noteTitle = title }
        if !excerpt.isEmpty { ShieldShare.noteExcerpt = excerpt }
    }

    func syncFromPC() async {
        let host = HostStore.host
        guard !host.isEmpty, let url = URL(string: "https://\(host)/api/blocker") else { return }
        do {
            let (data, _) = try await URLSession.shared.data(from: url)
            let json = try JSONSerialization.jsonObject(with: data) as? [String: Any]
            let profile = json?["profile"] as? String ?? "focus"
            let blocked = json?["blocked"] as? Bool ?? false
            apply(blocked: blocked, profile: profile)
        } catch {
            apply(blocked: ShieldShare.blocked, profile: ShieldShare.profile)
        }
    }

    func load(profile: String) {
        self.profile = profile
        if let data = defaults.data(forKey: key(profile)),
           let saved = try? JSONDecoder().decode(FamilyActivitySelection.self, from: data) {
            selection = saved
        } else {
            selection = FamilyActivitySelection()
        }
    }

    func saveSelection() {
        if let data = try? JSONEncoder().encode(selection) {
            defaults.set(data, forKey: key(profile))
        }
    }

    func apply(blocked: Bool, profile: String) {
        load(profile: profile)
        refreshAuth()
        guard authorized else {
            shieldsOn = false
            return
        }
        ShieldShare.blocked = blocked && profile != "free"
        ShieldShare.profile = profile
        let store = settingsStore()
        if blocked && profile != "free" {
            store.shield.applications = selection.applicationTokens.isEmpty ? nil : selection.applicationTokens
            store.shield.applicationCategories = selection.categoryTokens.isEmpty
                ? nil
                : .specific(selection.categoryTokens)
            store.shield.webDomains = selection.webDomainTokens.isEmpty ? nil : selection.webDomainTokens
            shieldsOn = !(selection.applicationTokens.isEmpty
                && selection.categoryTokens.isEmpty
                && selection.webDomainTokens.isEmpty)
        } else {
            store.clearAllSettings()
            shieldsOn = false
        }
    }

    func snapshot() -> [String: Any] {
        [
            "authorized": authorized,
            "shieldsOn": shieldsOn,
            "profile": profile,
            "apps": selection.applicationTokens.count,
            "categories": selection.categoryTokens.count,
            "sites": selection.webDomainTokens.count,
        ]
    }

    private func key(_ profile: String) -> String { "calt.block." + profile }
}
