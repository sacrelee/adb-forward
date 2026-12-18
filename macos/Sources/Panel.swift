import SwiftUI
import AppKit

extension Phase {
    var tint: Color {
        switch self {
        case .active: return .green
        case .starting, .waiting: return .orange
        case .failed: return .red
        case .stopped: return .secondary
        }
    }

    func detail(at date: Date) -> String {
        switch self {
        case .active(let since):
            let elapsed = max(0, Int(date.timeIntervalSince(since)))
            return String(format: "%02d:%02d:%02d", elapsed / 3600, elapsed / 60 % 60, elapsed % 60)
        case .waiting(let next, _):
            return "\(max(0, Int(ceil(next.timeIntervalSince(date))))) 秒后重试"
        case .starting: return "正在建立隧道"
        case .stopped: return "隧道已关闭"
        case .failed: return "请检查配置"
        }
    }
}

private struct FailureView: View {
    let report: FailureReport
    @State private var expanded = false
    @State private var copied = false

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 6) {
                Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(.orange)
                Text(report.date, format: .dateTime.hour().minute().second()).monospacedDigit()
                Text(report.status).lineLimit(1).truncationMode(.middle)
                Spacer(minLength: 0)
                Button(copied ? "已复制" : "复制错误") {
                    let board = NSPasteboard.general
                    board.clearContents()
                    copied = board.setString(report.copyText, forType: .string)
                }
                .fixedSize().buttonStyle(.link)
                .help("复制最近一次错误。分享前请检查主机地址等信息。")
            }
            .foregroundStyle(.secondary).font(.caption)
            Text(report.reason).font(.callout).fixedSize(horizontal: false, vertical: true)
            if expanded {
                ScrollView {
                    message(report.details).frame(maxWidth: .infinity, alignment: .leading)
                }.frame(height: 94)
            } else {
                message(report.lines.last ?? report.details).lineLimit(3)
            }
            if report.lines.count > 1 || report.details.count > 75 {
                Button(expanded ? "收起详情" : "展开详情") { expanded.toggle() }
                    .buttonStyle(.link).font(.caption)
            }
        }
        .padding(10)
        .background(.orange.opacity(0.09), in: RoundedRectangle(cornerRadius: 10))
        .onChange(of: report.date) { _, _ in copied = false }
    }

    private func message(_ text: String) -> some View {
        Text(verbatim: text).font(.system(size: 11.5, design: .monospaced))
            .textSelection(.enabled).fixedSize(horizontal: false, vertical: true)
    }
}

struct Panel: View {
    @ObservedObject var tunnel: Tunnel
    let close: () -> Void
    let quit: () -> Void
    @State private var draft = Route()
    @State private var editing = false
    @State private var error: String?
    @State private var password = ""
    @FocusState private var focused: Bool

    private var phase: Phase { tunnel.phase }
    private var route: Route { tunnel.route }

    var body: some View {
        VStack(spacing: 13) {
            header
            if editing {
                editor
            } else {
                if let key = tunnel.pendingKey {
                    hostPrompt(key)
                } else if tunnel.needsPassword {
                    passwordPrompt
                }
                if let report = tunnel.report {
                    FailureView(report: report)
                }
                Button(action: edit) {
                    VStack(spacing: 0) {
                        endpoint("server.rack", "远端 SSH", route.ssh, "监听端口", route.listen)
                        Divider().padding(.leading, 34)
                        endpoint("iphone", "ADB Host", route.adb, "设备端口", route.port)
                    }
                    .overlay(alignment: .leading) {
                        Image(systemName: "arrow.down").font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(phase.tint).frame(width: 22)
                    }
                    .padding(.horizontal, 12)
                    .background(.background.opacity(0.6), in: RoundedRectangle(cornerRadius: 13))
                    .overlay(RoundedRectangle(cornerRadius: 13).strokeBorder(.primary.opacity(0.08)))
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain).help("编辑转发配置")
                HStack {
                    Label("断线自动重连", systemImage: "arrow.triangle.2.circlepath")
                    Spacer()
                    Toggle("断线自动重连", isOn: Binding(get: { tunnel.automatic }, set: tunnel.setAutomatic))
                        .labelsHidden().toggleStyle(.switch).controlSize(.small)
                }
                .padding(.horizontal, 4)
                .help("失败后最多间隔 30 秒，持续重试直到成功或手动停止")
                Divider()
                HStack(spacing: 16) {
                    Button(action: edit) { Label("编辑配置", systemImage: "square.and.pencil") }
                    Spacer()
                    if phase != .starting {
                        Button(phase.enabled ? (phase.reason == nil ? "重新连接" : "立即重试") : "开始转发") {
                            if route.error != nil { edit() } else { tunnel.start() }
                        }
                    }
                    Divider().frame(height: 13)
                    Button("退出", action: quit).foregroundStyle(.secondary)
                        .help("停止转发并退出应用")
                }
                .buttonStyle(.link).padding(.horizontal, 3)
            }
        }
        .padding(16).frame(width: 344).fixedSize(horizontal: false, vertical: true)
        .onExitCommand { if editing { editing = false } else { close() } }
        .onDisappear { password = "" }
        .onChange(of: tunnel.needsPassword) { _, needs in if !needs { password = "" } }
    }

    private func hostPrompt(_ key: String) -> some View {
        VStack(alignment: .leading, spacing: 7) {
            Label("首次连接 · 核对 SSH 主机指纹", systemImage: "checkmark.shield").fontWeight(.medium)
            Text(route.ssh).font(.callout.monospaced())
            Text(key).font(.system(size: 11.5, design: .monospaced)).textSelection(.enabled)
                .fixedSize(horizontal: false, vertical: true)
            Text("请与服务器管理员或可信设备上的指纹核对，一致后再信任。")
                .font(.caption).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
            HStack {
                Button("停止连接") { tunnel.stop() }
                Spacer()
                Button("信任并连接") { tunnel.confirmHost(key) }
            }
        }
    }

    private var passwordPrompt: some View {
        VStack(alignment: .leading, spacing: 7) {
            Label("SSH 密码确认", systemImage: "lock.fill").fontWeight(.medium)
            Text(route.ssh).font(.callout.monospaced()).textSelection(.enabled)
            HStack {
                SecureField("SSH 登录密码", text: $password)
                    .textFieldStyle(.roundedBorder).onSubmit(confirmPassword)
                Button("确认连接", action: confirmPassword)
                    .buttonStyle(.borderedProminent).disabled(password.isEmpty || password.utf8.count > 1024)
            }
            Text(password.utf8.count > 1024 ? "密码过长。" :
                 (tunnel.lastFailure?.contains("未通过") == true ? "密码未通过验证，请重新输入。" : "仅本次运行时记住密码，供断线重连使用。"))
                .font(.caption).foregroundStyle(.secondary)
        }
    }

    private func confirmPassword() {
        guard tunnel.needsPassword, !password.isEmpty, password.utf8.count <= 1024 else { return }
        tunnel.confirmPassword(password)
        password = ""
    }

    private var header: some View {
        HStack(spacing: 10) {
            Image(systemName: "terminal").font(.system(size: 23, weight: .medium))
                .foregroundStyle(.white).frame(width: 40, height: 40)
                .background(LinearGradient(colors: [Color(red: 0.27, green: 0.33, blue: 0.44),
                                                   Color(red: 0.05, green: 0.09, blue: 0.16)],
                                           startPoint: .topLeading, endPoint: .bottomTrailing),
                            in: RoundedRectangle(cornerRadius: 11))
            VStack(alignment: .leading, spacing: 3) {
                Text("ADB 转发").font(.system(size: 16, weight: .semibold))
                HStack(spacing: 5) {
                    Circle().fill(phase.tint).frame(width: 7, height: 7)
                    Text(phase.name).fontWeight(.medium)
                    TimelineView(.periodic(from: .now, by: 1)) { tick in
                        Text("· " + phase.detail(at: tick.date)).monospacedDigit().foregroundStyle(.secondary)
                    }
                }.font(.system(size: 12)).lineLimit(1)
            }
            Spacer(minLength: 0)
            if !editing {
                Toggle("开启转发", isOn: Binding(get: { phase.enabled }, set: { enabled in
                    if !enabled { tunnel.stop() }
                    else if route.error != nil { edit() }
                    else { tunnel.start() }
                })).labelsHidden().toggleStyle(.switch).fixedSize()
            }
            Button(action: close) {
                Image(systemName: "xmark.circle.fill").font(.system(size: 18))
                    .symbolRenderingMode(.hierarchical).foregroundStyle(.secondary)
                    .frame(width: 22, height: 24).contentShape(Rectangle())
            }.buttonStyle(.plain).accessibilityLabel("关闭面板").help("关闭面板，保留转发")
        }
    }

    private func endpoint(_ icon: String, _ title: String, _ host: String,
                          _ label: String, _ port: String) -> some View {
        HStack(spacing: 12) {
            Image(systemName: icon).font(.system(size: 18)).foregroundStyle(.secondary).frame(width: 22)
            VStack(alignment: .leading, spacing: 5) {
                Text(title).font(.system(size: 11.5)).foregroundStyle(.secondary)
                Text(host.isEmpty ? "点击配置" : host).truncationMode(.middle)
            }
            Spacer(minLength: 0)
            VStack(alignment: .trailing, spacing: 5) {
                Text(label).font(.system(size: 11.5)).foregroundStyle(.secondary)
                Text(port)
            }.fixedSize()
        }
        .font(.system(size: 13, weight: .medium, design: .monospaced))
        .lineLimit(1).frame(height: 65)
    }

    private func edit() {
        draft = route
        error = nil
        editing = true
        focused = true
    }

    private func save() {
        let value = draft.normalized
        if let issue = value.error { error = issue; return }
        tunnel.save(value)
        editing = false
    }

    private var editor: some View {
        VStack(spacing: 12) {
            HStack {
                field("远端 SSH · 用户名@主机", "user@host", $draft.ssh).focused($focused)
                field("监听端口", "35555", $draft.listen).frame(width: 80)
            }
            HStack {
                field("ADB Host", "IP 或主机名", $draft.adb)
                field("设备端口", "5555", $draft.port).frame(width: 80)
            }
            if !draft.ssh.isEmpty && !draft.ssh.contains("@") {
                Text("未指定用户名，将使用 SSH 配置或本机账户。若远端账户不同，请填写 用户名@主机。")
                    .font(.caption).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
            }
            if let error { Text(error).font(.callout).foregroundStyle(.red) }
            HStack {
                Button("取消") { editing = false }.keyboardShortcut(.cancelAction)
                Spacer()
                Button(phase.enabled ? "保存并重连" : "保存", action: save).keyboardShortcut(.defaultAction)
            }
        }
    }

    private func field(_ label: String, _ hint: String, _ value: Binding<String>) -> some View {
        VStack(alignment: .leading, spacing: 5) {
            Text(label).font(.callout).foregroundStyle(.secondary)
            TextField(hint, text: value).font(.system(.body, design: .monospaced)).textFieldStyle(.roundedBorder)
                .accessibilityLabel(label).onSubmit(save)
        }
    }
}
