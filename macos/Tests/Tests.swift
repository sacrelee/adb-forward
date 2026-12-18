import Foundation
import Combine
import Darwin

// This executable doubles as a deterministic ssh child. No network or real credentials.
func fakeSSH() -> Never {
    let host = CommandLine.arguments.last!
    func send(_ text: String) {
        FileHandle.standardError.write(Data((text + "\n").utf8))
    }
    if host == "protected" {
        let ask = Process()
        ask.executableURL = URL(fileURLWithPath: ProcessInfo.processInfo.environment["SSH_ASKPASS"]!)
        ask.arguments = ["Password:"]
        ask.standardInput = FileHandle.standardInput
        ask.standardError = FileHandle.standardError
        let reply = Pipe()
        ask.standardOutput = reply
        try! ask.run()
        ask.waitUntilExit()
        if reply.fileHandleForReading.readDataToEndOfFile() != Data("test-secret\n".utf8) {
            send("Permission denied (password).")
            exit(255)
        }
    }
    if host == "denied" {
        send("Permission denied (publickey).")
        exit(255)
    }
    if host == "occupied" {
        send("debug1: remote forward failure for: listen 35555")
        FileHandle.standardError.write(Data("Error: remote port forwarding failed for listen port 35555".utf8))
        exit(255)
    }
    if host == "hung" {
        signal(SIGTERM, SIG_IGN)
        sleep(10)
        exit(1)
    }
    send("debug1: remote forward success for: listen 35555, connect 192.0.2.1:5555")
    if host == "drop" { usleep(200_000); exit(1) }
    sleep(15)
    exit(0)
}

func check(_ ok: @autoclosure () -> Bool, _ message: String) {
    if !ok() {
        FileHandle.standardError.write(Data("FAIL: \(message)\n".utf8))
        exit(1)
    }
}

@main struct Tests {
    @MainActor static func main() {
        if CommandLine.arguments.contains("-v") { fakeSSH() }
        let suite = "test.adbforward.\(UUID())"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        let exe = URL(fileURLWithPath: CommandLine.arguments[0])
        let tunnel = Tunnel(defaults: defaults, executable: exe, handshakeLimit: 0.85,
                            helper: URL(fileURLWithPath: "build/TestAskPass"))
        var history: [Phase] = []
        let sub = tunnel.$phase.sink { history.append($0) }
        defer { sub.cancel() }

        func wait(_ name: String, timeout: Double = 4, until success: () -> Bool) {
            let limit = Date().addingTimeInterval(timeout)
            while !success() && Date() < limit { RunLoop.main.run(until: Date().addingTimeInterval(0.02)) }
            check(success(), name + " " + String(describing: history.suffix(6)))
        }

        var retry = Backoff()
        let delays = (0..<10000).map { _ in retry.next() }
        check(Array(delays.prefix(4)) == [2,4,8,15] && delays.dropFirst(4).allSatisfy { $0 == 30 }, "retry ceiling")
        var output = SSHOutput()
        output.read(Data("debug1: remote forward suc".utf8))
        check(!output.ready, "premature readiness")
        output.read(Data("cess for: listen 35555, connect test:5555\n".utf8))
        check(output.ready, "fragmented acknowledgement")
        var diagnostic = SSHOutput()
        diagnostic.read(Data("debug1: arbitrary verbose trace\nADBForward: password requested\n".utf8))
        check(diagnostic.errors.isEmpty, "omit debug output and helper protocol")
        diagnostic.read(Data("Load key \"/Users/example/.ssh/private-key\": test-".utf8), secret: "test-secret")
        diagnostic.read(Data("secret\r\npassword=other token\n-----BEGIN PRIVATE KEY-----\nsecret-data\n-----END PRIVATE KEY-----\n".utf8), secret: "test-secret")
        diagnostic.read(Data("sample@host: Permission denied (publickey,password).".utf8))
        diagnostic.finish(secret: nil)
        let details = diagnostic.errors.joined(separator: "\n")
        for privateValue in ["test-secret", "/Users/example", "secret-data", "other token", "sample@"] {
            check(!details.contains(privateValue), "redact secrets")
        }
        check(details.contains("Permission denied (publickey,password)."), "preserve actual error")
        for i in 0..<100 { diagnostic.read(Data("line \(i)\n".utf8)) }
        check(diagnostic.errors.count == 8 && diagnostic.errors.last == "line 99", "bounded diagnostic tail")
        var changed = SSHOutput()
        changed.read(Data("WARNING: REMOTE HOST IDENTIFICATION HAS CHANGED!\nHost key verification failed.\n".utf8))
        check(changed.keyChanged && changed.problem?.contains("变化") == true, "changed key warning")
        let hash = "SHA256:" + String(repeating: "aZ", count: 21) + "Y"
        var unknown = SSHOutput()
        unknown.read(Data("ADBForward: host fingerprint \(hash)\n".utf8))
        check(unknown.fingerprint == hash, "fingerprint preserves case")
        for approved in ["", hash.lowercased(), hash] {
            for format in ["is: \(hash)", "is \(hash)."] {
                let ask = Process()
                ask.executableURL = URL(fileURLWithPath: "build/TestAskPass")
                ask.arguments = ["The authenticity of host 'example' can't be established.\nED25519 key fingerprint \(format)\nAre you sure you want to continue connecting (yes/no/[fingerprint])? "]
                ask.environment = ["ADBFORWARD_APPROVED_KEY": approved]
                ask.standardError = FileHandle.nullDevice
                let reply = Pipe()
                ask.standardOutput = reply
                try! ask.run()
                ask.waitUntilExit()
                let answer = String(decoding: reply.fileHandleForReading.readDataToEndOfFile(), as: UTF8.self)
                check(answer == (approved == hash ? hash : "no") + "\n", "trust only matching fingerprint")
            }
        }
        let route = Route(ssh: "dev@192.0.2.20", adb: "198.51.100.1")
        check(route.error == nil && route.arguments.suffix(4) == ["-R", "35555:198.51.100.1:5555", "--", route.ssh], "reverse mapping")
        for bad in ["-oProxyCommand=foo", "a@b@c", "host;echo", "foo bar", "x\ny", ""] {
            check(Route(ssh: bad, adb: "localhost").error != nil, "bad SSH address")
        }
        check(Route(ssh: "dev", adb: "127.0.0.1:22").error != nil, "unexpected port")
        check(Route(ssh: "dev", adb: "[::1]").error == nil, "IPv6")
        check(Route(ssh: "dev", adb: "localhost", port: "65536").error != nil, "port")
        check(tunnel.automatic, "automatic default")
        func config(_ host: String) -> Route { Route(ssh: host, adb: "192.0.2.1") }
        tunnel.save(config("denied"))
        tunnel.start()
        wait("permanent failures must retry") { if case .waiting = tunnel.phase { return true }; return false }
        let previousFailure = tunnel.lastFailure
        let copy = tunnel.report?.copyText
        check(copy?.contains("SSH 退出码 255") == true && copy?.contains("Permission denied (publickey).") == true, "copy stderr and exit code")
        tunnel.start()
        check(tunnel.report?.copyText == copy, "report persists while reconnecting")
        check(tunnel.phase == .starting && tunnel.lastFailure == previousFailure && previousFailure != nil, "keep failure during reconnect")
        wait("manual retry") { history.filter { $0.reason != nil }.count == 2 }
        wait("second failure") { history.filter { $0.reason != nil }.count == 3 }
        if case .waiting(let next, let reason) = tunnel.phase {
            check(next.timeIntervalSinceNow > 3 && reason.contains("认证"), "backoff after repeated failure")
        } else { check(false, "retry stopped") }
        tunnel.setAutomatic(false)
        check(tunnel.phase == .stopped, "disable while waiting")
        check(tunnel.report != nil, "can copy after stopping")
        tunnel.save(config("occupied"))
        check(tunnel.report == nil, "reset on route change")
        tunnel.start()
        wait("no automatic retry") { if case .failed = tunnel.phase { return true }; return false }
        check(tunnel.report?.lines.last == "Error: remote port forwarding failed for listen port 35555", "partial line flushed at child exit")
        tunnel.setAutomatic(true)
        tunnel.save(config("drop"))
        wait("short-lived tunnel") { if case .active = tunnel.phase { return true }; return false }
        wait("connection lost") { if case .waiting = tunnel.phase { return true }; return false }
        tunnel.stop()
        RunLoop.main.run(until: Date().addingTimeInterval(2.3))
        check(tunnel.phase == .stopped, "manual stop cancels retry")
        tunnel.save(config("hung"))
        tunnel.start()
        wait("hung process escalates and retries") { tunnel.phase.reason?.contains("超时") == true }
        check(tunnel.report?.details.contains("已终止 SSH") == true, "local timeout diagnostic")
        tunnel.save(config("ok"))
        wait("restart after editing") { if case .active = tunnel.phase { return true }; return false }
        check(tunnel.report == nil, "clear on success")
        tunnel.start()
        tunnel.stop()
        tunnel.start()
        wait("rapid commands") { if case .active = tunnel.phase { return true }; return false }
        tunnel.save(config("protected"))
        wait("password prompt") { tunnel.needsPassword }
        tunnel.confirmPassword("wrong")
        wait("reject wrong password") { tunnel.needsPassword && tunnel.phase.reason?.contains("未通过") == true }
        tunnel.confirmPassword("test-secret")
        wait("correct password") { if case .active = tunnel.phase { return true }; return false }
        tunnel.start()
        wait("cached password") { if case .active = tunnel.phase { return true }; return false }
        check(!String(describing: defaults.persistentDomain(forName: suite)).contains("test-secret"), "no persistent password")
        tunnel.save(config("ok"))
        wait("switch host") { if case .active = tunnel.phase { return true }; return false }
        tunnel.save(config("protected"))
        wait("credential cleared") { tunnel.needsPassword }
        tunnel.save(config("ok"))
        wait("resume") { if case .active = tunnel.phase { return true }; return false }
        var clean = false
        tunnel.quit { clean = true }
        wait("child terminated on quit") { clean }
        check(tunnel.phase == .stopped && Tunnel(defaults: defaults).route == config("ok"), "saved route")
        print("PASS")
    }
}
