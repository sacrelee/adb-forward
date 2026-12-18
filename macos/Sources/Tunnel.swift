import Foundation
import Darwin
import Combine

struct Route: Codable, Equatable {
    var ssh = ""
    var listen = "35555"
    var adb = ""
    var port = "5555"

    var normalized: Route {
        let clean = { (s: String) in s.trimmingCharacters(in: .whitespacesAndNewlines) }
        return Route(ssh: clean(ssh), listen: clean(listen), adb: clean(adb), port: clean(port))
    }

    private static func host(_ value: String) -> Bool {
        if value.hasPrefix("["), value.hasSuffix("]") {
            var address = in6_addr()
            return inet_pton(AF_INET6, String(value.dropFirst().dropLast()), &address) == 1
        }
        if value.allSatisfy({ $0.isNumber || $0 == "." }) {
            var address = in_addr()
            return inet_pton(AF_INET, value, &address) == 1
        }
        return value.range(of: #"^[A-Za-z0-9_][A-Za-z0-9._-]{0,252}$"#, options: .regularExpression) != nil
            && !value.contains("..")
    }

    var error: String? {
        let parts = ssh.components(separatedBy: "@")
        if parts.count > 2 || (parts.count == 2 && parts[0].range(of: #"^[a-zA-Z0-9_][a-zA-Z0-9_.-]*$"#, options: .regularExpression) == nil)
            || !Self.host(parts.last ?? "") {
            return "请填写 SSH 主机或 user@host。"
        }
        if !Self.host(adb) { return "请填写 ADB 设备 IP 或主机名。" }
        for value in [listen, port] {
            guard value.count <= 5, value.allSatisfy({ $0.isNumber }), let n = UInt16(value), n > 0 else {
                return "端口范围为 1 到 65535。"
            }
        }
        return nil
    }

    var arguments: [String] {
        ["-v", "-N", "-T", "-o", "NumberOfPasswordPrompts=1",
         "-o", "StrictHostKeyChecking=ask", "-o", "FingerprintHash=sha256", "-o", "ConnectTimeout=10",
         "-o", "ConnectionAttempts=1", "-o", "ServerAliveInterval=15",
         "-o", "ServerAliveCountMax=3", "-o", "ExitOnForwardFailure=yes",
         "-o", "ControlMaster=no", "-o", "ControlPath=none", "-o", "ForkAfterAuthentication=no",
         "-R", "\(listen):\(adb):\(port)", "--", ssh]
    }
}

enum Phase: Equatable {
    case stopped, starting, active(Date), waiting(Date, String), failed(String)

    var name: String {
        switch self {
        case .stopped: return "已停止"
        case .starting: return "连接中"
        case .active: return "转发中"
        case .waiting: return "重连中"
        case .failed: return "转发失败"
        }
    }

    var reason: String? {
        switch self {
        case .waiting(_, let message), .failed(let message): return message
        default: return nil
        }
    }

    var enabled: Bool {
        switch self {
        case .stopped, .failed: return false
        default: return true
        }
    }
}

struct Backoff {
    private var index = 0
    private let steps = [2, 4, 8, 15, 30]

    mutating func next() -> TimeInterval {
        defer { index = min(index + 1, steps.count - 1) }
        return TimeInterval(steps[index])
    }
}

struct FailureReport {
    let date = Date()
    let reason: String
    let status: String
    let lines: [String]

    var details: String {
        lines.isEmpty ? "SSH 没有返回错误文本。" : lines.joined(separator: "\n")
    }

    var copyText: String {
        [date.ISO8601Format(), status, reason, details].joined(separator: "\n")
    }
}

struct SSHOutput {
    var fingerprint: String?
    var keyChanged = false
    var askedPassword = false
    var rejected = false
    var ready = false
    var problem: String?
    private(set) var errors: [String] = []
    private var fragment = Data()
    private var skippingLongLine = false
    private var inKey = false

    // Keep a bounded, in-memory tail of stderr, not the full verbose SSH trace.
    private mutating func record(_ raw: String, secret: String?) {
        if raw.contains("-----BEGIN ") { inKey = true }
        if inKey {
            if raw.contains("-----END ") { inKey = false }
            return
        }
        guard !raw.isEmpty, !raw.hasPrefix("ADBForward:"),
              !raw.hasPrefix("debug"), !raw.hasPrefix("OpenSSH_"),
              !raw.hasPrefix("Transferred:"), !raw.hasPrefix("Bytes per second:") else { return }
        var text = raw
        if let secret, !secret.isEmpty {
            text = text.replacingOccurrences(of: secret, with: "[隐藏]")
        }
        for (pattern, replacement) in [
            (#"(?i)\b(password|passwd|passphrase|token|secret|authorization|api[_-]?key)\s*[:=].*"#, "$1=[隐藏]"),
            (#"(?i)[a-z][a-z0-9+.-]*://[^\s@]+@"#, "[隐藏]@"),
            (#"(^|[\s'"])[\w.-]+@"#, "$1[用户]@"),
            (#"(?<!\S)/[^\s:]*|/Users/[^'":\r\n]+"#, "[路径]"),
            (#"[\p{Cc}\p{Cf}]"#, "")
        ] {
            text = text.replacingOccurrences(of: pattern, with: replacement, options: .regularExpression)
        }
        text = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty, text != errors.last else { return }
        errors.append(text.count > 512 ? String(text.prefix(512)) + "…" : text)
        if errors.count > 8 { errors.removeFirst() }
    }

    mutating func finish(secret: String?) {
        if !fragment.isEmpty { read(Data([10]), secret: secret) }
    }

    mutating func read(_ data: Data, secret: String? = nil) {
        fragment.append(data)
        while let end = fragment.firstIndex(of: 10) {
            if skippingLongLine || fragment.distance(from: fragment.startIndex, to: end) > 65536 {
                fragment.removeSubrange(...end)
                skippingLongLine = false
                continue
            }
            let raw = String(decoding: fragment[..<end], as: UTF8.self).trimmingCharacters(in: .newlines)
            let line = raw.lowercased()
            fragment.removeSubrange(...end)
            record(raw, secret: secret)
            let prefix = "ADBForward: host fingerprint "
            if raw.hasPrefix(prefix) {
                let hash = String(raw.dropFirst(prefix.count))
                if hash.range(of: #"^SHA256:[A-Za-z0-9+/]{43}$"#, options: .regularExpression) != nil {
                    fingerprint = hash
                }
            } else if line == "adbforward: password requested" {
                askedPassword = true
            } else if line.hasPrefix("debug1: remote forward success for: listen ") {
                ready = true
                problem = nil
                errors.removeAll()
            } else if line.contains("remote port forwarding failed") || line.contains("remote forward failure") {
                problem = "远端监听失败，请检查端口占用和转发权限。"
            } else if line.contains("remote host identification has changed") {
                keyChanged = true
                problem = "SSH 主机密钥已变化。请向管理员核实，确认前不要输入密码。"
            } else if keyChanged {
                continue
            } else if line.contains("host key verification failed") {
                problem = "请先在终端核实 SSH 主机指纹。"
            } else if line.contains("permission denied") || line.contains("authentication failed") {
                rejected = true
                problem = "SSH 认证失败，请检查密钥或 SSH Agent。"
            } else if line.contains("could not resolve hostname") {
                problem = "SSH 主机名解析失败。"
            } else if line.contains("timed out") || line.contains("timeout, server") {
                problem = "SSH 连接超时，请检查目标地址、网络和 VPN。"
            } else if line.contains("connection reset") || line.contains("connection closed") {
                problem = problem ?? "SSH 连接被远端关闭。"
            } else if line.contains("too many authentication failures") {
                problem = "SSH 认证次数过多，请检查用户和密钥配置。"
            } else if line.contains("operation not permitted") {
                problem = "SSH 访问被系统拒绝，请检查本地网络权限。"
            } else if line.contains("connection refused") && !ready {
                problem = "SSH 服务器拒绝连接。"
            } else if line.contains("network is unreachable") || line.contains("no route to host") {
                problem = "网络不可达，请检查网络。"
            }
        }
        if fragment.count > 65536 {
            fragment.removeAll()
            skippingLongLine = true
        }
    }
}

// All state transitions, including child exit and timers, run on the main queue.
@MainActor
final class Tunnel: ObservableObject {
    @Published private(set) var phase: Phase = .stopped
    @Published private(set) var route: Route
    @Published private(set) var automatic: Bool
    @Published private(set) var needsPassword = false
    @Published private(set) var pendingKey: String?
    @Published private(set) var report: FailureReport?
    var lastFailure: String? { report?.reason }
    private var exitStatus = ""
    private var approvedKey: String?
    private var password: String?
    private let defaults: UserDefaults
    private let executable: URL
    private let executablePathForAskPass: String
    private let handshakeLimit: TimeInterval
    private var child: Process?
    private var reader: DispatchSourceRead?
    private var timer: Timer?
    private var output = SSHOutput()
    private var backoff = Backoff()
    private var shutdown: (() -> Void)?
    private enum AfterExit { case stop, restart, timeout }
    private var afterExit: AfterExit?

    init(defaults: UserDefaults = .standard, executable: URL = URL(fileURLWithPath: "/usr/bin/ssh"),
         handshakeLimit: TimeInterval = 25,
         helper: URL? = nil) {
        executablePathForAskPass = (helper ?? Bundle.main.bundleURL.appendingPathComponent("Contents/Helpers/AskPass")).path
        self.defaults = defaults
        self.executable = executable
        self.handshakeLimit = handshakeLimit
        automatic = defaults.object(forKey: "autoRetry") as? Bool ?? true
        route = defaults.data(forKey: "route").flatMap { try? JSONDecoder().decode(Route.self, from: $0) } ?? Route()
    }

    func save(_ value: Route) {
        let value = value.normalized
        guard value.error == nil else { return }
        if route.ssh != value.ssh {
            password = nil
            needsPassword = false
        }
        pendingKey = nil
        approvedKey = nil
        report = nil
        route = value
        defaults.set(try? JSONEncoder().encode(value), forKey: "route")
        if phase.enabled { start() }
        else { stop() }
    }

    func confirmHost(_ fingerprint: String) {
        guard fingerprint == pendingKey else { return }
        approvedKey = fingerprint
        pendingKey = nil
        report = nil
        start()
    }

    func confirmPassword(_ value: String) {
        guard !value.isEmpty, value.utf8.count <= 1024, !value.contains(where: { $0.isNewline }) else { return }
        report = nil
        password = value
        needsPassword = false
        start()
    }

    func setAutomatic(_ value: Bool) {
        automatic = value
        defaults.set(value, forKey: "autoRetry")
        if !value, case .waiting = phase { stop() }
        if value, case .failed = phase { start() }
    }

    func start() {
        guard route.error == nil, shutdown == nil else { return }
        backoff = Backoff()
        phase = .starting
        if child != nil { terminate(then: .restart) }
        else { launch() }
    }

    func stop() {
        // A second stop must not cancel the watchdog of a terminating child.
        if child == nil { timer?.invalidate() }
        phase = .stopped
        pendingKey = nil
        approvedKey = nil
        needsPassword = false
        if child != nil { terminate(then: .stop) }
    }

    func quit(whenStopped: @escaping () -> Void) {
        password = nil
        if child == nil { stop(); whenStopped(); return }
        shutdown = whenStopped
        stop()
    }

    private func schedule(_ delay: TimeInterval, _ work: @escaping @MainActor (Tunnel) -> Void) {
        timer?.invalidate()
        let next = Timer(timeInterval: delay, repeats: false) { [weak self] _ in
            MainActor.assumeIsolated { if let self { work(self) } }
        }
        timer = next
        RunLoop.main.add(next, forMode: .common)
    }

    private func launch() {
        timer?.invalidate()
        precondition(child == nil)
        phase = .starting
        output = SSHOutput()
        exitStatus = "SSH 未启动"
        let task = Process()
        task.executableURL = executable
        // Once we know that a password is needed, keep probing in batch mode
        // without resubmitting a rejected password or reopening the prompt.
        var environment = ProcessInfo.processInfo.environment
        environment["SSH_ASKPASS"] = executablePathForAskPass
        environment["SSH_ASKPASS_REQUIRE"] = "force"
        environment["SSH_ASKPASS_PROMPT"] = nil
        environment["ADBFORWARD_APPROVED_KEY"] = approvedKey
        approvedKey = nil
        task.environment = environment
        task.arguments = ["-o", needsPassword ? "BatchMode=yes" : "BatchMode=no"] + route.arguments
        let input = Pipe()
        task.standardInput = input
        if let password {
            input.fileHandleForWriting.write(Data((password + "\n").utf8))
        }
        try? input.fileHandleForWriting.close()
        task.standardOutput = FileHandle.nullDevice
        let pipe = Pipe()
        task.standardError = pipe
        let handle = pipe.fileHandleForReading
        let fd = handle.fileDescriptor
        guard fcntl(fd, F_SETFL, O_NONBLOCK) == 0 else {
            let code = errno
            exitStatus = "POSIX \(code)"
            failed("无法读取 SSH 状态。", local: String(cString: strerror(code)))
            return
        }
        task.terminationHandler = { [weak self] process in
            DispatchQueue.main.async { self?.exited(process, fd: fd) }
        }
        do { try task.run() }
        catch {
            let detail = error as NSError
            exitStatus = "\(detail.domain) \(detail.code)"
            failed("无法启动系统 SSH。", local: detail.localizedDescription)
            return
        }
        child = task
        let source = DispatchSource.makeReadSource(fileDescriptor: fd, queue: .main)
        source.setEventHandler { [weak self, weak task] in
            guard let self, let task, self.child === task else { return }
            self.drain(fd)
        }
        source.setCancelHandler { try? handle.close() }
        reader = source
        source.resume()
        schedule(handshakeLimit) { $0.terminate(then: .timeout) }
    }

    private func drain(_ fd: Int32) {
        var buffer = [UInt8](repeating: 0, count: 8192)
        while true {
            let count = Darwin.read(fd, &buffer, buffer.count)
            if count <= 0 {
                if count == 0 { reader?.cancel(); reader = nil }
                break
            }
            output.read(Data(buffer.prefix(count)), secret: password)
        }
        if output.ready, afterExit == nil, phase == .starting {
            timer?.invalidate()
            needsPassword = false
            pendingKey = nil
            report = nil
            phase = .active(Date())
        }
    }

    private func terminate(then action: AfterExit) {
        guard let child else { return }
        let alreadyStopping = afterExit != nil
        afterExit = action
        if alreadyStopping { return }
        if child.isRunning { child.terminate() }
        schedule(2) { tunnel in
            if let process = tunnel.child, process.isRunning {
                Darwin.kill(process.processIdentifier, SIGKILL)
            }
        }
    }

    private func exited(_ task: Process, fd: Int32) {
        guard child === task else { return }
        if reader != nil { drain(fd) }
        output.finish(secret: password)
        exitStatus = task.terminationReason == .exit
            ? "SSH 退出码 \(task.terminationStatus)" : "SSH 信号 \(task.terminationStatus)"
        reader?.cancel()
        reader = nil
        timer?.invalidate()
        child = nil
        let action = afterExit
        afterExit = nil
        switch action {
        case .stop:
            let done = shutdown
            shutdown = nil
            done?()
        case .restart: launch()
        case .timeout: failed("建立隧道超时。", local: "等待远端监听确认超过 \(handshakeLimit.formatted()) 秒，已终止 SSH。")
        case nil:
            if case .active(let since) = phase, Date().timeIntervalSince(since) >= 60 {
                backoff = Backoff()
            }
            if output.keyChanged {
                password = nil
                pendingKey = nil
                needsPassword = false
                failed(output.problem ?? "SSH 主机密钥已变化。")
                return
            }
            if let fingerprint = output.fingerprint {
                password = nil
                needsPassword = false
                pendingKey = fingerprint
                failed("请核对 SSH 主机指纹。")
                return
            }
            if output.askedPassword || output.rejected { pendingKey = nil }
            if output.askedPassword && !output.ready && (output.rejected || password == nil) {
                let wrong = password != nil
                password = nil
                needsPassword = true
                failed(wrong ? "密码未通过验证，请重新输入。" : "请输入 SSH 登录密码。")
                return
            }
            if needsPassword && output.rejected { failed("等待输入 SSH 登录密码。"); return }
            failed(output.problem ?? (output.ready ? "SSH 连接已断开。" : "SSH 未能建立转发，请检查连接配置。"))
        }
    }

    private func failed(_ message: String, local: String? = nil) {
        if let local { output.read(Data((local + "\n").utf8), secret: password) }
        report = FailureReport(reason: message, status: exitStatus, lines: output.errors)
        guard automatic else { phase = .failed(message); return }
        let delay = backoff.next()
        phase = .waiting(Date().addingTimeInterval(delay), message)
        schedule(delay) { $0.launch() }
    }
}
