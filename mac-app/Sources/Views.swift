import SwiftUI
import AppKit
import CoreImage.CIFilterBuiltins

enum Page: String, CaseIterable, Identifiable {
    case share = "Share"
    case phones = "Phones"
    case activity = "Activity"
    var id: String { rawValue }

    var icon: String {
        switch self {
        case .share: return "externaldrive.fill"
        case .phones: return "iphone"
        case .activity: return "clock.fill"
        }
    }
}

struct RootView: View {
    @EnvironmentObject private var backend: Backend
    @State private var page = Page.share
    @State private var inviting = false
    @State private var passing = false
    @Namespace private var pill

    var body: some View {
        ZStack {
            Backdrop()
            VStack(alignment: .leading, spacing: 12) {
                header
                switch page {
                case .share: ShareView()
                case .phones: PhonesView(inviting: $inviting, passing: $passing)
                case .activity: ActivityView()
                }
            }
            .padding(.horizontal, 20)
            .padding(.top, 8)
            .padding(.bottom, 92)

            VStack {
                Spacer()
                dock
            }
            .padding(.bottom, 16)
        }
        .sheet(item: $backend.code) { code in CodeSheet(code: code) }
        .sheet(isPresented: $inviting) { InviteSheet() }
        .sheet(isPresented: $passing) { PassSheet() }
        .alert("Drive Cloud", isPresented: Binding(
            get: { backend.problem != nil },
            set: { if !$0 { backend.problem = nil } }
        )) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(backend.problem ?? "")
        }
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text("Drive Cloud").font(.system(size: 30, weight: .bold))
            HStack(spacing: 7) {
                Circle()
                    .fill(backend.state.running ? Color.dcGood : Color.secondary)
                    .frame(width: 8, height: 8)
                Text(sharing).foregroundStyle(.secondary)
                Spacer()
                if let online = backend.state.online {
                    Text("\(online) online").font(.caption).foregroundStyle(Color.dcGood)
                }
            }
            if let update = backend.state.update, let page = URL(string: update.page) {
                Link("Version \(update.version) is ready. Download it", destination: page)
                    .font(.callout)
            }
        }
        .padding(.top, 14)
    }

    private var sharing: String {
        guard backend.state.running else { return "Not sharing" }
        let names = backend.state.drives.filter { $0.ticked && $0.present }.map(\.label)
        return "Sharing " + names.joined(separator: ", ")
    }

    /// The same floating bar as the phone app.
    private var dock: some View {
        HStack(spacing: 4) {
            ForEach(Page.allCases) { item in
                Button {
                    withAnimation(.spring(response: 0.35, dampingFraction: 0.75)) { page = item }
                } label: {
                    VStack(spacing: 3) {
                        Image(systemName: item.icon).font(.system(size: 17))
                        Text(item.rawValue).font(.caption)
                    }
                    .frame(width: 88, height: 48)
                    .foregroundStyle(page == item ? Color.primary : Color.secondary)
                    .background {
                        if page == item {
                            Capsule().fill(.white.opacity(0.14)).matchedGeometryEffect(id: "pill", in: pill)
                        }
                    }
                    .contentShape(Capsule())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(6)
        .liquidGlass(32)
    }
}

// MARK: - Share

struct ShareView: View {
    @EnvironmentObject private var backend: Backend
    @ObservedObject private var login = LoginItem.shared

    var body: some View {
        VStack(spacing: 12) {
            drives
            server
            serverLog
        }
    }

    private var drives: some View {
        Card {
            Text("Drives to share").foregroundStyle(.secondary)
            if backend.state.drives.isEmpty {
                Text("No external drives found").foregroundStyle(.secondary)
            }
            ForEach(backend.state.drives) { drive in
                Toggle(isOn: ticked(drive)) {
                    Label(drive.present ? drive.label : "\(drive.label) (not connected)",
                          systemImage: "externaldrive")
                }
                .toggleStyle(.switch)
            }
        }
    }

    private var server: some View {
        Card {
            Text(backend.state.running ? "Server running" : "Server stopped")
                .font(.headline)
                .foregroundStyle(backend.state.running ? Color.dcGood : Color.secondary)
            Text("Mac address").font(.caption).foregroundStyle(.secondary)
            HStack {
                Text(backend.state.url.isEmpty ? "Finding address..." : backend.state.url)
                    .font(.system(.body, design: .monospaced))
                    .foregroundStyle(Color.dcAccent)
                    .textSelection(.enabled)
                Spacer()
                Button("Copy") {
                    NSPasteboard.general.clearContents()
                    NSPasteboard.general.setString(backend.state.url, forType: .string)
                }
                .glassButton()
                .disabled(backend.state.url.isEmpty)
            }
            if !backend.state.url.isEmpty && !backend.state.tailscale {
                Text("Tailscale not found, so phones cannot connect yet.")
                    .font(.caption)
                    .foregroundStyle(.orange)
            }
            Toggle("Start automatically when a shared drive is connected", isOn: Binding(
                get: { backend.state.autoStart },
                set: { backend.send(["cmd": "set_auto", "value": $0]) }
            ))
            Toggle("Open Drive Cloud when I log in", isOn: Binding(
                get: { login.enabled },
                set: { login.set($0) }
            ))
            .onAppear { login.refresh() }
            Toggle("Count me in the anonymous user total (a random number and country)", isOn: Binding(
                get: { backend.state.shareUsage },
                set: { backend.send(["cmd": "set_usage", "value": $0]) }
            ))
            Button {
                backend.send(["cmd": "toggle"])
            } label: {
                Text(backend.state.running ? "Stop server" : "Start server")
                    .fontWeight(.semibold)
                    .frame(maxWidth: .infinity)
            }
            .controlSize(.large)
            .glassButton(prominent: true)
            .tint(Color.dcAccent)
        }
    }

    private var serverLog: some View {
        Card {
            Text("Server log").font(.caption).foregroundStyle(.secondary)
            ScrollViewReader { scroll in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 2) {
                        ForEach(Array(backend.log.enumerated()), id: \.offset) { index, line in
                            Text(line)
                                .font(.system(size: 11, design: .monospaced))
                                .textSelection(.enabled)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .id(index)
                        }
                    }
                }
                .onReceive(backend.$log) { lines in
                    DispatchQueue.main.async { scroll.scrollTo(lines.count - 1, anchor: .bottom) }
                }
            }
            .frame(minHeight: 60)
        }
    }

    private func ticked(_ drive: DriveInfo) -> Binding<Bool> {
        Binding(
            get: { drive.ticked },
            set: { on in
                var keys = backend.state.drives.filter { $0.ticked && $0.key != drive.key }.map(\.key)
                if on { keys.append(drive.key) }
                backend.send(["cmd": "set_drives", "drives": keys])
            }
        )
    }
}

// MARK: - Phones

struct PhonesView: View {
    @EnvironmentObject private var backend: Backend
    @Binding var inviting: Bool
    @Binding var passing: Bool
    @State private var removing: DeviceInfo?
    @State private var allowing: DeviceInfo?
    @State private var openingUp = false

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Button("Pair my phone") { backend.send(["cmd": "code", "role": "owner"]) }
                    .glassButton(prominent: true)
                    .tint(Color.dcAccent)
                Button("Invite a friend") { inviting = true }
                    .glassButton()
                Button("Watch pass") {
                    backend.passStep = .choosing
                    passing = true
                }
                .glassButton()
            }
            .controlSize(.large)

            Toggle("Only paired phones can connect (recommended)", isOn: Binding(
                get: { backend.state.requirePairing },
                set: { on in
                    if on {
                        backend.send(["cmd": "set_require", "value": true])
                    } else {
                        openingUp = true
                    }
                }
            ))

            if !backend.state.passes.isEmpty {
                Card {
                    HStack {
                        Text("Watching now").foregroundStyle(.secondary)
                        Spacer()
                        Button("End all") { backend.send(["cmd": "end_passes"]) }.glassButton()
                    }
                    ForEach(backend.state.passes) { guest in
                        HStack {
                            Text(guest.name)
                            Spacer()
                            Text(clockText(guest.secondsLeft)).font(.system(.caption, design: .monospaced))
                            Button("End") { backend.send(["cmd": "remove", "id": guest.id]) }.glassButton()
                        }
                    }
                }
            }

            Text("Phones with access").font(.caption).foregroundStyle(.secondary)
            ScrollView {
                VStack(spacing: 8) {
                    if backend.state.devices.isEmpty {
                        Card { Text("No phones yet. Press “Pair my phone”.").foregroundStyle(.secondary) }
                    }
                    ForEach(backend.state.devices) { device in row(device) }
                }
            }
        }
        .confirmationDialog("Turn pairing off?", isPresented: $openingUp) {
            Button("Turn pairing off", role: .destructive) {
                backend.send(["cmd": "set_require", "value": false])
            }
        } message: {
            Text("Any device on your Tailscale network will be able to read, change and delete files on the shared drives without pairing.")
        }
        .confirmationDialog("Remove this phone?", isPresented: Binding(
            get: { removing != nil }, set: { if !$0 { removing = nil } }
        ), presenting: removing) { device in
            Button("Remove \(device.name)", role: .destructive) {
                backend.send(["cmd": "remove", "id": device.id])
            }
        } message: { device in
            Text("\(device.name) will no longer be able to connect.")
        }
        .confirmationDialog("Allow changes?", isPresented: Binding(
            get: { allowing != nil }, set: { if !$0 { allowing = nil } }
        ), presenting: allowing) { device in
            Button("Allow changes") {
                backend.send(["cmd": "set_role", "id": device.id, "role": "owner"])
            }
        } message: { device in
            Text("Let \(device.name) upload, rename and delete on every shared drive?")
        }
    }

    private func row(_ device: DeviceInfo) -> some View {
        Card {
            HStack {
                VStack(alignment: .leading, spacing: 3) {
                    Text(device.name).fontWeight(.semibold)
                    Text("\(access(device)) · seen \(ago(device.seen))")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                if !device.drive.isEmpty {
                    Button(device.role == "friend" ? "Allow changes" : "Make read-only") {
                        if device.role == "friend" {
                            allowing = device
                        } else {
                            backend.send(["cmd": "set_role", "id": device.id, "role": "friend"])
                        }
                    }
                    .glassButton()
                }
                Button("Remove") { removing = device }
                    .glassButton()
            }
        }
    }

    private func access(_ device: DeviceInfo) -> String {
        if device.role == "owner" { return "Full access" }
        let drive = URL(fileURLWithPath: device.drive).lastPathComponent
        return "Read-only: " + (device.folder.isEmpty ? drive : "\(drive)/\(device.folder)")
    }

    private func ago(_ seconds: Double) -> String {
        let gap = max(0, Date().timeIntervalSince1970 - seconds)
        if gap < 90 { return "just now" }
        if gap < 3600 { return "\(Int(gap / 60)) min ago" }
        if gap < 86400 { return "\(Int(gap / 3600)) h ago" }
        return Date(timeIntervalSince1970: seconds).formatted(.dateTime.day().month())
    }
}

struct CodeSheet: View {
    let code: PairCode
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(spacing: 12) {
            Text(code.role == "owner" ? "Pair my phone" : "Invite a friend").font(.title2.bold())
            Text(code.role == "owner"
                 ? "In the phone app, tap “Scan QR code”. This phone gets full access."
                 : "Your friend installs Drive Cloud and Tailscale, and you share this Mac with them in Tailscale. Then they scan this code.")
                .font(.callout)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
            if let picture = qr(code.link) {
                Image(nsImage: picture)
                    .interpolation(.none)
                    .resizable()
                    .frame(width: 230, height: 230)
                    .padding(12)
                    .background(.white, in: RoundedRectangle(cornerRadius: 18))
            }
            Text("Or type these into the app").font(.caption).foregroundStyle(.secondary)
            Text(code.url).font(.system(.body, design: .monospaced)).foregroundStyle(Color.dcAccent)
            Text("\(code.code.prefix(3)) \(code.code.suffix(3))")
                .font(.system(size: 34, weight: .bold, design: .rounded))
            TimelineView(.periodic(from: .now, by: 1)) { context in
                let left = Int(code.expires - context.date.timeIntervalSince1970)
                Text(left > 0 ? String(format: "Works once, for %d:%02d", left / 60, left % 60)
                              : "This code has expired")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            Button("Done") { dismiss() }
                .glassButton()
                .keyboardShortcut(.defaultAction)
        }
        .padding(24)
        .frame(width: 380)
    }

    private func qr(_ text: String) -> NSImage? { qrImage(text) }
}

func qrImage(_ text: String) -> NSImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage?.transformed(by: CGAffineTransform(scaleX: 8, y: 8)),
              let image = CIContext().createCGImage(output, from: output.extent) else { return nil }
        return NSImage(cgImage: image, size: NSSize(width: output.extent.width, height: output.extent.height))
}

struct InviteSheet: View {
    @EnvironmentObject private var backend: Backend
    @Environment(\.dismiss) private var dismiss
    @State private var drive = ""
    @State private var folder = ""
    @State private var note = ""

    private var connected: [DriveInfo] {
        backend.state.drives.filter { $0.ticked && $0.present }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Invite a friend").font(.title2.bold())
            Text("Your friend can look and download, nothing else.").foregroundStyle(.secondary)
            if connected.isEmpty {
                Text("Tick and connect a drive first.")
            } else {
                // Choosing another drive forgets the folder picked on the old one
                Picker("Drive", selection: Binding(
                    get: { drive },
                    set: { drive = $0; folder = ""; note = "" }
                )) {
                    ForEach(connected) { Text($0.label).tag($0.key) }
                }
                HStack {
                    Text(folder.isEmpty ? "Whole drive" : folder).lineLimit(1)
                    Spacer()
                    Button("Choose folder") { choose() }.glassButton()
                }
                if !note.isEmpty {
                    Text(note).font(.caption).foregroundStyle(.orange)
                }
            }
            HStack {
                Button("Cancel", role: .cancel) { dismiss() }.glassButton()
                Spacer()
                Button("Create invite code") {
                    let message = ["cmd": "code", "role": "friend", "drive": drive, "folder": folder]
                    dismiss()
                    // Let this sheet close before the code sheet opens
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { backend.send(message) }
                }
                .glassButton(prominent: true)
                .tint(Color.dcAccent)
                .disabled(drive.isEmpty)
            }
        }
        .padding(24)
        .frame(width: 400)
        .onAppear { drive = connected.first?.key ?? "" }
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

// MARK: - Activity

struct ActivityView: View {
    @EnvironmentObject private var backend: Backend

    var body: some View {
        Card {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 8) {
                    if backend.state.activity.isEmpty {
                        Text("Nothing yet.").foregroundStyle(.secondary)
                    }
                    ForEach(Array(backend.state.activity.enumerated()), id: \.offset) { _, item in
                        VStack(alignment: .leading, spacing: 1) {
                            Text("\(item.device) \(item.action) \(item.path)")
                                .lineLimit(2)
                            Text(Date(timeIntervalSince1970: item.time)
                                .formatted(.dateTime.day().month().hour().minute()))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                }
            }
            .frame(maxHeight: .infinity)
        }
    }
}
