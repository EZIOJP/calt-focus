import ManagedSettings
import ManagedSettingsUI
import UIKit

class ShieldConfig: ShieldConfigurationDataSource {
    override func configuration(shielding application: Application) -> ShieldConfiguration {
        shield()
    }

    override func configuration(shielding application: Application, in category: ActivityCategory) -> ShieldConfiguration {
        shield()
    }

    override func configuration(shielding webDomain: WebDomain) -> ShieldConfiguration {
        shield()
    }

    override func configuration(shielding webDomain: WebDomain, in category: ActivityCategory) -> ShieldConfiguration {
        shield()
    }

    private func shield() -> ShieldConfiguration {
        ShieldConfiguration(
            backgroundBlurStyle: .systemUltraThinMaterialDark,
            backgroundColor: UIColor(red: 0.04, green: 0.09, blue: 0.13, alpha: 1),
            title: ShieldConfiguration.Label(text: ShieldShare.noteTitle, color: .white),
            subtitle: ShieldConfiguration.Label(text: ShieldShare.noteExcerpt, color: UIColor(white: 0.78, alpha: 1)),
            primaryButtonLabel: ShieldConfiguration.Label(text: "Open notes", color: .black),
            primaryButtonBackgroundColor: UIColor(red: 0.53, green: 0.93, blue: 0.82, alpha: 1),
            secondaryButtonLabel: ShieldConfiguration.Label(text: "Close", color: UIColor(white: 0.8, alpha: 1))
        )
    }
}
