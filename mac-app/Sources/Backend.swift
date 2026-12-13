import Foundation
import Combine

struct DriveInfo: Decodable, Identifiable {
    let key: String
    let label: String
    let present: Bool
    let ticked: Bool
    var id: String { key }
}

struct DeviceInfo: Decodable, Identifiable {
    let id: String
    let name: String
    let role: String
    let drive: String
    let folder: String
    let seen: Double
}

struct ActivityItem: Decodable {
    let time: Double
    let device: String
    let action: String
    let path: String
}

struct ServerState: Decodable {
    var running = false
    var url = ""
    var tailscale = false
    var autoStart = true
    var requirePairing = true
    var drives: [DriveInfo] = []
    var devices: [DeviceInfo] = []
    var activity: [ActivityItem] = []
    var passes: [PassInfo] = []
    var version = ""
    var online: Int?
    var shareUsage = true
    var update: UpdateInfo?
}

struct PairCode: Decodable, Identifiable {
    let role: String
    let code: String
    let link: String
    let url: String
    let expires: Double
    var id: String { code }
}

private struct Message: Decodable {
    let type: String
    let line: String?
    let text: String?
    let size: Int?
}

/// Runs the Python engine and keeps what it reports.
final class Backend: ObservableObject {
    static let shared = Backend()

    @Published var state = ServerState()
    @Published var log: [String] = []
    @Published var code: PairCode?
    @Published var problem: String?
    @Published var pass: NewPass?
    @Published var passStep = PassStep.choosing
    var passRequest: [String: Any] = [:]

    private var process: Process?
    private var input: FileHandle?
    private var buffer = Data()

    func start() {
        guard process == nil else { return }
        // The engine is packed inside the app, with its own copy of Python
        guard let engine = Bundle.main.resourceURL?.appendingPathComponent("engine/engine"),
              FileManager.default.isExecutableFile(atPath: engine.path) else {
            problem = "This copy of Drive Cloud is incomplete. Build or download it again."
            return
        }
        let task = Process()
        task.executableURL = engine
        var environment = ProcessInfo.processInfo.environment
        environment["PYTHONUTF8"] = "1"
        task.environment = environment

        let toPython = Pipe()
        let fromPython = Pipe()
        task.standardInput = toPython
        task.standardOutput = fromPython
        fromPython.fileHandleForReading.readabilityHandler = { [weak self] handle in
            let data = handle.availableData
            if data.isEmpty {
                handle.readabilityHandler = nil
                return
            }
            DispatchQueue.main.async { self?.receive(data) }
        }
        task.terminationHandler = { [weak self] _ in
            DispatchQueue.main.async {
                self?.state.running = false
                self?.process = nil
                self?.problem = "The server stopped unexpectedly. Quit Drive Cloud and open it again."
            }
        }
        do {
            try task.run()
            process = task
            input = toPython.fileHandleForWriting
        } catch {
            problem = "Could not start the server: \(error.localizedDescription)"
        }
    }

    func stop() {
        process?.terminationHandler = nil
        // Closing the pipe tells the engine to stop sharing and end
        try? input?.close()
        // It normally leaves at once; never let it hold up quitting
        if let task = process {
            DispatchQueue.global().asyncAfter(deadline: .now() + 3) {
                if task.isRunning { task.terminate() }
            }
            task.waitUntilExit()
        }
        process = nil
    }

    func send(_ message: [String: Any]) {
        guard let input, var data = try? JSONSerialization.data(withJSONObject: message) else { return }
        data.append(10)
        try? input.write(contentsOf: data)
    }

    private func receive(_ data: Data) {
        buffer.append(data)
        while let end = buffer.firstIndex(of: 10) {
            let line = Data(buffer[buffer.startIndex..<end])
            buffer.removeSubrange(buffer.startIndex...end)
            read(line)
        }
    }

    private func read(_ line: Data) {
        let decoder = JSONDecoder()
        guard let message = try? decoder.decode(Message.self, from: line) else { return }
        switch message.type {
        case "state":
            if let new = try? decoder.decode(ServerState.self, from: line) {
                // A phone joining means the code on screen has been used
                if code != nil && new.devices.count > state.devices.count { code = nil }
                state = new
            }
        case "log":
            log.append(message.line ?? "")
            if log.count > 200 { log.removeFirst(log.count - 200) }
        case "code":
            code = try? decoder.decode(PairCode.self, from: line)
        case "problem":
            passStep = .choosing
            problem = message.text
        case "pass":
            pass = try? decoder.decode(NewPass.self, from: line)
            passStep = .ready
        case "need_tunnel":
            passStep = .needsDownload(message.size ?? 0)
        case "tunnel_ready":
            send(passRequest)
        default:
            break
        }
    }
}
