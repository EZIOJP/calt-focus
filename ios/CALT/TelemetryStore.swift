import Foundation
import UIKit

final class TelemetryStore {
    static let shared = TelemetryStore()

    private let defaults = UserDefaults.standard
    private var activeSince: Date?

    private var dayKey: String {
        let f = DateFormatter()
        f.calendar = Calendar.current
        f.dateFormat = "yyyy-MM-dd"
        return f.string(from: Date())
    }

    func markOpen() {
        rotateIfNeeded()
        defaults.set(opens + 1, forKey: "calt.tel.opens")
        resume()
    }

    func resume() {
        rotateIfNeeded()
        if activeSince == nil { activeSince = Date() }
    }

    func pause() {
        flush()
        activeSince = nil
    }

    func snapshot() -> [String: Int] {
        flush()
        return ["calt_seconds": seconds, "opens": opens]
    }

    private var seconds: Int { defaults.integer(forKey: "calt.tel.seconds") }
    private var opens: Int { defaults.integer(forKey: "calt.tel.opens") }

    private func rotateIfNeeded() {
        if defaults.string(forKey: "calt.tel.date") != dayKey {
            defaults.set(dayKey, forKey: "calt.tel.date")
            defaults.set(0, forKey: "calt.tel.seconds")
            defaults.set(0, forKey: "calt.tel.opens")
        }
    }

    private func flush() {
        rotateIfNeeded()
        guard let start = activeSince else { return }
        let add = max(0, Int(Date().timeIntervalSince(start)))
        defaults.set(seconds + add, forKey: "calt.tel.seconds")
        activeSince = Date()
    }
}
