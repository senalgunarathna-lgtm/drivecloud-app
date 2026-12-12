import SwiftUI
import AppKit

@main
struct DriveCloudApp: App {
    @NSApplicationDelegateAdaptor(AppDelegate.self) private var delegate
    @StateObject private var backend = Backend.shared

    var body: some Scene {
        // Window, not WindowGroup: there is only ever one Drive Cloud window
        Window("Drive Cloud", id: "main") {
            RootView()
                .environmentObject(backend)
                .frame(minWidth: 480, idealWidth: 540, minHeight: 640, idealHeight: 760)
                .preferredColorScheme(.dark)
        }
        .windowStyle(.hiddenTitleBar)

        MenuBarExtra("Drive Cloud", systemImage: backend.state.running
                     ? "externaldrive.fill.badge.wifi" : "externaldrive") {
            MenuContent()
                .environmentObject(backend)
        }
    }
}

final class AppDelegate: NSObject, NSApplicationDelegate {
    func applicationDidFinishLaunching(_ notification: Notification) {
        Backend.shared.start()
        LoginItem.shared.enableOnFirstRun()
    }

    // Closing the window keeps sharing; Quit is in the menu bar
    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool { false }

    func applicationWillTerminate(_ notification: Notification) {
        Backend.shared.stop()
    }
}

struct MenuContent: View {
    @EnvironmentObject private var backend: Backend
    @Environment(\.openWindow) private var openWindow
    @ObservedObject private var login = LoginItem.shared

    var body: some View {
        Button("Show window") {
            openWindow(id: "main")
            NSApp.activate(ignoringOtherApps: true)
        }
        Button(backend.state.running ? "Stop server" : "Start server") {
            backend.send(["cmd": "toggle"])
        }
        Toggle("Open at login", isOn: Binding(get: { login.enabled }, set: { login.set($0) }))
        Divider()
        Button("Quit Drive Cloud") { NSApp.terminate(nil) }
    }
}
