import Foundation
import ManagedSettings
import UserNotifications

class ShieldActionHandler: ShieldActionDelegate {
    override func handle(action: ShieldAction, for application: ApplicationToken, completionHandler: @escaping (ShieldActionResponse) -> Void) {
        finish(action, completionHandler)
    }

    override func handle(action: ShieldAction, for webDomain: WebDomainToken, completionHandler: @escaping (ShieldActionResponse) -> Void) {
        finish(action, completionHandler)
    }

    override func handle(action: ShieldAction, for category: ActivityCategoryToken, completionHandler: @escaping (ShieldActionResponse) -> Void) {
        finish(action, completionHandler)
    }

    private func finish(_ action: ShieldAction, _ completionHandler: @escaping (ShieldActionResponse) -> Void) {
        switch action {
        case .primaryButtonPressed:
            ShieldShare.pendingRoute = "/notes"
            if #available(iOS 26.5, *) {
                completionHandler(.openParentalControlsApp)
            } else {
                let content = UNMutableNotificationContent()
                content.title = "CALT notes"
                content.body = ShieldShare.noteTitle
                content.sound = .default
                let request = UNNotificationRequest(identifier: "calt.notes", content: content, trigger: nil)
                UNUserNotificationCenter.current().add(request) { _ in
                    completionHandler(.close)
                }
            }
        default:
            completionHandler(.close)
        }
    }
}
