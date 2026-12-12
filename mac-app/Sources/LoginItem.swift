import Foundation
import ServiceManagement

/// Opening Drive Cloud when the Mac user logs in, so sharing starts without being asked.
final class LoginItem: ObservableObject {
    static let shared = LoginItem()

    @Published private(set) var enabled = SMAppService.mainApp.status == .enabled

    func refresh() {
        enabled = SMAppService.mainApp.status == .enabled
    }

    func set(_ on: Bool) {
        do {
            if on {
                try SMAppService.mainApp.register()
            } else {
                try SMAppService.mainApp.unregister()
            }
        } catch {
            Backend.shared.problem = "Could not change open at login: \(error.localizedDescription)"
        }
        // macOS may want it switched on by hand, for instance after it was turned off there
        if on && SMAppService.mainApp.status == .requiresApproval {
            SMAppService.openSystemSettingsLoginItems()
        }
        refresh()
    }

    /// Switched on once, the first time the installed app runs. After that your choice stays.
    func enableOnFirstRun() {
        let asked = "openAtLoginSet"
        // Not from the DMG: macOS would remember a place that disappears
        guard Bundle.main.bundlePath.hasPrefix("/Applications/"),
              !UserDefaults.standard.bool(forKey: asked) else { return }
        UserDefaults.standard.set(true, forKey: asked)
        set(true)
    }
}
