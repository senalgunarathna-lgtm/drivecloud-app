import SwiftUI
import AppKit

struct PassInfo: Decodable, Identifiable {
    let id: String
    let name: String
    let drive: String
    let folder: String
    let secondsLeft: Int
}

struct NewPass: Decodable, Identifiable {
    let code: String
    let short: String
    let link: String
    let url: String
    let minutes: Int
    let expires: Double
    var id: String { code }
}

struct UpdateInfo: Decodable {
    let version: String
    let page: String
}

/// What the pass window is doing, from the question to the finished code.
enum PassStep: Equatable {
    case choosing
    case working
    case needsDownload(Int)
    case ready
}

func clockText(_ seconds: Int) -> String {
    let hours = seconds / 3600, minutes = seconds % 3600 / 60
    if hours > 0 { return String(format: "%d h %02d min", hours, minutes) }
    return String(format: "%d:%02d", minutes, seconds % 60)
}

struct PassSheet: View {
    @EnvironmentObject private var backend: Backend
    @Environment(\.dismiss) private var dismiss
    @State private var drive = ""
    @State private var folder = ""
    @State private var minutes = 120
    @State private var note = ""

    private var connected: [DriveInfo] {
        backend.state.drives.filter { $0.ticked && $0.present }
    }

    var body: some View {
        VStack(spacing: 12) {
            Text("Watch pass").font(.title2.bold())
            switch backend.passStep {
            case .choosing: choosing
            case .working:
                ProgressView()
                Text("Working on it. This can take a little while.").foregroundStyle(.secondary)
            case .needsDownload(let size): download(size)
            case .ready: ready
            }
        }
        .padding(24)
        .frame(width: 400)
        .onAppear { drive = connected.first?.key ?? "" }
    }

    private var choosing: some View {
        VStack(spacing: 12) {
            note_("A friend anywhere can watch what is in this drive or folder. They cannot change anything, and it stops when the time is up.")
            if connected.isEmpty {
                Text("Tick and connect a drive first.")
                Button("Close") { dismiss() }.glassButton()
            } else {
                Picker("Drive", selection: Binding(get: { drive }, set: { drive = $0; folder = ""; note = "" })) {
                    ForEach(connected) { Text($0.label).tag($0.key) }
                }
                HStack {
                    Text(folder.isEmpty ? "Whole drive" : folder).lineLimit(1)
                    Spacer()
                    Button("Choose folder") { choose() }.glassButton()
                }
                if !note.isEmpty { Text(note).font(.caption).foregroundStyle(.orange) }
                Picker("Watch time", selection: $minutes) {
                    Text("30 min").tag(30)
                    Text("2 hours").tag(120)
                    Text("3 hours").tag(180)
                    Text("12 hours").tag(720)
                }
                .pickerStyle(.segmented)
                HStack {
                    Button("Cancel", role: .cancel) { dismiss() }.glassButton()
                    Spacer()
                    Button("Create pass") { create() }
                        .glassButton(prominent: true)
                        .tint(Color.dcAccent)
                        .disabled(drive.isEmpty)
                }
            }
        }
    }

    private func download(_ size: Int) -> some View {
        VStack(spacing: 12) {
            note_("Watch passes use Cloudflare's free tunnel program, cloudflared (\(size / 1_048_576) MB). It is downloaded from Cloudflare's official GitHub page and checked before use. While a pass is open, your Mac can be reached through a temporary public address, only for watching.")
            HStack {
                Button("Cancel", role: .cancel) { dismiss() }.glassButton()
                Spacer()
                Button("Download") {
                    backend.passStep = .working
                    backend.send(["cmd": "get_tunnel"])
                }
                .glassButton(prominent: true)
                .tint(Color.dcAccent)
            }
        }
    }

    @ViewBuilder
    private var ready: some View {
        if let pass = backend.pass {
            note_("Your friend opens Drive Cloud, opens “Connect a PC” in Settings and scans this.")
            if let picture = qrImage(pass.link) {
                Image(nsImage: picture)
                    .interpolation(.none)
                    .resizable()
                    .frame(width: 220, height: 220)
                    .padding(12)
                    .background(.white, in: RoundedRectangle(cornerRadius: 18))
            }
            if pass.short.isEmpty {
                Text("Or send them this address and code").font(.caption).foregroundStyle(.secondary)
                Text(pass.url).font(.system(.caption, design: .monospaced)).textSelection(.enabled)
                Text(pass.code).font(.system(size: 30, weight: .bold, design: .rounded))
            } else {
                Text("Or they type this code").font(.caption).foregroundStyle(.secondary)
                Text("\(String(pass.short.prefix(4))) \(String(pass.short.suffix(4)))")
                    .font(.system(size: 30, weight: .bold, design: .rounded))
            }
            TimelineView(.periodic(from: .now, by: 1)) { context in
                let left = Int(pass.expires - context.date.timeIntervalSince1970)
                Text(left > 0 ? "They have \(clockText(left)) to join, then \(pass.minutes) minutes to watch"
                              : "This code has expired")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            HStack {
                Button("Copy link") {
                    NSPasteboard.general.clearContents()
                    NSPasteboard.general.setString(pass.link, forType: .string)
                }
                .glassButton()
                Button("Done") { dismiss() }.glassButton(prominent: true).tint(Color.dcAccent)
            }
        }
    }

    private func note_(_ text: String) -> some View {
        Text(text)
            .font(.callout)
            .foregroundStyle(.secondary)
            .multilineTextAlignment(.center)
            .fixedSize(horizontal: false, vertical: true)
    }

    private func create() {
        backend.passRequest = ["cmd": "pass", "drive": drive, "folder": folder, "minutes": minutes]
        backend.passStep = .working
        backend.send(backend.passRequest)
    }

    private func choose() {
        let panel = NSOpenPanel()
        panel.canChooseDirectories = true
        panel.canChooseFiles = false
        panel.directoryURL = URL(fileURLWithPath: drive)
        guard panel.runModal() == .OK, let url = panel.url else { return }
        let base = URL(fileURLWithPath: drive).standardizedFileURL.path
        let chosen = url.standardizedFileURL.path
        if chosen == base {
            folder = ""
            note = ""
        } else if chosen.hasPrefix(base + "/") {
            folder = String(chosen.dropFirst(base.count + 1))
            note = ""
        } else {
            note = "Choose a folder on the selected drive."
        }
    }
}
